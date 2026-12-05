import Foundation
@testable import FTWKit
import FTWShared

/// One WebSocket that carries the box session's frames as they are, for
/// tests that want the whole stack (socket, Noise, frames, session) against
/// the simulated box without FTW Cloud in between. It names itself as the
/// tunnel, which carries every real box session, and nothing above it learns
/// the socket went away: it dials again on its own.
///
/// Frames are never queued across a reconnect: an old instruction arriving
/// as if new is what `notValidAfterMs` exists to prevent, so sending on a
/// carrier that is not open drops the frame. The session re-handshakes and
/// asks again.
@MainActor
final class SocketCarrier: Carrier {
    /// FTW Cloud's close when the home has as many sessions as it allows.
    nonisolated static let closeBusy = CloudWire.closeBusy

    static let backoffBaseMs: Double = 500
    static let backoffCapMs: Double = 60_000

    let kind: CarrierKind = .tunnel
    private(set) var status: CarrierStatus = .connecting

    private let url: URL
    private let scheduler: Scheduler
    private let makeSocket: WebSocketFactory

    private var socket: WebSocketConnection?
    private var socketGeneration = 0
    private var dialledAtMs: Double = 0
    private var attempt = 0
    private var retry: Cancellable?
    private var shutdown = false

    private var onFrame: @MainActor (Bytes) -> Void = { _ in }
    private var onStatus: @MainActor (CarrierStatus) -> Void = { _ in }

    init(url: URL = URL(string: "wss://box.test")!, scheduler: Scheduler, makeSocket: @escaping WebSocketFactory) {
        self.url = url
        self.scheduler = scheduler
        self.makeSocket = makeSocket
        dial()
    }

    func setHandlers(onFrame: @escaping @MainActor (Bytes) -> Void, onStatus: @escaping @MainActor (CarrierStatus) -> Void) {
        self.onFrame = onFrame
        self.onStatus = onStatus
    }

    @discardableResult
    func send(_ frame: Bytes) -> Bool {
        guard status.isOpen, let socket else { return false }
        socket.send(frame)
        return true
    }

    /// Drop an apparently live socket and dial now, after a foreground wake.
    func wake() {
        if shutdown { return }
        // A dial started within the last second is kept: the app's own wake
        // and the network's can land together.
        if status == .connecting, socket != nil, scheduler.nowMs - dialledAtMs < 1_000 { return }
        retry?.cancel()
        retry = nil
        attempt = 0
        drop()
        dial()
    }

    func close(reason: String = "closed by client") {
        if shutdown { return }
        shutdown = true
        retry?.cancel()
        retry = nil
        drop()
        setStatus(.closed(reason: reason, retryable: false))
        onFrame = { _ in }
        onStatus = { _ in }
    }

    private func dial() {
        if shutdown { return }
        setStatus(.connecting)
        dialledAtMs = scheduler.nowMs
        socketGeneration += 1
        let generation = socketGeneration
        socket = makeSocket(url, WebSocketEvents(
            onOpen: { [weak self] in
                guard let self, generation == self.socketGeneration else { return }
                self.setStatus(.open(sinceMs: self.scheduler.nowMs))
            },
            onText: { _ in },
            onBinary: { [weak self] bytes in
                guard let self, generation == self.socketGeneration else { return }
                self.onBinary(bytes)
            },
            onClose: { [weak self] code, _ in
                guard let self, generation == self.socketGeneration else { return }
                self.onClose(code: code)
            }
        ))
    }

    private func onBinary(_ bytes: Bytes) {
        guard status.isOpen else { return }
        // Only a delivered frame proves the path works, so this is where the
        // dial backoff resets.
        attempt = 0
        onFrame(bytes)
    }

    private func onClose(code: Int) {
        if shutdown { return }
        socket = nil
        socketGeneration += 1
        setStatus(.closed(reason: Self.closeReason(code), retryable: true))
        schedule(backoff())
    }

    /// Full jitter: the whole delay is random, so peers never resynchronise.
    private func backoff() -> Double {
        let ceiling = min(Self.backoffCapMs, Self.backoffBaseMs * pow(2, Double(attempt)))
        attempt = min(attempt + 1, 16)
        return scheduler.random() * ceiling
    }

    private func schedule(_ delayMs: Double) {
        retry?.cancel()
        retry = scheduler.after(delayMs) { [weak self] in
            guard let self else { return }
            self.retry = nil
            self.dial()
        }
    }

    private func drop() {
        socketGeneration += 1
        socket?.close()
        socket = nil
    }

    private func setStatus(_ next: CarrierStatus) {
        switch (status, next) {
        case (.connecting, .connecting), (.open, .open):
            return
        case let (.closed(a, _), .closed(b, _)) where a == b:
            return
        default:
            status = next
            onStatus(next)
        }
    }

    nonisolated static func closeReason(_ code: Int) -> String {
        code == closeBusy ? CarrierStatus.busyReason : "connection lost"
    }
}
