@preconcurrency import AccessorySetupKit
@preconcurrency import CoreBluetooth
import Foundation
import FTWKit
import SwiftUI
// AccessorySetupKit's card takes its picture as a UIImage.
import UIKit
#if canImport(WiFiInfrastructure)
@preconcurrency import WiFiInfrastructure
#endif

/// What Bluetooth and iOS's card did, for a phone nobody reads the system
/// log of: a debug build keeps it in Library/Caches/nearby-trace.log and
/// says it on stderr. It never holds a pairing link or a network's password.
/// A release build keeps nothing.
enum NearbyTrace {
    static func say(_ words: @autoclosure () -> String) {
        #if DEBUG
        Keeper.shared.write(words())
        #endif
    }

    #if DEBUG
    private final class Keeper: @unchecked Sendable {
        static let shared = Keeper()
        private let lock = NSLock()
        private let url = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("nearby-trace.log")
        private let clock: DateFormatter = {
            let format = DateFormatter()
            format.dateFormat = "HH:mm:ss.SSS"
            return format
        }()
        private var begun = false

        func write(_ words: String) {
            lock.lock()
            defer { lock.unlock() }
            var text = ""
            if !begun {
                begun = true
                let size = (try? FileManager.default.attributesOfItem(atPath: url.path)[.size] as? Int) ?? 0
                if size > 200_000 { try? FileManager.default.removeItem(at: url) }
                text += "---- launch \(Date())\n"
            }
            text += "\(clock.string(from: Date())) \(words)\n"
            FileHandle.standardError.write(Data(text.utf8))
            if let handle = try? FileHandle(forWritingTo: url) {
                defer { try? handle.close() }
                _ = try? handle.seekToEnd()
                try? handle.write(contentsOf: Data(text.utf8))
            } else {
                try? Data(text.utf8).write(to: url)
            }
        }
    }
    #endif
}

/// Bluetooth for `NearbyFinder`, through iOS's own card for a new box
/// (AccessorySetupKit). The card finds the box and pairs the phone with it
/// (LE Secure Connections); the app then reads what the box says of itself,
/// carries one ask to it, and gives it a network: the one iOS shares
/// (`FTWBoxWifi` carries that) or one the owner types.
///
/// An app that uses the card sees over Bluetooth only the boxes the owner
/// chose in it: no scan of its own, and no Bluetooth permission to ask for.
///
/// Every stored property is touched on `queue` alone, the queue
/// AccessorySetupKit and Core Bluetooth also call back on.
final class BluetoothRadio: NSObject, NearbyRadio, @unchecked Sendable {
    private static let service = CBUUID(string: NearbyWire.service)
    private static let info = CBUUID(string: NearbyWire.info)
    private static let pair = CBUUID(string: NearbyWire.pair)
    private static let network = CBUUID(string: NearbyNetwork.characteristic)
    /// One ask, from the write to the last piece of the reply.
    private static let patience: TimeInterval = 15
    /// One read of what the box says, or one network given.
    private static let readPatience: TimeInterval = 6

    private let queue = DispatchQueue(label: "energy.ftw.nearby")
    /// The picture on iOS's card.
    private let card: UIImage
    private let accessories = ASAccessorySession()
    private var activated = false
    private var central: CBCentralManager?
    private var out: AsyncStream<NearbySighting>.Continuation?
    /// Which look `out` belongs to: a look that ends late never quiets the
    /// next one.
    private var looks = 0
    /// The box iOS set up for this app.
    private var accessory: ASAccessory?
    private var picking = false
    /// iOS's card said it could not set the box up, before it closed.
    private var setupFailed = false
    /// iOS is asking the owner whether the box may have the phone's Wi-Fi.
    private var sharing = false
    /// The last look showed the box iOS set up. When it did not, the next
    /// look also opens iOS's card, for another box, while it keeps trying.
    private var reached = true
    private var peripheral: CBPeripheral?
    private var characteristics: [CBUUID: CBCharacteristic] = [:]
    /// The box on show, once it said it is new.
    private var shown: NearbyBox?
    private var asking: Asking?
    private var asks = 0
    private var reads: [CheckedContinuation<NearbyWire.Info, any Error>] = []
    private var giving: CheckedContinuation<Void, any Error>?

