import FTWKit
import SwiftUI

/// Home, the fourth tab: the home itself, in the system's own list. Its
/// cars, its assistants, the watch, its notifications and research sharing
/// (asked once over Now); help; then the homes on this
/// phone, this phone's own settings, and what FTW is. What the title's
/// menu and the settings sheet held before the tabs, in one place a
/// newcomer finds.
struct HomeTabView: View {
    let app: AppModel
    let home: HomeModels
    @Binding var sheet: HomeSheet?
    /// Back to the tab's root, after this phone is removed.
    let popToRoot: () -> Void
    @AppStorage(Appearance.key) private var appearance = Appearance.standard
    @AppStorage(PriceShown.feesKey, store: PriceShown.defaults) private var fees = true
    @AppStorage(PriceShown.vatKey, store: PriceShown.defaults) private var vat = true
    @Environment(\.tabEntry) private var tabEntry
    @Environment(\.openURL) private var openURL
    /// Whether the list is away from its top, and a count that makes it
    /// again. Home chosen again opens at its top (HannesB, docs/01). A
    /// list takes no `ScrollPosition`, and `scrollTo` stops short of the
    /// first header, so a list rolled away is made again; one at its top
    /// costs nothing.
    @State private var away = false
    @State private var made = 0

    var body: some View {
        List {
            thisHome
            if let access = home.access {
                AccessSettingsSection(app: app, access: access)
            }
            if app.watch.canAdd(home) {
                WatchSettingsSection(app: app, home: home)
            }
            notify
            if home.research.rowShown {
                ResearchRow(research: home.research)
            }
            HelpSection(app: app, access: home.access)
            homes
            phone
            price
            look
            about
        }
        .id(made)
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > 1 } action: { _, now in away = now }
        .onChange(of: tabEntry) { if away { made += 1 } }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
        .background(Theme.ground)
        .animation(Theme.spring, value: home.research.rowShown)
        // The research choice paints from the phone's copy; the box's
        // answer, asked at most every five minutes, corrects it.
        .task(id: home.site.standing.phase == .streaming) { await home.research.load(maxAgeMs: 300_000) }
        // Whether a plan waits to be turned on, for its row.
        .task(id: [home.site.standing.phase == .streaming, home.site.canConfigure && home.site.hasPassthrough]) { await home.start.load() }
        // A pull here also has the box ask for releases now, so a beta
        // out since its last look shows at once (Fredrik, 30 Nov 2026).
        .refreshable {
            await app.pulled()
            await home.version.load(force: true)
            await home.research.load()
        }
    }

    /// The home's name over its cars and the box's version. How it is run
    /// is changed in Plan, the one place for the mode and the planning style.
    private var thisHome: some View {
        Section {
            if home.cars.keepsCars {
                PageLink { CarsSettingsView(cars: home.cars) } label: {
                    LabeledContent {
                        Text(home.cars.cars.map(\.shownName).joined(separator: ", "))
                            .lineLimit(1)
                    } label: {
                        Label(C("Cars"), systemImage: "car.side")
                    }
                }
                .accessibilityIdentifier("settings.cars")
            }
            BoxVersionRow(version: home.version)
            // An owner's, in a real home, while a battery waits for its
            // plan: the simulated home and a phone that may only look never
            // have the row.
            if home.start.turnsOnPlan {
                Button { sheet = .plan } label: {
                    Label(L("Turn on the plan"), systemImage: "bolt.badge.clock")
                }
                .accessibilityIdentifier("settings.plan")
            }
            // Where a device is added, whenever one is new: the box's own
            // page, which the app opens and never stands in for.
            if home.start.pointsToBoxPage {
                Button {
                    if let page = app.boxDevicesPage(of: home.site) { openURL(page) }
                } label: {
                    Label(L("Open the box's page"), systemImage: "arrow.up.right.square")
                }
                .accessibilityIdentifier("settings.page")
            }
        } header: {
            Text(app.homeName)
        } footer: {
            if home.start.pointsToBoxPage {
                Text(L("New devices are added on the box's page, on your home Wi-Fi."))
            }
        }
    }

    /// Which notifications the box sends, and whether this iPhone lets FTW
    /// notify.
    private var notify: some View {
        Section {
            PageLink { NotifySettingsView(home: home) } label: {
                Label(L("Notifications"), systemImage: "bell")
            }
            .accessibilityIdentifier("settings.notify")
        }
    }

    /// The homes this phone holds, the open one ticked, and the way to
    /// pair another.
    private var homes: some View {
        Section(L("Homes")) {
            ForEach(app.homes) { h in
                Button { app.open(h.siteId) } label: {
                    HStack {
                        Text(HomeName.title(h.label)).foregroundStyle(Theme.ink)
                        Spacer(minLength: 8)
                        if !app.isDemo, app.site?.siteId == h.siteId {
                            Image(systemName: "checkmark").foregroundStyle(Theme.ink)
                        }
                    }
                }
            }
            Button { app.pairingAnother = true } label: {
                Label(L("Pair a home"), systemImage: "qrcode.viewfinder")
                    .foregroundStyle(Theme.ink)
            }
        }
    }

    /// FTW Cloud and removing this phone, for a paired home. The demo has
    /// neither.
    @ViewBuilder private var phone: some View {
        if !app.isDemo {
            Section(AboutWords.text("This phone")) {
                PageLink { CloudSettingsView(app: app) } label: {
                    Label(CloudWords.text("FTW Cloud"), systemImage: "cloud")
                }
                if AboutView.canRemove(app) {
                    PageLink { RemovePhoneView(app: app, close: popToRoot) } label: {
                        Text(AboutWords.text("Remove this phone")).foregroundStyle(Theme.alarm)
                    }
                }
            }
        }
    }

    /// Which price the app shows, on this phone: the total the household
    /// pays, or the spot price without the grid fee and tax, each with or
    /// without VAT. The footer names what is shown, so a price is never
    /// read under the wrong name.
    private var price: some View {
        // Before the box's prices are read, the label names the choice;
        // once they are, it names what they allow.
        let held = home.prices.prices
        let unsaid = held != nil && held?.vatPermille == nil
        let kind = PriceShown(fees: fees, vat: vat).kind(vatPermille: unsaid ? nil : held?.vatPermille ?? 0)
        return Section {
            Toggle(L("With grid fee and tax"), isOn: $fees)
                .accessibilityIdentifier("settings.price.fees")
            Toggle(L("With VAT"), isOn: $vat)
                .accessibilityIdentifier("settings.price.vat")
        } header: {
            Text(L("Price shown"))
        } footer: {
            VStack(alignment: .leading, spacing: 4) {
                Text(PriceShown.label(kind)).font(Theme.mono()).tracking(0.5)
                if unsaid, kind != PriceShown(fees: fees, vat: vat).kind(vatPermille: 250) {
                    Text(L("Your box does not say its VAT rate yet, so FTW shows the price it has and says which."))
                }
                Text(L("The widgets and the watch show it too."))
            }
        }
    }

    /// Dark, light or the iPhone's own setting, for this app on this phone.
    private var look: some View {
        Section {
            Picker(selection: $appearance) {
                ForEach(Appearance.allCases) { Text($0.title).tag($0) }
            } label: {
                Label(L("Appearance"), systemImage: "circle.lefthalf.filled")
                    .foregroundStyle(Theme.ink)
            }
            .accessibilityIdentifier("settings.appearance")
        } footer: {
            Text(L("Widgets and the watch follow the iPhone."))
        }
    }

    /// What FTW is and how it treats your data, the way out of the demo,
    /// and the build.
    private var about: some View {
        Section {
            Button { sheet = .about(.about) } label: {
                Label(L("About FTW"), systemImage: "info.circle").foregroundStyle(Theme.ink)
            }
            .accessibilityIdentifier("menu.about")
            Link(destination: Origin.privacyURL()) {
                Label(AboutWords.text("Privacy"), systemImage: "hand.raised").foregroundStyle(Theme.ink)
            }
            if app.isDemo {
                Link(destination: Origin.startURL) {
                    Label(L("See how to start"), systemImage: "shippingbox").foregroundStyle(Theme.ink)
                }
                .accessibilityIdentifier("demo.start")
                Button { app.exitDemo() } label: {
                    Label(L("Exit demo"), systemImage: "xmark.circle").foregroundStyle(Theme.ink)
                }
                .accessibilityIdentifier("demo.exit")
            }
        } footer: {
            Text(verbatim: "FTW \(BuildSource.bundled.versionText)")
        }
    }
}
