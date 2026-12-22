import FTWKit
import SwiftUI

func U(_ en: String) -> String { UpdateWords.text(en) }

/// Settings' row for the box's version: what runs, and a newer one when the
/// box offers it. It opens the version page.
struct BoxVersionRow: View {
    let version: BoxVersion

    var body: some View {
        PageLink { BoxVersionView(version: version) } label: {
            LabeledContent {
                Text(verbatim: UpdateWords.whole(version.running ?? "v0.000.0"))
                    .redacted(reason: version.running == nil ? .placeholder : [])
                    .contentTransition(.opacity)
            } label: {
                Label {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(U("FTW on your box"))
                        if let target = version.offer?.target, version.run == nil {
                            Text(UpdateWords.format("%@ is ready", target))
                                .font(.footnote)
                                .foregroundStyle(Theme.ink2)
                        }
                    }
                } icon: {
                    Image(systemName: "shippingbox")
                }
            }
        }
        .accessibilityIdentifier("settings.version")
        .animation(Theme.spring, value: version.offer)
        // Settings asks at most every five minutes; the page asks sooner.
        .task(id: version.streaming) { await version.load(maxAgeMs: 300_000) }
    }
}

/// Settings › FTW on your box: the version that runs and, on a box that
/// updates itself, the newer one with its notes and one button. The box
/// downloads, checks and restarts; this page follows each step and says
/// what runs when it is back.
struct BoxVersionView: View {
    let version: BoxVersion
    @Environment(\.pull) private var pull

    var body: some View {
        List {
            runs
            if let run = version.run { progress(run) }
            action
            notes
        }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
        .background(Theme.ground)
        .navigationTitle(U("Version"))
        .navigationBarTitleDisplayMode(.inline)
        .animation(Theme.spring, value: version.run)
        .animation(Theme.spring, value: version.phase)
        .task(id: version.streaming) { await version.load(maxAgeMs: 60_000) }
        // Always, so a pull looks for updates even while the page fits.
        .scrollBounceBehavior(.always, axes: .vertical)
        .refreshable {
            await pull()
            await version.load(force: true)
        }
    }

    /// What runs, the newer version, and in a sentence what the box offers
    /// or who updates FTW.
    private var runs: some View {
        Section {
            LabeledContent(U("Runs now")) {
                Text(verbatim: UpdateWords.whole(version.running ?? "v0.000.0"))
                    .redacted(reason: version.running == nil ? .placeholder : [])
                    .contentTransition(.numericText())
            }
            if let newer = version.offer?.newer, version.run?.outcome == nil {
                LabeledContent(U("Newer version"), value: UpdateWords.whole(newer))
            }
        } footer: {
            VStack(alignment: .leading, spacing: 4) {
                if let sentence { Text(sentence) }
                if case .host(.homeAssistant(let app?)) = version.phase {
                    Text(UpdateWords.format("Home Assistant app %@", app)).foregroundStyle(Theme.ink3)
                }
                if let problem = version.problem {
                    Text(problem).foregroundStyle(Theme.alarm)
                }
            }
        }
    }

    private var sentence: String? {
        guard version.heardFromBox else { return nil }
        if !version.canChange { return U("Updates are chosen by this home's owner.") }
        switch version.phase {
        case .unknown:
            return version.streaming ? U("Reading your box…") : U("Shown when your box is in reach.")
        case .askFirst:
            return U("Your box wants to know it is you before it says whether a newer version exists.")
        case .native:
            guard version.run == nil, let offer = version.offer else { return nil }
            return BoxVersion.sentence(offer, running: version.running ?? "")
        case .host(let host):
            return BoxVersion.sentence(host)
        case .oldBox:
            return AppWords.text("Your box doesn't have that yet — it may be running older software.")
        }
    }

