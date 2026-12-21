import AVFoundation
import FTWKit
import SwiftUI

/// Reads a pairing QR, or an assistant's consent QR, through the camera.
/// The first code that looks like an FTW link is handed over once; the
/// camera stops at that moment.
///
/// The picture fills whatever frame it is given, with four corners round the
/// place the code goes, in the light of the pairing screen's ring. They
/// settle once as the picture comes and then hold still. A phone that may
/// not use its camera, or has none, says so in the same frame.
struct QRScanner: View {
    var onCode: (String) -> Void
    @State private var view: Sight = .asking
    /// Kept, not asked for as the frame draws: the answer to the system's
    /// question must draw the frame again.
    @State private var allowed = AVCaptureDevice.authorizationStatus(for: .video) == .authorized
    @State private var settled = false
    @Environment(\.accessibilityReduceMotion) private var still
    @Environment(\.openURL) private var openURL

    /// What the frame shows.
    private enum Sight: String {
        /// The system asks, or the picture is on its way.
        case asking
        case showing
        case refused
        case none
    }

    static func looksLikePairing(_ text: String) -> Bool {
        text.contains("ftw.energy") || text.contains("/p#")
    }

    var body: some View {
        ZStack {
            Color.black
            switch view {
            case .asking, .showing:
                if allowed {
                    CameraView(onCode: onCode, onPicture: { view = .showing }, onTrouble: { view = .none })
                    // The picture comes out from under the dark: a preview
                    // that is itself see-through need not be drawn, and then
                    // never says that it runs.
                    Color.black.opacity(view == .showing ? 0 : 1)
                }
                Corners(inset: settled ? 0.17 : 0.09)
                    .stroke(Theme.solar, style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round))
                    .opacity(view == .showing ? 1 : 0.35)
            case .refused:
                word(L("FTW may not use the camera."), L("Allow it in Settings, or use one of the ways below.")) {
                    Button(L("Open Settings")) {
                        if let settings = URL(string: UIApplication.openSettingsURLString) { openURL(settings) }
                    }
                    .buttonStyle(.glass)
                    .accessibilityIdentifier("pair.cameraSettings")
                }
            case .none:
                word(L("No camera here."), L("Use one of the ways below.")) { EmptyView() }
            }
        }
        // The frame is dark in both looks, as a camera is.
        .environment(\.colorScheme, .dark)
        .animation(still ? nil : .easeOut(duration: 0.35), value: view)
        .animation(still ? nil : .spring(duration: 0.7, bounce: 0.2), value: settled)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("pair.camera")
        .accessibilityLabel(L("Camera"))
        .accessibilityValue(view.rawValue)
        .onChange(of: view, initial: true) { _, now in
            NearbyTrace.say("pair: camera \(now.rawValue)")
            if now == .showing { settled = true }
        }
        .task {
            switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .authorized: break
            case .notDetermined:
                allowed = await AVCaptureDevice.requestAccess(for: .video)
                if !allowed { view = .refused }
            default: view = .refused
            }
            if view == .asking, AVCaptureDevice.default(for: .video) == nil { view = .none }
        }
    }

    /// Why there is no picture, in the room it would have had.
    private func word(_ title: String, _ help: String, @ViewBuilder _ action: () -> some View) -> some View {
        VStack(spacing: 10) {
            Image(systemName: "video.slash")
                .font(.title2)
                .foregroundStyle(Theme.fgDim)
                .padding(.bottom, 4)
                .accessibilityHidden(true)
            Text(title).font(.body.weight(.semibold)).foregroundStyle(Theme.fg)
            Text(help).font(.callout).foregroundStyle(Theme.fgDim)
            action().padding(.top, 8)
        }
        .multilineTextAlignment(.center)
        .padding(24)
    }
}