    private struct Asking {
        let number: Int
        let box: UUID
        let request: Data
        let done: CheckedContinuation<Data, any Error>
        var assembler = NearbyWire.Assembler()
    }

    init(card: UIImage) {
        self.card = card
        super.init()
    }

    func sightings() -> AsyncStream<NearbySighting> {
        AsyncStream { continuation in
            queue.async {
                self.looks += 1
                let look = self.looks
                continuation.onTermination = { [weak self] _ in
                    guard let self else { return }
                    self.queue.async { if self.looks == look { self.quiet() } }
                }
                self.out = continuation
                if self.activated {
                    self.begin()
                } else {
                    self.activated = true
                    self.accessories.activate(on: self.queue) { [weak self] event in self?.handle(event) }
                }
            }
        }
    }

    // MARK: iOS's card

    private static let eventNames: [UInt: String] = [
        10: "activated", 11: "invalidated", 30: "accessoryAdded", 31: "accessoryRemoved", 32: "accessoryChanged",
        33: "accessoryDiscovered", 40: "pickerDidPresent", 50: "pickerDidDismiss", 60: "pickerSetupBridging",
        70: "pickerSetupFailed", 80: "pickerSetupPairing", 90: "pickerSetupRename",
    ]

    private func handle(_ event: ASAccessoryEvent) {
        let raw = UInt(event.eventType.rawValue)
        NearbyTrace.say("card: \(Self.eventNames[raw] ?? "event \(raw)")\(event.error.map { " error \(($0 as NSError).domain) \(($0 as NSError).code)" } ?? "") (accessories \(accessories.accessories.count))")
        switch event.eventType {
        case .activated:
            begin()
        case .accessoryAdded, .accessoryChanged:
            if let added = event.accessory, Self.ours(added) { accessory = added }
            // What iOS may tell the box of the phone's Wi-Fi is kept on the
            // accessory: it changes as the owner answers, five seconds or
            // so before `requestAuthorization` returns.
            if sharing { out?.yield(.answered) }
        case .accessoryRemoved:
            if event.accessory?.bluetoothIdentifier == accessory?.bluetoothIdentifier { drop() }
        case .pickerSetupFailed:
            setupFailed = true
        case .pickerDidDismiss:
            picking = false
            if accessory != nil, out != nil {
                if shown == nil { out?.yield(.chosen) }
                reach()
            } else if shown == nil {
                out?.yield(setupFailed ? .failed : .dismissed)
            }
        default:
            break
        }
    }

    private static func ours(_ accessory: ASAccessory) -> Bool {
        accessory.descriptor.bluetoothServiceUUID == service && accessory.bluetoothIdentifier != nil
    }

    /// A look starts with the box iOS set up for this app before. One the
    /// last look did not reach may be switched off: it is still tried, and
    /// iOS's card opens too, for another box. With none, the card finds one.
    private func begin() {
        guard out != nil else { return }
        guard let known = accessories.accessories.first(where: Self.ours) else { return pick() }
        let missed = !reached
        reached = false
        accessory = known
        reach()
        if missed { pick() }
    }

    private func pick() {
        guard !picking, out != nil else { return }
        NearbyTrace.say("card: asking iOS to show it")
        picking = true
        setupFailed = false
        let descriptor = ASDiscoveryDescriptor()
        descriptor.bluetoothServiceUUID = Self.service
        descriptor.supportedOptions = [.bluetoothPairingLE]
        let item = ASPickerDisplayItem(name: L("FTW box"), productImage: card, descriptor: descriptor)
        let session = accessories
        // The card looks for about five minutes, not iOS's thirty seconds,
        // so a phone put down a moment still finds the box; the screen
        // behind it keeps looking as long.
        let settings = ASPickerDisplaySettings.default
        settings.discoveryTimeout = .long
        session.pickerDisplaySettings = settings
        out?.yield(.picking)
        DispatchQueue.main.async {
            session.showPicker(for: [item]) { [weak self] error in
                NearbyTrace.say("card: showPicker answered \(error.map { "\(($0 as NSError).domain) \(($0 as NSError).code)" } ?? "ok")")
                guard let self, error != nil else { return }
                self.queue.async {
                    self.picking = false
                    if self.shown == nil, self.accessory == nil { self.out?.yield(self.setupFailed ? .failed : .dismissed) }
                }
            }
        }
    }

