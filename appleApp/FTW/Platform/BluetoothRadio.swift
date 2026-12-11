@preconcurrency import CoreBluetooth
import Foundation
import FTWKit

/// Bluetooth for `NearbyFinder` and `BoxReset`: it scans for a box's setup
/// service, reads what the box says of itself, and carries asks to it.
///
/// Every stored property is touched on `queue` alone, the queue Core
/// Bluetooth also calls back on.
final class BluetoothRadio: NSObject, NearbyRadio, @unchecked Sendable {
    /// Which boxes come on show, and which characteristic takes the asks.
    enum Seeking: Sendable {
        /// A box with no owner, to pair with.
        case newBox
        /// The box of this name, whoever owns it, to reset.
        case box(named: String)
    }

    private static let service = CBUUID(string: NearbyWire.service)
    private static let info = CBUUID(string: NearbyWire.info)
    private static let pair = CBUUID(string: NearbyWire.pair)
    private static let reset = CBUUID(string: NearbyWire.reset)
    /// One ask, from the write to the last piece of the reply.
    private static let patience: TimeInterval = 15

    private let seeking: Seeking
    /// The characteristic the asks go to.
    private let asked: CBUUID
    private let queue = DispatchQueue(label: "energy.ftw.nearby")
    private var central: CBCentralManager?
    private var out: AsyncStream<NearbySighting>.Continuation?
    /// Boxes heard, kept so Core Bluetooth does not let go of them.
    private var heard: [UUID: CBPeripheral] = [:]
    /// Boxes on show, with the characteristic an ask goes to.
    private var ready: [UUID: CBCharacteristic] = [:]
    /// Boxes that are not the one looked for: not asked again while this looks.
    private var passed: Set<UUID> = []
    private var asking: Asking?
    private var asks = 0

    private struct Asking {
        let number: Int
        let box: UUID
        let request: Data
        let done: CheckedContinuation<Data, any Error>
        var assembler = NearbyWire.Assembler()
    }

    init(seeking: Seeking = .newBox) {
        self.seeking = seeking
        switch seeking {
        case .newBox: asked = Self.pair
        case .box: asked = Self.reset
        }
    }

    /// Whether a box that says this of itself is the one looked for.
    private func wanted(_ info: NearbyWire.Info) -> Bool {
        switch seeking {
        case .newBox: info.isNew
        case .box(let name): info.v == Int(NearbyWire.version) && info.name == name
        }
    }

    func sightings() -> AsyncStream<NearbySighting> {
        AsyncStream { continuation in
            continuation.onTermination = { [weak self] _ in
                guard let self else { return }
                self.queue.async { self.quiet() }
            }
            queue.async {
                self.out = continuation
                // The first manager asks the owner for Bluetooth, once.
                if let central = self.central {
                    self.centralManagerDidUpdateState(central)
                } else {
                    self.central = CBCentralManager(delegate: self, queue: self.queue)
                }
            }
        }
    }

    func ask(_ box: NearbyBox, request: Data) async throws -> Data {
        try await withCheckedThrowingContinuation { done in
            queue.async { self.begin(box.id, request, done) }
        }
    }

    private func begin(_ id: String, _ request: Data, _ done: CheckedContinuation<Data, any Error>) {
        guard asking == nil, let box = UUID(uuidString: id), let peripheral = heard[box], let pair = ready[box],
              peripheral.state == .connected else {
            return done.resume(throwing: NearbyTrouble.unreachable)
        }
        asks += 1
        let number = asks
        asking = Asking(number: number, box: box, request: request, done: done)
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

    private func quiet() {
        out = nil
        central?.stopScan()
        for peripheral in heard.values { central?.cancelPeripheralConnection(peripheral) }
        heard = [:]
        ready = [:]
        passed = []
        finish(.failure(NearbyTrouble.unreachable))
    }

    private func scan() {
        guard let central, central.state == .poweredOn, out != nil else { return }
        central.stopScan()
        central.scanForPeripherals(withServices: [Self.service])
    }

    private func lost(_ why: NearbyTrouble) {
        for id in ready.keys { out?.yield(.gone(id.uuidString)) }
        heard = [:]
        ready = [:]
        finish(.failure(NearbyTrouble.unreachable))
        out?.yield(.unavailable(why))
    }

    private func forget(_ peripheral: CBPeripheral) {
        let id = peripheral.identifier
        if asking?.box == id { finish(.failure(NearbyTrouble.unreachable)) }
        heard[id] = nil
        if ready.removeValue(forKey: id) != nil { out?.yield(.gone(id.uuidString)) }
        // A scan names a box once: start over, so one that returns is heard.
        scan()
    }

    /// A box that is not new, or does not speak this protocol.
    private func pass(_ peripheral: CBPeripheral) {
        passed.insert(peripheral.identifier)
        central?.cancelPeripheralConnection(peripheral)
    }
}

extension BluetoothRadio: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn:
            out?.yield(.available)
            scan()
        case .poweredOff: lost(.off)
        case .unauthorized: lost(.notAllowed)
        case .unsupported: lost(.unsupported)
        // Resetting or not yet known: another call follows.
        default: break
        }
    }

    func centralManager(
        _ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any], rssi RSSI: NSNumber
    ) {
        let id = peripheral.identifier
        guard heard[id] == nil, !passed.contains(id) else { return }
        heard[id] = peripheral
        peripheral.delegate = self
        central.connect(peripheral)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        peripheral.discoverServices([Self.service])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: (any Error)?) {
        forget(peripheral)
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: (any Error)?) {
        forget(peripheral)
    }
}