/// Four corners round the middle of a square. `inset` is how far in they
/// stand, as a part of its side.
private struct Corners: Shape {
    var inset: CGFloat
    var animatableData: CGFloat {
        get { inset }
        set { inset = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let side = min(rect.width, rect.height)
        let box = CGRect(x: rect.midX - side / 2, y: rect.midY - side / 2, width: side, height: side)
            .insetBy(dx: side * inset, dy: side * inset)
        let round = side * 0.06
        let arm = side * 0.11
        var path = Path()
        for (x, y, across, down) in [(box.minX, box.minY, 1.0, 1.0), (box.maxX, box.minY, -1, 1), (box.maxX, box.maxY, -1, -1), (box.minX, box.maxY, 1, -1)] {
            path.move(to: CGPoint(x: x, y: y + down * (round + arm)))
            path.addLine(to: CGPoint(x: x, y: y + down * round))
            path.addQuadCurve(to: CGPoint(x: x + across * round, y: y), control: CGPoint(x: x, y: y))
            path.addLine(to: CGPoint(x: x + across * (round + arm), y: y))
        }
        return path
    }
}

/// The capture session, started and stopped off the main thread as
/// AVFoundation asks. Held in a box so the closures that move it are honest
/// about crossing threads.
private final class CaptureBox: @unchecked Sendable {
    let session = AVCaptureSession()
    private let queue = DispatchQueue(label: "energy.ftw.camera")

    func start() { queue.async { self.session.startRunning() } }
    func stop() { queue.async { self.session.stopRunning() } }
}

private struct CameraView: UIViewRepresentable {
    var onCode: (String) -> Void
    /// The camera's picture is on the screen.
    var onPicture: () -> Void
    /// The camera could not be opened.
    var onTrouble: () -> Void

    func makeUIView(context: Context) -> PreviewView {
        let view = PreviewView()
        context.coordinator.attach(view)
        return view
    }

    func updateUIView(_ view: PreviewView, context: Context) {
        context.coordinator.onCode = onCode
        context.coordinator.onPicture = onPicture
    }

    static func dismantleUIView(_ view: PreviewView, coordinator: Coordinator) {
        coordinator.capture.stop()
    }

    func makeCoordinator() -> Coordinator { Coordinator(onCode: onCode, onPicture: onPicture, onTrouble: onTrouble) }

    final class PreviewView: UIView {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
        var preview: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
    }

    @MainActor
    final class Coordinator: NSObject {
        let capture = CaptureBox()
        var onCode: (String) -> Void
        var onPicture: () -> Void
        private let onTrouble: () -> Void
        private var done = false
        private var picture: NSKeyValueObservation?

        init(onCode: @escaping (String) -> Void, onPicture: @escaping () -> Void, onTrouble: @escaping () -> Void) {
            self.onCode = onCode
            self.onPicture = onPicture
            self.onTrouble = onTrouble
        }

        func attach(_ view: PreviewView) {
            guard open(view) else {
                // Told once the view is in place, not while it is made.
                Task { self.onTrouble() }
                return
            }
            // The layer says itself when frames reach the screen.
            picture = view.preview.observe(\.isPreviewing, options: [.initial, .new]) { [weak self] layer, _ in
                guard layer.isPreviewing else { return }
                Task { @MainActor in self?.onPicture() }
            }
            capture.start()
        }

        private func open(_ view: PreviewView) -> Bool {
            let session = capture.session
            guard let device = AVCaptureDevice.default(for: .video),
                  let input = try? AVCaptureDeviceInput(device: device),
                  session.canAddInput(input) else { return false }
            session.addInput(input)
            let output = AVCaptureMetadataOutput()
            guard session.canAddOutput(output) else { return false }
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: .main)
            output.metadataObjectTypes = [.qr]
            view.preview.session = session
            view.preview.videoGravity = .resizeAspectFill
            return true
        }

        func found(_ text: String) {
            guard !done, QRScanner.looksLikePairing(text) else { return }
            done = true
            capture.stop()
            onCode(text)
        }
    }
}

extension CameraView.Coordinator: @preconcurrency AVCaptureMetadataOutputObjectsDelegate {
    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
        for object in metadataObjects {
            if let text = (object as? AVMetadataMachineReadableCodeObject)?.stringValue { found(text) }
        }
    }
}