    /// The one button: check with Face ID on an older box, update, or try
    /// a version that failed here again. None while a run is under way.
    @ViewBuilder private var action: some View {
        if version.canChange, version.run == nil || version.run?.outcome != nil {
            if version.phase == .askFirst {
                Section {
                    Button { Task { await version.checkWithProof() } } label: {
                        Text(U("Check for a newer version")).foregroundStyle(Theme.ink)
                    }
                    .disabled(version.busy || !version.streaming)
                    .accessibilityIdentifier("version.check")
                }
            } else if let offer = version.offer, offer.target != nil {
                Section {
                    Button { Task { await version.update() } } label: {
                        Text(offer == .retry(offer.target ?? "") ? U("Try this version again") : U("Update FTW"))
                            .fontWeight(.semibold)
                            .foregroundStyle(Theme.ink)
                    }
                    .disabled(version.busy || !version.streaming)
                    .accessibilityIdentifier("version.update")
                }
            }
        }
    }

    /// Where the update is: a sentence, then the box's three steps.
    private func progress(_ run: BoxVersion.Run) -> some View {
        Section {
            ForEach(version.steps) { step in
                HStack(spacing: 12) {
                    Image(systemName: Self.symbol(step.mark))
                        .foregroundStyle(step.mark == .failed ? Theme.alarm : step.mark == .waiting ? Theme.ink3 : Theme.ink)
                        .contentTransition(.symbolEffect(.replace))
                    Text(step.title).foregroundStyle(step.mark == .waiting ? Theme.ink2 : Theme.ink)
                    Spacer(minLength: 8)
                    if let detail = step.detail {
                        Text(detail)
                            .font(.subheadline)
                            .monospacedDigit()
                            .foregroundStyle(Theme.ink2)
                            .contentTransition(.numericText())
                    }
                }
                .accessibilityElement(children: .combine)
            }
        } header: {
            Text(version.headline ?? "")
                .textCase(nil)
                .font(.subheadline)
                .foregroundStyle(Theme.ink)
                .contentTransition(.opacity)
        } footer: {
            if case .failed(let message)? = run.outcome, !message.isEmpty {
                Text(verbatim: U("The box said") + ": " + message)
                    .font(Theme.mono(.caption2))
                    .foregroundStyle(Theme.ink3)
            }
        }
    }

    static func symbol(_ mark: UpdateStep.Mark) -> String {
        switch mark {
        case .waiting: return "circle"
        case .now: return "circle.circle"
        case .done: return "checkmark.circle.fill"
        case .failed: return "xmark.circle.fill"
        }
    }

    /// The newer version's notes, as the box read them.
    @ViewBuilder private var notes: some View {
        if case .native(let check) = version.phase, let newer = version.offer?.newer, !check.notes.isEmpty {
            Section {
                ForEach(Array(ReleaseNotes.blocks(check.notes).enumerated()), id: \.offset) { _, block in
                    Self.line(block)
                }
                if let url = check.notesURL {
                    Link(destination: url) {
                        Label(U("Full release notes"), systemImage: "arrow.up.right.square").foregroundStyle(Theme.ink)
                    }
                }
            } header: {
                Text(UpdateWords.format("What's new in %@", newer))
            }
        }
    }

    @ViewBuilder static func line(_ block: ReleaseNotes.Block) -> some View {
        switch block {
        case .heading(let text):
            Text(verbatim: text.uppercased())
                .font(Theme.mono(.caption2))
                .tracking(0.5)
                .foregroundStyle(Theme.ink2)
        case .item(let text):
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(verbatim: "•").foregroundStyle(Theme.ink3)
                Text(inline(text)).font(.subheadline)
            }
        case .paragraph(let text):
            Text(inline(text)).font(.subheadline)
        }
    }

    /// Backticks and emphasis as the notes mean them; the text as it came
    /// when it does not parse.
    static func inline(_ text: String) -> AttributedString {
        (try? AttributedString(markdown: text, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace))) ?? AttributedString(text)
    }
}
