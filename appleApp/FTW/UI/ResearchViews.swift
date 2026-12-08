import FTWKit
import SwiftUI

/// The one-time ask: share the home's energy days with FTW research
/// (Fredrik, 1 Dec 2026: say clearly that we appreciate it, keep it a free
/// choice, and put it where it is seen). A flask in Now's bar opens it, so
/// the page still fits one screen (Fredrik, 8 Dec 2026). Two answers of
/// equal weight and nothing picked before the owner picks. Either answer
/// is the box's to keep, and the flask goes for good; the switch stays in
/// Settings.
struct ResearchSheet: View {
    let research: ResearchShare

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text(ResearchWords.text("Help FTW plan better"))
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(Theme.ink)
                Text(ResearchWords.text("Share your home's energy data with FTW research. It trains better forecasts and plans for every home. We'd really appreciate it."))
                    .font(.subheadline)
                    .foregroundStyle(Theme.ink2)
                    .fixedSize(horizontal: false, vertical: true)
                HStack(spacing: 12) {
                    Button { Task { await research.answer(true) } } label: {
                        Text(ResearchWords.text("Share")).frame(maxWidth: .infinity)
                    }
                    .accessibilityIdentifier("research.share")
                    Button { Task { await research.answer(false) } } label: {
                        Text(ResearchWords.text("Not now")).frame(maxWidth: .infinity)
                    }
                    .accessibilityIdentifier("research.notNow")
                }
                .buttonStyle(.bordered)
                .controlSize(.large)
                .disabled(research.saving)
                .padding(.top, 4)
                Link(destination: Origin.researchURL()) {
                    Label(ResearchWords.text("What goes"), systemImage: "arrow.up.right.square")
                }
                .font(.subheadline)
                .foregroundStyle(Theme.ink2)
                .padding(.top, 4)
                if let problem = research.problem {
                    Text(problem)
                        .font(.footnote)
                        .foregroundStyle(Theme.alarm)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 28)
            .padding(.bottom, 20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollBounceBehavior(.basedOnSize)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(Theme.raised)
    }
}

/// Settings' switch for research sharing, with one fact under it and, while
/// sharing, the research id to copy. Off asks first: it says whether the
/// box deletes what it sent or keeps it, and how to have it deleted.
struct ResearchRow: View {
    let research: ResearchShare
    @State private var stopping = false

    var body: some View {
        let stop = ResearchShare.stop(research.status)
        Section {
            Toggle(isOn: Binding(get: { research.on }, set: { want in
                if want { Task { await research.set(true) } } else { stopping = true }
            })) {
                Label(ResearchWords.text("Share with research"), systemImage: "flask")
                    .foregroundStyle(Theme.ink)
            }
            .disabled(!research.canToggle)
            .accessibilityIdentifier("research.toggle")
        } footer: {
            VStack(alignment: .leading, spacing: 4) {
                if let status = research.status {
                    Text(ResearchShare.fact(status))
                        .monospacedDigit()
                        .contentTransition(.numericText())
                    if let id = ResearchShare.idLine(status) {
                        Text(id)
                            .monospacedDigit()
                            .textSelection(.enabled)
                            .accessibilityIdentifier("research.id")
                    }
                }
                Link(ResearchWords.text("What goes"), destination: Origin.researchURL())
                // The ask on Now says the same failure there.
                if let problem = research.problem {
                    Text(problem).foregroundStyle(Theme.alarm)
                }
            }
            .animation(Theme.spring, value: research.status)
        }
        .confirmationDialog(stop.title, isPresented: $stopping, titleVisibility: .visible) {
            Button(stop.button, role: .destructive) { Task { await research.set(false) } }
            Button(ResearchWords.text("Cancel"), role: .cancel) {}
        } message: {
            if let message = stop.message { Text(message) }
        }
    }
}
