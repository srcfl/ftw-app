import FTWKit
import SwiftUI

/// The one-time ask over Now: share the home's energy days with FTW
/// research (Fredrik, 1 Dec 2026: say clearly that we appreciate it, keep
/// it a free choice, and put it where it is seen). Two answers of equal
/// weight and nothing picked before the owner picks. Either answer is the
/// box's to keep, and the card goes for good; the switch stays in
/// Settings. "What goes" sits inside the card, at its foot, so nothing
/// under the card crowds it.
struct ResearchCard: View {
    let research: ResearchShare

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(ResearchWords.text("Help FTW plan better"))
                .font(.headline)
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
        .padding(PlanCard.inset)
        .frame(maxWidth: .infinity, alignment: .leading)
        .modifier(PlanCard())
    }
}

/// Settings' switch for research sharing, with one fact under it. Off asks
/// first, since the box then deletes every day it sent.
struct ResearchRow: View {
    let research: ResearchShare
    @State private var stopping = false

    var body: some View {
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
                }
                Link(ResearchWords.text("What goes"), destination: Origin.researchURL())
                // The card on Now says the same failure there.
                if let problem = research.problem {
                    Text(problem).foregroundStyle(Theme.alarm)
                }
            }
            .animation(Theme.spring, value: research.status)
        }
        .confirmationDialog(ResearchWords.text("Stop sharing and delete everything this box has sent?"), isPresented: $stopping, titleVisibility: .visible) {
            Button(ResearchWords.text("Stop and delete"), role: .destructive) { Task { await research.set(false) } }
            Button(ResearchWords.text("Cancel"), role: .cancel) {}
        }
    }
}
