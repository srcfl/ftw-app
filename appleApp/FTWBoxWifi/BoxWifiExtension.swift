@preconcurrency import AccessorySetupKit
import AccessoryTransportExtension
@preconcurrency import CoreBluetooth
import ExtensionFoundation
import Foundation
import FTWShared
import os
#if canImport(WiFiInfrastructure)
@preconcurrency import WiFiInfrastructure
#endif

private let log = Logger(subsystem: "energy.ftw.app.boxwifi", category: "share")

/// What became of a shared network, step by step, in the phone's system log.
/// A phone on a desk is read there by this extension's process alone
/// (`idevicesyslog -p FTWBoxWifi`): iOS lets nothing else out of the
/// extension, not even a notification to the app. Never a network's name or
/// its password.
private enum Step: String {
    /// iOS started the extension for a session.
    case started
    /// How many of our boxes iOS lists.
    case noAccessory, oneAccessory, severalAccessories
    /// The extension listens for the networks iOS shares with a box, or iOS
    /// would not say which it shares.
    case listening, noProvider
    /// iOS said something about sharing with no network in it, or with one.
    case eventWithoutNetwork, network
    /// iOS's own question about sharing went up, or would not.
    case asked, askFailed
    /// The network is not one a box can join, or not one it takes.
    case notAHomeNetwork, doesNotFit
    /// The way to the box over Bluetooth.
    case boxNotFound, connecting, connected, connectFailed, disconnected, noService, noCharacteristic
    /// The network on its way: written, taken, refused, given up.
    case writing, written, refusedNotEncrypted, refusedNotPaired, refused, gaveUp

    func say() { log.notice("step: \(rawValue, privacy: .public)") }
}

/// Carries the Wi-Fi network iOS shares with a new box to that box. Proposed,
/// with Bluetooth setup.
///
/// The box was set up through iOS's accessory card, so iOS starts this
/// extension when the phone is connected to it. iOS hands over the network
/// the owner chose to share, password included (Wi-Fi Infrastructure); this
/// extension writes it on the box's setup service over the encrypted link
/// (`NearbyNetwork`), and the box joins it. The app reads from the box how
/// that went. Nothing here keeps or logs a password.
@main
struct BoxWifiExtension: AccessoryTransportAppExtension {
    @AppExtensionPoint.Bind
    static var boundExtensionPoint: AppExtensionPoint {
        AppExtensionPoint.Identifier("com.apple.accessory-transport-extension")
    }

    func accept(sessionRequest: AccessoryTransportSession.Request) -> AccessoryTransportSession.Request.Decision {
        #if canImport(WiFiInfrastructure)
        sessionRequest.accept { BoxWifiSession() }
        #else
        // A simulator has no Wi-Fi Infrastructure.
        sessionRequest.reject(error: .unsupported)
        #endif
    }
}

#if canImport(WiFiInfrastructure)

/// One session of iOS's with the boxes this phone set up. Every stored
/// property is touched on `queue` alone, the queue AccessorySetupKit and Core
/// Bluetooth call back on.
final class BoxWifiSession: AccessoryTransportSession.EventHandler, @unchecked Sendable {
    private let queue = DispatchQueue(label: "energy.ftw.app.boxwifi")
    private let accessories = ASAccessorySession()
    /// One listener for each box iOS lists, by its Bluetooth identifier: a
    /// phone can have set up more than one, and each is to have its own
    /// network.
    private var listening: [UUID: Task<Void, Never>] = [:]
    private var couriers: [UUID: BoxCourier] = [:]

    init() {
        Step.started.say()
        accessories.activate(on: queue) { [weak self] event in self?.handle(event) }
    }

    /// iOS ended the session. This has to be here, although iOS has a default
    /// for it that does nothing: the SDK says the default is in iOS 26.2 and
    /// iOS 26.3.1 does not have it, so the extension asked for it and was
    /// killed at every start, and no network was ever shared (an iPhone 17,
    /// 17 December 2026). `appleApp/scripts/check-box-wifi.sh` guards it.
    func invalidationHandler(error: AccessoryTransportSession.Error?) {
        queue.async { [self] in stop() }
    }

