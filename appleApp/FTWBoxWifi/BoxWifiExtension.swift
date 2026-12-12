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

/// One session with one box. Every stored property is touched on `queue`
/// alone, the queue AccessorySetupKit and Core Bluetooth call back on.
final class BoxWifiSession: AccessoryTransportSession.EventHandler, @unchecked Sendable {
    private let queue = DispatchQueue(label: "energy.ftw.app.boxwifi")
    private let accessories = ASAccessorySession()
    private var courier: BoxCourier?
    private var listening: Task<Void, Never>?

    init() {
        accessories.activate(on: queue) { [weak self] event in self?.handle(event) }
    }

    private func handle(_ event: ASAccessoryEvent) {
        switch event.eventType {
        case .activated:
            guard listening == nil, let box = accessories.accessories.first, let id = box.bluetoothIdentifier else { return }
            let courier = BoxCourier(box: id, queue: queue)
            self.courier = courier
            listening = Task { await Self.listen(box, courier: courier) }
        case .invalidated:
            listening?.cancel()
        default:
            break
        }
    }

    /// Hands each network iOS shares to the box: the newest, which is the
    /// one the iPhone is on when the owner shares it.
    private static func listen(_ box: ASAccessory, courier: BoxCourier) async {
        do {
            let provider = try await WINetworkSharingProvider(for: box)
            for try await event in provider.networkEvents() {
                if event.appRequestedSharing || event.newShareableNetworkAvailable {
                    do {
                        _ = try await provider.presentAskToShareUI(scanProvider: nil)
                    } catch {
                        log.error("ask to share: \(String(describing: error), privacy: .public)")
                    }
                }
                guard let newest = event.networks.max(by: { $0.lastModified < $1.lastModified }) else { continue }
                courier.send(newest)
            }
        } catch {
            log.error("no shared networks: \(String(describing: error), privacy: .public)")
        }
    }

    @available(iOS 26.5, *)
    func sessionInvalidated(error: AccessoryTransportSession.Error?) {
        listening?.cancel()
        accessories.invalidate()
    }

    @available(iOS 26.5, *)
    func messageReceived(_ message: TransportMessage, completion: @escaping @Sendable (AccessoryMessage.Result) -> Void) {
        completion(.success)
    }
}

/// Writes networks to the box over Core Bluetooth. A network waits until the
/// link and the characteristic are there; a newer one replaces it.
final class BoxCourier: NSObject, CBCentralManagerDelegate, CBPeripheralDelegate, @unchecked Sendable {
    private static let service = CBUUID(string: NearbyNetwork.service)
    private static let network = CBUUID(string: NearbyNetwork.characteristic)

    private let box: UUID
    private let queue: DispatchQueue
    private var central: CBCentralManager?
    private var peripheral: CBPeripheral?
    private var characteristic: CBCharacteristic?
    private var waiting: Data?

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
            log.info("a shared network the box cannot join: not a home network")
            return
        }
        let wpa3Only = network.securityPolicy == [.wpa3]
        do {
            let bytes = try NearbyNetwork.bytes(name: network.ssid.data, password: password,
                                                hidden: !network.isSSIDBroadcast, wpa3Only: wpa3Only)
            queue.async {
                self.waiting = bytes
                self.write()
            }
        } catch {
            log.info("a shared network the box cannot take: \(String(describing: error), privacy: .public)")
        }
    }

    private func write() {
        guard let bytes = waiting, let peripheral, peripheral.state == .connected, let characteristic else { return }
        waiting = nil
        peripheral.writeValue(bytes, for: characteristic, type: .withResponse)
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        guard central.state == .poweredOn, peripheral == nil,
              let found = central.retrievePeripherals(withIdentifiers: [box]).first else { return }
        peripheral = found
        found.delegate = self
        central.connect(found)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        peripheral.discoverServices([Self.service])
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: (any Error)?) {
        characteristic = nil
        // Back in range, the box takes what is waiting.
        central.connect(peripheral)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: (any Error)?) {
        guard let service = peripheral.services?.first(where: { $0.uuid == Self.service }) else { return }
        peripheral.discoverCharacteristics([Self.network], for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: (any Error)?) {
        characteristic = service.characteristics?.first(where: { $0.uuid == Self.network })
        write()
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: (any Error)?) {
        if let error {
            log.info("the box did not take the network: \(error.localizedDescription, privacy: .public)")
        } else {
            log.info("the network went to the box")
        }
    }
}
#endif
