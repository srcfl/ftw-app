import FTWKit
import PhotosUI
import SwiftUI

/// The other ways in, for a box that is already set up: Home Assistant,
/// Docker, an older box, or a second phone. The start screen leads here
/// through one row under Discover; the camera comes first, and what needs no
/// camera stands under it.

/// Rows of ways in, in one group in the colours of what can be tapped. The
/// start has one, the camera two.
struct PairWays<Rows: View>: View {
    @ViewBuilder var rows: Rows
    @Environment(\.colorScheme) private var look

    var body: some View {
        VStack(spacing: 0) { rows }
            // In light the control's own grey reads as switched off; white
            // in the same edge reads as a button.
            .background(look == .dark ? Theme.control : Theme.raised, in: .rect(cornerRadius: 18, style: .continuous))
            .overlay { RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(Theme.controlEdge, lineWidth: 1) }
            .clipShape(.rect(cornerRadius: 18, style: .continuous))
    }
}

/// One way in: what it reads, what it is, and that it leads on.
struct PairWayLabel: View {
    let symbol: String
    let title: String
    var detail: String? = nil

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: symbol)
                .font(detail == nil ? .body : .title)
                .foregroundStyle(detail == nil ? Theme.fgDim : Theme.fg)
                .frame(width: 36)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(detail == nil ? .body : .body.weight(.semibold))
                    .foregroundStyle(Theme.fg)
                if let detail {
                    Text(detail)
                        .font(.callout)
                        .foregroundStyle(Theme.fgDim)
                }
            }
            .multilineTextAlignment(.leading)
            .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 8)
            Image(systemName: "chevron.right")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Theme.fgMuted)
                .accessibilityHidden(true)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, detail == nil ? 12 : 14)
        .frame(minHeight: detail == nil ? 52 : 72)
        .contentShape(.rect)
    }
}

/// A row answers the finger as the system's own rows do.
struct PairWayStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(Theme.fg.opacity(configuration.isPressed ? 0.06 : 0))
            .animation(.easeOut(duration: 0.15), value: configuration.isPressed)
    }
}

/// The words at the top of a way in, centred as every chapter of the setup.
struct PairHeadline: View {
    let title: String
    let note: String

    var body: some View {
        VStack(spacing: 8) {
            Text(title)
                .font(.title.weight(.semibold))
                .foregroundStyle(Theme.fg)
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("pair.title")
            Text(note)
                .font(.callout)
                .foregroundStyle(Theme.fgDim)
        }
        .multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity)
    }
}

/// The camera, and where the code it looks for is. The frame is as large as
/// the page leaves it under its words, whatever the text size; where that is
/// too little, the page scrolls.
struct PairScan: View {
    let model: PairModel
    let room: CGSize
    @State private var read = false
    @State private var words: CGFloat = 88

    private var side: CGFloat { max(min(room.width, 380, max(180, room.height - words - 20)), 1) }

    var body: some View {
        VStack(spacing: 20) {
            PairHeadline(
                title: L("Scan the QR code"),
                note: L("It is on the box's page in your browser:\nSettings → FTW app → Show pairing code")
            )
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { words = $0 }
            QRScanner { code in
                NearbyTrace.say("pair: a code was read")
                read = true
                Task { await model.pair(code) }
            }
            .frame(width: side, height: side)
            .clipShape(.rect(cornerRadius: 28, style: .continuous))
            .overlay { RoundedRectangle(cornerRadius: 28, style: .continuous).strokeBorder(Theme.line, lineWidth: 1) }
            if let message = model.message {
                Problem(message)
                    .multilineTextAlignment(.center)
                    .accessibilityIdentifier("pair.problem")
            }
        }
        .sensoryFeedback(.success, trigger: read) { _, now in now }
    }
}

/// What needs no camera: the code typed, a link pasted, or a picture.
struct PairScanWays: View {
    let model: PairModel
    @State private var picture: PhotosPickerItem?