    private func stop() {
        listening.values.forEach { $0.cancel() }
        listening = [:]
        couriers = [:]
    }

    private func handle(_ event: ASAccessoryEvent) {
        switch event.eventType {
        case .activated, .accessoryAdded, .accessoryChanged, .accessoryRemoved:
            follow()
        case .invalidated:
            stop()
        default:
            break
        }
    }

    /// Listens for every box iOS lists now, and stops for one it dropped.
    private func follow() {
        let boxes = accessories.accessories.compactMap { box in box.bluetoothIdentifier.map { ($0, box) } }
        switch boxes.count {
        case 0: Step.noAccessory.say()
        case 1: Step.oneAccessory.say()
        default: Step.severalAccessories.say()
        }
        let now = Set(boxes.map(\.0))
        for gone in listening.keys where !now.contains(gone) {
            listening.removeValue(forKey: gone)?.cancel()
            couriers.removeValue(forKey: gone)
        }
        for (id, box) in boxes where listening[id] == nil {
            let courier = BoxCourier(box: id, queue: queue)
            couriers[id] = courier
            listening[id] = Task { await Self.listen(box, courier: courier) }
        }
    }

    /// Hands each network iOS shares to the box: the newest, which is the
    /// one the iPhone is on when the owner shares it.
    private static func listen(_ box: ASAccessory, courier: BoxCourier) async {
        do {
            let provider = try await WINetworkSharingProvider(for: box)
            Step.listening.say()
            for try await event in provider.networkEvents() {
                if event.appRequestedSharing || event.newShareableNetworkAvailable {
                    do {
                        _ = try await provider.presentAskToShareUI(scanProvider: nil)
                        Step.asked.say()
                    } catch {
                        Step.askFailed.say()
                        log.error("ask to share: \(String(describing: error), privacy: .public)")
                    }
                }
                guard let newest = event.networks.max(by: { $0.lastModified < $1.lastModified }) else {
                    Step.eventWithoutNetwork.say()
                    continue
                }
                Step.network.say()
                courier.send(newest)
            }
        } catch {
            Step.noProvider.say()
            log.error("no shared networks: \(String(describing: error), privacy: .public)")
        }
    }

    @available(iOS 26.5, *)
    func sessionInvalidated(error: AccessoryTransportSession.Error?) {
        listening.values.forEach { $0.cancel() }
        accessories.invalidate()
    }

    @available(iOS 26.5, *)
    func messageReceived(_ message: TransportMessage, completion: @escaping @Sendable (AccessoryMessage.Result) -> Void) {
        completion(.success)
    }
}

/// Writes networks to the box over Core Bluetooth. A network waits until the
/// link and the characteristic are there, and is kept until the box has
/// taken it; a newer one replaces it. Nothing here gives up at the first
/// thing that is not there yet: the box found a moment later, a link that
/// would not come up, a write refused while the link is still being
/// encrypted are each tried again, a bounded number of times.
final class BoxCourier: NSObject, CBCentralManagerDelegate, CBPeripheralDelegate, @unchecked Sendable {
    private static let service = CBUUID(string: NearbyNetwork.service)
    private static let network = CBUUID(string: NearbyNetwork.characteristic)
    /// How often one network is tried before the courier lets it go, and
    /// how long it waits between two tries.
    private static let tries = 8
    private static let pause: TimeInterval = 2

    private let box: UUID
    private let queue: DispatchQueue
    private var central: CBCentralManager?
    private var peripheral: CBPeripheral?
    private var characteristic: CBCharacteristic?
    /// The network to write, and the one a write is out for.
    private var waiting: Data?
    private var writing: Data?
    private var tried = 0
    private var retry: DispatchWorkItem?

    init(box: UUID, queue: DispatchQueue) {
        self.box = box
        self.queue = queue
        super.init()
        queue.async { self.central = CBCentralManager(delegate: self, queue: queue) }
    }