    /// Lets go of a box iOS set up that is not this phone's to pair now,
    /// then looks for another on iOS's card.
    private func forget(_ box: ASAccessory) {
        drop()
        accessories.removeAccessory(box) { [weak self] _ in
            guard let self else { return }
            self.queue.async {
                self.reached = true
                self.pick()
            }
        }
    }

    // MARK: the link to the box

    private func reach() {
        guard let id = accessory?.bluetoothIdentifier else { return }
        guard let central else {
            central = CBCentralManager(delegate: self, queue: queue)
            return
        }
        guard central.state == .poweredOn else { return }
        if let peripheral, peripheral.identifier == id {
            if peripheral.state == .disconnected { central.connect(peripheral) }
            return
        }
        // Another box now: the try for the last one ends.
        if let peripheral { central.cancelPeripheralConnection(peripheral) }
        characteristics = [:]
        guard let found = central.retrievePeripherals(withIdentifiers: [id]).first else { return }
        peripheral = found
        found.delegate = self
        central.connect(found)
    }

    private func drop() {
        if let peripheral { central?.cancelPeripheralConnection(peripheral) }
        peripheral = nil
        characteristics = [:]
        accessory = nil
        unshow()
    }

    private func unshow() {
        if let shown { out?.yield(.gone(shown.id)) }
        shown = nil
        finish(.failure(NearbyTrouble.unreachable))
        fail(reads: NearbyTrouble.unreachable)
        giving?.resume(throwing: NearbyTrouble.unreachable)
        giving = nil
    }

    private func quiet() {
        out = nil
        if let peripheral { central?.cancelPeripheralConnection(peripheral) }
        peripheral = nil
        characteristics = [:]
        shown = nil
        finish(.failure(NearbyTrouble.unreachable))
        fail(reads: NearbyTrouble.unreachable)
        giving?.resume(throwing: NearbyTrouble.unreachable)
        giving = nil
    }

    // MARK: asks

    func ask(_ box: NearbyBox, request: Data) async throws -> Data {
        try await withCheckedThrowingContinuation { done in
            queue.async { self.begin(box.id, request, done) }
        }
    }

    private func begin(_ id: String, _ request: Data, _ done: CheckedContinuation<Data, any Error>) {
        guard asking == nil, let peripheral, peripheral.identifier.uuidString == id, peripheral.state == .connected,
              let pair = characteristics[Self.pair] else {
            return done.resume(throwing: NearbyTrouble.unreachable)
        }
        asks += 1
        let number = asks
        asking = Asking(number: number, box: peripheral.identifier, request: request, done: done)
        if pair.isNotifying {
            peripheral.writeValue(request, for: pair, type: .withResponse)
        } else {
            // The write follows once the box says it will notify.
            peripheral.setNotifyValue(true, for: pair)
        }
        queue.asyncAfter(deadline: .now() + Self.patience) { [weak self] in
            self?.finish(.failure(NearbyTrouble.unreachable), only: number)
        }
    }

    /// Ends the ask under way. `only` names one ask, so a late timer never
    /// ends the next one.
    private func finish(_ result: Result<Data, any Error>, only number: Int? = nil) {
        guard let asking, number == nil || asking.number == number else { return }
        self.asking = nil
        asking.done.resume(with: result)
    }

    func info(_ box: NearbyBox) async throws -> NearbyWire.Info {
        try await withCheckedThrowingContinuation { done in
            queue.async {
                guard let peripheral = self.peripheral, peripheral.identifier.uuidString == box.id,
                      peripheral.state == .connected, let info = self.characteristics[Self.info] else {
                    return done.resume(throwing: NearbyTrouble.unreachable)
                }
                self.reads.append(done)
                if self.reads.count == 1 { peripheral.readValue(for: info) }
                self.queue.asyncAfter(deadline: .now() + Self.readPatience) { [weak self] in
                    self?.fail(reads: NearbyTrouble.unreachable)
                }
            }
        }
    }

    private func fail(reads error: any Error) {
        let waiting = reads
        reads = []
        waiting.forEach { $0.resume(throwing: error) }
    }