    var body: some View {
        PairWays {
            Button { model.enterCode() } label: {
                PairWayLabel(symbol: "keyboard", title: L("Enter a code or paste a link"))
            }
            .accessibilityIdentifier("pair.enterCode")
            Divider().overlay(Theme.controlEdge).padding(.leading, 66)
            PhotosPicker(selection: $picture, matching: .images) {
                PairWayLabel(symbol: "photo", title: L("Choose a picture of the QR code"))
            }
            .accessibilityIdentifier("pair.picture")
        }
        .buttonStyle(PairWayStyle())
        .onChange(of: picture) { _, item in read(item) }
    }

    private func read(_ item: PhotosPickerItem?) {
        guard let item else { return }
        Task {
            let data = try? await item.loadTransferable(type: Data.self)
            picture = nil
            if let link = data.flatMap(PairingImage.link(in:)) {
                await model.pair(link)
            } else {
                model.noCodeFound()
            }
        }
    }
}

/// The short code with the box's address, or a whole link.
struct PairCode: View {
    @Bindable var model: PairModel
    let connect: () -> Void
    private enum Field { case code, address, password }
    @FocusState private var typing: Field?
    @Environment(\.colorScheme) private var look

    var body: some View {
        VStack(spacing: 20) {
            PairHeadline(
                title: L("Enter the code"),
                note: L("Choose Use a pairing code on the box's page, under Settings → FTW app. Or paste the whole link.")
            )
            VStack(spacing: 0) {
                HStack(spacing: 10) {
                    field(L("Code or link")) {
                        TextField(L("Code or link"), text: $model.code, prompt: Text(verbatim: "7K2P-9JGQ"))
                            .font(Theme.mono(.body, weight: .medium))
                            .keyboardType(.asciiCapable)
                            .submitLabel(.go)
                            .focused($typing, equals: .code)
                            .accessibilityIdentifier("pair.code")
                    }
                    PasteButton(payloadType: String.self) { values in
                        if let value = values.first { model.code = value }
                    }
                    .labelStyle(.titleOnly)
                    .buttonBorderShape(.capsule)
                    // iOS writes white on this button whatever the tint, and
                    // dims a light one until it looks switched off.
                    .tint(look == .dark ? Theme.controlEdge : Theme.fgDim)
                }
                .padding(.trailing, 12)
                if !model.codeHasAddress {
                    Divider().overlay(Theme.line)
                    field(L("Box address")) {
                        TextField(L("Box address"), text: $model.boxAddress)
                            .textContentType(.URL)
                            .keyboardType(.URL)
                            .submitLabel(.go)
                            .focused($typing, equals: .address)
                            .accessibilityIdentifier("pair.address")
                    }
                }
                if model.needsPassword {
                    Divider().overlay(Theme.line)
                    field(L("House password")) {
                        SecureField(L("House password"), text: $model.password)
                            .textContentType(.password)
                            .submitLabel(.go)
                            .focused($typing, equals: .password)
                            .accessibilityIdentifier("pair.password")
                    }
                }
            }
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .onSubmit(connect)
            .background(Theme.surfaceRaised, in: .rect(cornerRadius: 18, style: .continuous))
            .overlay { RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(Theme.line, lineWidth: 1) }
            if let message = model.message {
                Problem(message)
                    .multilineTextAlignment(.center)
                    .accessibilityIdentifier("pair.problem")
            } else {
                Text(model.codeHasAddress ? L("The link says which box it is.") : L("Stay on your home Wi-Fi. Home Assistant shows the QR code and the link, not the short code."))
                    .font(.footnote)
                    .foregroundStyle(Theme.fgDim)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .animation(Theme.spring, value: model.codeHasAddress)
        .animation(Theme.spring, value: model.needsPassword)
        .onChange(of: model.needsPassword) { _, needs in
            if needs { typing = .password }
        }
    }

    /// A field keeps its name over it, also once something is typed.
    private func field(_ name: String, @ViewBuilder _ input: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(name)
                .font(.footnote)
                .foregroundStyle(Theme.fgDim)
                .accessibilityHidden(true)
            input()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16)
        .padding(.vertical, 11)
    }
}