extension BluetoothRadio: CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: (any Error)?) {
        guard let service = peripheral.services?.first(where: { $0.uuid == Self.service }) else { return pass(peripheral) }
        peripheral.discoverCharacteristics([Self.info, asked], for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: (any Error)?) {
        let found = service.characteristics ?? []
        guard let info = found.first(where: { $0.uuid == Self.info }), found.contains(where: { $0.uuid == asked }) else {
            return pass(peripheral)
        }
        peripheral.readValue(for: info)
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: (any Error)?) {
        if characteristic.uuid == Self.info {
            said(peripheral, characteristic)
        } else if characteristic.uuid == asked {
            piece(peripheral, characteristic.value, failed: error != nil)
        }
    }

    func peripheral(
        _ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: (any Error)?
    ) {
        guard characteristic.uuid == asked, let asking, asking.box == peripheral.identifier else { return }
        guard error == nil, characteristic.isNotifying else { return finish(.failure(NearbyTrouble.unreachable)) }
        peripheral.writeValue(asking.request, for: characteristic, type: .withResponse)
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: (any Error)?) {
        guard error != nil, asking?.box == peripheral.identifier else { return }
        finish(.failure(NearbyTrouble.unreachable))
    }

    /// The box's own words: the one looked for goes on show.
    private func said(_ peripheral: CBPeripheral, _ characteristic: CBCharacteristic) {
        let id = peripheral.identifier
        guard ready[id] == nil else { return }
        guard let data = characteristic.value, let info = try? NearbyWire.info(data), wanted(info),
              let pair = characteristic.service?.characteristics?.first(where: { $0.uuid == asked }) else {
            return pass(peripheral)
        }
        ready[id] = pair
        out?.yield(.box(NearbyBox(id: id.uuidString, name: info.name)))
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

#if DEBUG
/// A pretend box for the simulator, which has no Bluetooth. `-FTWNearby`
/// says how the look goes: `found` shows the box a moment in, `none` never
/// does, and `again` shows it only once the owner looks again.
/// `-FTWNearbyLink <link>` is what the box hands over.
struct PretendRadio: NearbyRadio {
    enum Script: String {
        case found, none, again
    }

    let script: Script
    let link: String?
    private let looks = Looks()

    static func fromLaunch() -> PretendRadio? {
        guard let script = UserDefaults.standard.string(forKey: "FTWNearby").flatMap(Script.init) else { return nil }
        return PretendRadio(script: script, link: UserDefaults.standard.string(forKey: "FTWNearbyLink"))
    }

    func sightings() -> AsyncStream<NearbySighting> {
        let look = looks.next()
        let shows = switch script {
        case .found: true
        case .none: false
        case .again: look > 1
        }
        return AsyncStream { continuation in
            let wait = Task {
                continuation.yield(.available)
                guard shows else { return }
                try? await Task.sleep(for: .seconds(1.2))
                continuation.yield(.box(NearbyBox(id: "pretend", name: "FTW-7K2P")))
            }
            continuation.onTermination = { _ in wait.cancel() }
        }
    }

    func ask(_ box: NearbyBox, request: Data) async throws -> Data {
        try await Task.sleep(for: .seconds(1.5))
        guard let link else { throw NearbyTrouble.unreachable }
        return try NearbyWire.answer(to: request, link: link)
    }

    /// How many times the radio was asked to look.
    private final class Looks: @unchecked Sendable {
        private let lock = NSLock()
        private var count = 0

        func next() -> Int {
            lock.withLock {
                count += 1
                return count
            }
        }
    }
}
#endif

extension BluetoothRadio {
    /// The radio that looks for one box by its name, to reset it.
    static func forReset(boxNamed name: String) -> any NearbyRadio { BluetoothRadio(seeking: .box(named: name)) }
}

extension NearbyFinder {
    /// The finder this build looks with: Bluetooth, or in a debug build the
    /// pretend box a launch asked for.
    @MainActor static func forThisPhone() -> NearbyFinder {
        #if DEBUG
        if let pretend = PretendRadio.fromLaunch() { return NearbyFinder(radio: pretend) }
        #endif
        return NearbyFinder(radio: BluetoothRadio())
    }
}