    func give(_ box: NearbyBox, network: Data) async throws {
        try await withCheckedThrowingContinuation { (done: CheckedContinuation<Void, any Error>) in
            queue.async {
                guard self.giving == nil, let peripheral = self.peripheral, peripheral.identifier.uuidString == box.id,
                      peripheral.state == .connected, let characteristic = self.characteristics[Self.network] else {
                    return done.resume(throwing: NearbyTrouble.unreachable)
                }
                self.giving = done
                peripheral.writeValue(network, for: characteristic, type: .withResponse)
                self.queue.asyncAfter(deadline: .now() + Self.readPatience) { [weak self] in
                    self?.giving?.resume(throwing: NearbyTrouble.unreachable)
                    self?.giving = nil
                }
            }
        }
    }

    /// Asks iOS for the owner's yes to share this iPhone's Wi-Fi with the
    /// box. With it, iOS hands the network to `FTWBoxWifi`, which gives it
    /// to the box.
    func shareWifi(_ box: NearbyBox) async -> WifiShare {
        #if canImport(WiFiInfrastructure)
        // Wi-Fi Infrastructure, and the extension that carries the network,
        // came with iOS 26.2.
        guard #available(iOS 26.2, *) else { return .unavailable }
        let accessory: ASAccessory? = await withCheckedContinuation { done in
            queue.async { done.resume(returning: self.accessory) }
        }
        guard let accessory else { return .unavailable }
        do {
            let controller = try await WINetworkSharingController(for: accessory)
            queue.async { self.sharing = true }
            defer { queue.async { self.sharing = false } }
            switch try await controller.requestAuthorization() {
            case .automatic:
                return .shared
            case .askToShare:
                return try await controller.askToShare() == .approved ? .shared : .declined
            case .denied, .undetermined:
                return .declined
            @unknown default:
                return .unavailable
            }
        } catch {
            return .unavailable
        }
        #else
        // A simulator has no Wi-Fi Infrastructure.
        return .unavailable
        #endif
    }
}

extension BluetoothRadio: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn:
            out?.yield(.available)
            reach()
        // Before the owner chose a box iOS shows the app no Bluetooth at
        // all; only a box already set up can be out of reach.
        case .poweredOff where accessory != nil:
            unshow()
            out?.yield(.unavailable(.off))
        case .unauthorized where accessory != nil:
            unshow()
            out?.yield(.unavailable(.notAllowed))
        case .unsupported:
            out?.yield(.unavailable(.unsupported))
        default:
            break
        }
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        NearbyTrace.say("box: connected")
        peripheral.readRSSI()
        peripheral.discoverServices([Self.service])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: (any Error)?) {
        NearbyTrace.say("box: did not connect \(error.map { "\(($0 as NSError).domain) \(($0 as NSError).code)" } ?? "")")
        if peripheral == self.peripheral, out != nil { central.connect(peripheral) }
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: (any Error)?) {
        NearbyTrace.say("box: disconnected \(error.map { "\(($0 as NSError).domain) \(($0 as NSError).code)" } ?? "")")
        // A box let go of for another is not tried again.
        guard peripheral == self.peripheral else { return }
        characteristics = [:]
        unshow()
        // A box that comes back in range comes back on show; meanwhile the
        // screen says the box is being reached, not looked for.
        if out != nil {
            if accessory != nil { out?.yield(.chosen) }
            central.connect(peripheral)
        }
    }
}