    func send(_ network: WINetworkSharingProvider.Network) {
        let password: String
        switch network.credentials {
        case .none: password = ""
        case .password(let given): password = given
        default:
            Step.notAHomeNetwork.say()
            log.info("a shared network the box cannot join: not a home network")
            return
        }
        let wpa3Only = network.securityPolicy == [.wpa3]
        do {
            let bytes = try NearbyNetwork.bytes(name: network.ssid.data, password: password,
                                                hidden: !network.isSSIDBroadcast, wpa3Only: wpa3Only)
            queue.async {
                self.waiting = bytes
                self.tried = 0
                self.carry()
            }
        } catch {
            Step.doesNotFit.say()
            log.info("a shared network the box cannot take: \(String(describing: error), privacy: .public)")
        }
    }

    /// Takes the next step towards the box having the waiting network:
    /// find the box, connect, find where to write, write.
    private func carry() {
        guard waiting != nil, writing == nil, let central, central.state == .poweredOn else { return }
        guard let peripheral = peripheral ?? find(central) else {
            Step.boxNotFound.say()
            return again()
        }
        switch peripheral.state {
        case .connected:
            guard let characteristic else {
                peripheral.discoverServices([Self.service])
                return again()
            }
            writing = waiting
            waiting = nil
            Step.writing.say()
            peripheral.writeValue(writing ?? Data(), for: characteristic, type: .withResponse)
        case .connecting:
            again()
        default:
            Step.connecting.say()
            central.connect(peripheral)
            again()
        }
    }

    /// The box among the Bluetooth devices iOS gives this extension: by its
    /// identifier, or as a device the phone is connected to that offers the
    /// setup service, which the app is while it sets the box up.
    private func find(_ central: CBCentralManager) -> CBPeripheral? {
        let found = central.retrievePeripherals(withIdentifiers: [box]).first
            ?? central.retrieveConnectedPeripherals(withServices: [Self.service]).first { $0.identifier == box }
        found?.delegate = self
        peripheral = found
        return found
    }

    /// Looks again in a moment, while there is a network to carry and tries left.
    private func again() {
        retry?.cancel()
        guard waiting != nil || writing != nil else { return }
        tried += 1
        guard tried <= Self.tries else {
            Step.gaveUp.say()
            log.info("the network did not reach the box in \(Self.tries) tries")
            waiting = nil
            writing = nil
            return
        }
        let item = DispatchWorkItem { [weak self] in self?.carry() }
        retry = item
        queue.asyncAfter(deadline: .now() + Self.pause, execute: item)
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        carry()
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        Step.connected.say()
        peripheral.discoverServices([Self.service])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: (any Error)?) {
        Step.connectFailed.say()
        again()
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: (any Error)?) {
        Step.disconnected.say()
        characteristic = nil
        // A write that was out when the link went is owed again.
        if let lost = writing, waiting == nil { waiting = lost }
        writing = nil
        // Back in range, the box takes what is waiting.
        central.connect(peripheral)
        again()
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: (any Error)?) {
        guard let service = peripheral.services?.first(where: { $0.uuid == Self.service }) else {
            Step.noService.say()
            return again()
        }
        peripheral.discoverCharacteristics([Self.network], for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: (any Error)?) {
        characteristic = service.characteristics?.first(where: { $0.uuid == Self.network })
        if characteristic == nil {
            Step.noCharacteristic.say()
            return again()
        }
        carry()
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: (any Error)?) {
        guard let error else {
            Step.written.say()
            log.info("the network went to the box")
            writing = nil
            tried = 0
            retry?.cancel()
            // A newer network that came meanwhile goes next.
            return carry()
        }
        // The box takes a network on an encrypted link only. iOS encrypts
        // the link with the bond its card made when the box says so, and
        // the first write can come back refused while it does: the network
        // is kept and written again.
        switch (error as NSError).code {
        case CBATTError.insufficientEncryption.rawValue: Step.refusedNotEncrypted.say()
        case CBATTError.insufficientAuthentication.rawValue: Step.refusedNotPaired.say()
        default: Step.refused.say()
        }
        log.info("the box did not take the network: \(error.localizedDescription, privacy: .public)")
        if waiting == nil { waiting = writing }
        writing = nil
        again()
    }
}
#endif