extension BluetoothRadio: CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didReadRSSI RSSI: NSNumber, error: (any Error)?) {
        NearbyTrace.say("box: signal \(error == nil ? "\(RSSI) dBm" : "not read")")
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: (any Error)?) {
        guard let service = peripheral.services?.first(where: { $0.uuid == Self.service }) else { return }
        peripheral.discoverCharacteristics([Self.info, Self.pair, Self.network], for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: (any Error)?) {
        for characteristic in service.characteristics ?? [] { characteristics[characteristic.uuid] = characteristic }
        if let info = characteristics[Self.info] { peripheral.readValue(for: info) }
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: (any Error)?) {
        if characteristic.uuid == Self.info {
            said(peripheral, characteristic.value, failed: error != nil)
        } else if characteristic.uuid == Self.pair {
            piece(peripheral, characteristic.value, failed: error != nil)
        }
    }

    func peripheral(
        _ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: (any Error)?
    ) {
        guard characteristic.uuid == Self.pair, let asking, asking.box == peripheral.identifier else { return }
        guard error == nil, characteristic.isNotifying else { return finish(.failure(NearbyTrouble.unreachable)) }
        peripheral.writeValue(asking.request, for: characteristic, type: .withResponse)
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: (any Error)?) {
        if characteristic.uuid == Self.network {
            if let error { giving?.resume(throwing: error) } else { giving?.resume() }
            giving = nil
            return
        }
        guard error != nil, asking?.box == peripheral.identifier else { return }
        finish(.failure(NearbyTrouble.unreachable))
    }

    /// What the box says of itself: the answer to a read under way, or, the
    /// first time, a new box comes on show. A box with an owner is not this
    /// phone's to pair: iOS lets go of it and its card looks for another.
    private func said(_ peripheral: CBPeripheral, _ value: Data?, failed: Bool) {
        let info = value.flatMap { try? NearbyWire.info($0) }
        NearbyTrace.say("box: says \(info.map { "\($0.name) state \($0.state) online \($0.isOnline) wifi \($0.wifi ?? "-")" } ?? "nothing readable")")
        if !reads.isEmpty {
            let waiting = reads
            reads = []
            for read in waiting {
                if let info { read.resume(returning: info) } else { read.resume(throwing: NearbyTrouble.unreachable) }
            }
            return
        }
        guard shown == nil, let info else { return }
        guard info.isNew else {
            if let accessory { forget(accessory) }
            return
        }
        reached = true
        let box = NearbyBox(id: peripheral.identifier.uuidString, name: info.name)
        shown = box
        out?.yield(.box(box))
    }

    /// One piece of the box's reply.
    private func piece(_ peripheral: CBPeripheral, _ value: Data?, failed: Bool) {
        guard asking?.box == peripheral.identifier else { return }
        guard !failed, let value else { return finish(.failure(NearbyTrouble.unreachable)) }
        do {
            if let reply = try asking?.assembler.add(value) { finish(.success(reply)) }
        } catch {
            finish(.failure(NearbyTrouble.failed))
        }
    }
}

/// The picture on iOS's card for a box: the mark the search draws once a
/// box is found, at rest.
private struct BoxCard: View {
    var body: some View {
        ZStack {
            Circle().fill(Theme.solar.opacity(0.18)).frame(width: 200, height: 200).blur(radius: 18)
            Circle().stroke(Theme.solar.opacity(0.92), lineWidth: 3).frame(width: 150, height: 150)
            Circle()
                .fill(LinearGradient(colors: [Color(white: 0.16), Color(white: 0.06)], startPoint: .topLeading, endPoint: .bottomTrailing))
                .frame(width: 106, height: 106)
            Image(systemName: "bolt.fill")
                .font(.system(size: 50, weight: .semibold))
                .foregroundStyle(Color(white: 0.97))
        }
        .frame(width: 240, height: 240)
    }

    @MainActor static func image() -> UIImage {
        let renderer = ImageRenderer(content: BoxCard())
        renderer.scale = 3
        return renderer.uiImage ?? UIImage()
    }
}

#if DEBUG
/// A pretend box for the simulator, which has no Bluetooth. `-FTWNearby`
/// says how the look goes: `found` shows the box a moment in, `none` never
/// does, `again` shows it only once the owner looks again, `offline`
/// shows a box with no network, which joins the one the iPhone shares or
/// one typed (`wrong password` is refused), `nocloud` shows a box that is
/// online and cannot reach FTW Cloud, and `off` is Bluetooth switched off
/// for the first look. `-FTWNearbyShare declined` or `unavailable` is what
/// iOS answers a share. `-FTWNearbyLink <link>` is what the box hands over.
/// `-FTWNearbyNetwork <name>` and `-FTWNearbyPassword <password>`, both
/// percent-encoded, are the one network in the pretend box's reach, which
/// then joins no other;
/// `-FTWNearbyHidden YES` is a network that does not say its name.
struct PretendRadio: NearbyRadio {
    enum Script: String {
        case found, none, again, offline, nocloud, off
    }

    let script: Script
    let link: String?
    let share: WifiShare
    var network: String? = nil
    var password: String? = nil
    var hidden = false
    private let state = State()

    static func fromLaunch() -> PretendRadio? {
        let defaults = UserDefaults.standard
        guard let script = defaults.string(forKey: "FTWNearby").flatMap(Script.init) else { return nil }
        let share: WifiShare = switch defaults.string(forKey: "FTWNearbyShare") {
        case "declined": .declined
        case "unavailable": .unavailable
        default: .shared
        }
        return PretendRadio(
            script: script, link: defaults.string(forKey: "FTWNearbyLink"), share: share,
            // Percent-encoded: a launch argument loses its quotes on the way.
            network: defaults.string(forKey: "FTWNearbyNetwork")?.removingPercentEncoding,
            password: defaults.string(forKey: "FTWNearbyPassword")?.removingPercentEncoding,
            hidden: defaults.bool(forKey: "FTWNearbyHidden")
        )
    }

    private static let name = "FTW-7K2P"

    func sightings() -> AsyncStream<NearbySighting> {
        let look = state.look()
        let shows = switch script {
        case .found, .offline, .nocloud: true
        case .none: false
        case .again: look > 1
        case .off: look > 1
        }
        if script == .offline { state.setOnline(false) }
        let off = script == .off && look == 1
        return AsyncStream { continuation in
            let wait = Task {
                continuation.yield(off ? .unavailable(.off) : .available)
                guard shows else { return }
                try? await Task.sleep(for: .seconds(1.2))
                continuation.yield(.box(NearbyBox(id: "pretend", name: Self.name)))
            }
            continuation.onTermination = { _ in wait.cancel() }
        }
    }

    func ask(_ box: NearbyBox, request: Data) async throws -> Data {
        try await Task.sleep(for: .seconds(1.5))
        // Online, and FTW Cloud out of reach until the box gets another
        // network.
        if script == .nocloud, !state.hasJoined { return NearbyWire.refusal("offline") }
        guard let link else { throw NearbyTrouble.unreachable }
        return try NearbyWire.answer(to: request, link: link)
    }

    func info(_ box: NearbyBox) async throws -> NearbyWire.Info {
        let (online, wifi) = state.read()
        return NearbyWire.Info(name: Self.name, state: "new", online: online, wifi: wifi)
    }

    func give(_ box: NearbyBox, network: Data) async throws {
        // The version, flags, the name's length, the name, then the password.
        guard network.count > 3 else { return state.join("failed") }
        let named = String(decoding: network.dropFirst(3).prefix(Int(network[2])), as: UTF8.self)
        let password = String(decoding: network.dropFirst(3 + Int(network[2])), as: UTF8.self)
        let asksByName = network[1] & 1 != 0
        if let name = self.network, name != named { return state.join("notfound") }
        if hidden, !asksByName { return state.join("notfound") }
        if let wanted = self.password { return state.join(password == wanted ? nil : "password") }
        state.join(password == "wrong password" ? "password" : nil)
    }

    func shareWifi(_ box: NearbyBox) async -> WifiShare {
        try? await Task.sleep(for: .seconds(0.6))
        if share == .shared { state.join(nil) }
        return share
    }

    /// The pretend box: how many looks, whether it is online, and how its
    /// join goes, which takes a moment as a real one does.
    private final class State: @unchecked Sendable {
        private let lock = NSLock()
        private var looks = 0
        private var online = true
        private var wifi: String?
        private var settles: Date?
        private var outcome: String?
        private var joined = false

        /// The box joined a network it was given.
        var hasJoined: Bool { lock.withLock { joined } }

        func look() -> Int { lock.withLock { looks += 1; return looks } }
        func setOnline(_ now: Bool) { lock.withLock { online = now; wifi = nil } }

        func join(_ failure: String?) {
            lock.withLock {
                wifi = "joining"
                settles = Date().addingTimeInterval(4)
                outcome = failure
            }
        }

        func read() -> (Bool, String?) {
            lock.withLock {
                if let settles, Date() >= settles {
                    self.settles = nil
                    wifi = outcome ?? "joined"
                    online = outcome == nil
                    if outcome == nil { joined = true }
                }
                return (online, wifi)
            }
        }
    }
}
#endif

extension NearbyFinder {
    /// The finder this build looks with: iOS's card for a box, or in a debug
    /// build the pretend box a launch asked for.
    @MainActor static func forThisPhone() -> NearbyFinder {
        #if DEBUG
        if let pretend = PretendRadio.fromLaunch() { return NearbyFinder(radio: pretend) }
        #endif
        return NearbyFinder(radio: BluetoothRadio(card: BoxCard.image()))
    }
}
