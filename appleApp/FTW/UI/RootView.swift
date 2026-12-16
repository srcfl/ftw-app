import FTWKit
import os
import SwiftUI

/// The shell: pairing when there is nothing to show, else one home. Paints
/// from what is on the phone and never waits on the network.
struct RootView: View {
    let app: AppModel
    #if DEBUG
    /// `-FTWDeviceSetup pretend`: the device setup alone, on a pretend box.
    @State private var pretendSetup = PretendSetupBox.fromLaunch()
    #endif

    var body: some View {
        Group {
            #if DEBUG
            if let pretendSetup {
                DeviceSetupView(model: DeviceSetupModel(box: pretendSetup)) { self.pretendSetup = nil }
            } else {
                shell
            }
            #else
            shell
            #endif
        }
        .background(Theme.surface.ignoresSafeArea())
        .tint(Theme.accent)
        .toggleStyle(OnSwitch())
        .onAppear { LaunchClock.mark("first frame") }
        .cloudConsent(app)
        #if DEBUG
        .overlay(alignment: .topLeading) { if FrameGapProbe.enabled { FrameGapProbe() } }
        #endif
    }

    /// Pairing, a new box's devices, or the home.
    @ViewBuilder private var shell: some View {
        Group {
            if app.needsPairing {
                // A new link is a new offer, and gets a fresh screen.
                PairView(app: app)
                    .id(app.offeredLink ?? "")
            } else if let home = app.home {
                if app.settingUpDevices {
                    // A new box's first minute ends with its devices.
                    DeviceSetupView(model: DeviceSetupModel(box: home.site)) {
                        app.doneSettingUpDevices()
                    }
                        .id(ObjectIdentifier(home))
                        .transition(.opacity)
                } else {
                    // A new home is a new set of tabs: no route, tab or
                    // model count carries over from the last one.
                    HomeView(app: app, home: home)
                        .id(ObjectIdentifier(home))
                }
            }
        }
        .animation(Theme.spring, value: app.settingUpDevices)
        // A new home is looked at first: the question about notifications
        // comes with its charger, or some hours on.
        .onChange(of: app.notificationsCanWait) { _, waits in
            if !waits { Notifications.waitIsOver() }
        }
    }
}

/// Where a home can go inside a tab: each node's own view, its day, the
/// car, the plan and its price, the savings, and an assistant's offer.
enum HomeRoute: Hashable {
    /// One charger's car; nil is the first.
    case car(String?)
    /// Live, history, plan and mode for one node of the flow.
    case node(EnergyNode)
    /// One node's view, from History's row for today.
    case day(EnergyNode)
    /// One node over a day before today, a week, a month or a year, from
    /// History's row or a bar of its own (Fredrik, 30 Nov 2026).
    case history(EnergyNode, HistoryFocus)
    /// The peak hours over a week, a month or a year, from History's peak
    /// row or a month's bar (Fredrik, 30 Nov 2026).
    case peaks(HistoryFocus)
    /// The plan ahead, from Now's plan card.
    case plan
    /// The price, from the plan ahead or from History's row. The day it
    /// opens on, midnight to midnight, or nil to open where now is.
    case price(Double?)
    /// What the home saved, from History and the home's node.
    case savings
    /// An assistant's consent link: its offer, to Face ID.
    case offer(OfferLink)
    /// The box's version, from "A newer FTW is ready". Settings' own row
    /// opens the same page.
    case version

    /// The name in the bar, the same as the screen's own title.
    var title: String {
        switch self {
        case .car: return L("Car")
        case .node(let node), .day(let node), .history(let node, _): return node.title
        case .peaks: return L("Peak hour")
        case .plan: return HomeTab.plan.title
        case .price: return L("Electricity price")
        case .savings: return L("Savings")
        case .offer: return AccessWords.text("Add an assistant")
        case .version: return UpdateWords.text("Version")
        }
    }

    /// Where a home opens: Now, at its root. Debug builds take `-FTWTab
    /// car`, `-FTWNode battery`, `-FTWTab history` and the like, so every
    /// screen of the demo can be photographed. `-FTWNode car` is the car's
    /// day, as History opens it; `-FTWTab car` the Charging tab.
    static var initial: (tab: HomeTab, path: [HomeRoute]) {
        #if DEBUG
        let defaults = UserDefaults.standard
        if let node = defaults.string(forKey: "FTWNode").flatMap(EnergyNode.init(rawValue:)) { return (.now, [node == .car ? .day(.car) : .node(node)]) }
        // `-FTWNodeHistory battery:2026` (a year), `battery:2026-03` (a
        // month) or `battery:2026-03-14` (a day): a node's own History.
        if let asked = defaults.string(forKey: "FTWNodeHistory"), let route = Self.history(asked) { return (.history, [route]) }
        // `-FTWPeaks 2026-11` (a month) or `2026` (a year): the peak hours.
        if let asked = defaults.string(forKey: "FTWPeaks"), case .history(_, let f)? = Self.history("grid:" + asked) { return (.history, [.peaks(f)]) }
        switch defaults.string(forKey: "FTWTab") {
        case "car": return (.car, [])
        case "plan": return (.plan, [])
        case "price": return (.plan, [.price(nil)])
        case "history": return (.history, [])
        case "savings": return (.history, [.savings])
        case "home": return (.home, [])
        case "version": return (.home, [.version])
        default: break
        }
        // The settings live on Home now; the old knob opens it.
        if defaults.string(forKey: "FTWSheet") == "settings" { return (.home, []) }
        #endif
        return (.now, [])
    }
}

extension HomeRoute {
    /// A route to the car. A home with a charger opens it on Charging
    /// (`HomeView.setPath`), not on the tab it was asked from.
    var opensCar: Bool {
        switch self {
        case .car, .node(.car): return true
        default: return false
        }
    }

    #if DEBUG
    static func history(_ asked: String) -> HomeRoute? {
        let p = asked.split(separator: ":").map(String.init)
        guard p.count == 2, let node = EnergyNode(rawValue: p[0]) else { return nil }
        if let m = MonthKey(p[1]) { return .history(node, .month(m)) }
        if let y = Int(p[1]) { return .history(node, .year(y)) }
        if p[1].hasPrefix("week") { return .history(node, .week(String(p[1].dropFirst(5)))) }
        return .history(node, .day(p[1]))
    }
    #endif
}

extension EnvironmentValues {
    /// Opens a route on the tab's own stack, for a view that opens one
    /// from a gesture rather than a link: a bar in a node's History.
    @Entry var openRoute = OpenRoute()
    /// A pull on any screen of a home: a fresh stream and everything on
    /// screen asked for again (`AppModel.pulled`).
    @Entry var pull = Pull()
}

/// Opens a route on a tab's own stack. Equal while it names the same tab,
/// so a page that reads it is not drawn again each time its stack opens or
/// closes a page: as a closure it was new each time, and Now's whole page
/// drew again as a page opened.
struct OpenRoute {
    fileprivate var tab: HomeTab?
    fileprivate var routes: TabRoutes?
    fileprivate var door: StackDoor?

    @MainActor func callAsFunction(_ route: HomeRoute) {
        guard let tab, let routes, let door else { return }
        door.set(tab, routes[tab] + [route])
    }
}

/// A tab stack's way to set its pages, one object for the stack's life,
/// so `OpenRoute` holds no closure of its own: SwiftUI compares a value's
/// parts, and a closure made again never compares equal.
@MainActor
final class StackDoor {
    var set: (HomeTab, [HomeRoute]) -> Void = { _, _ in }
}

/// A pull on a home's screens, equal while it names the same app, for the
/// same reason as `OpenRoute`.
struct Pull {
    fileprivate var app: AppModel?

    @MainActor func callAsFunction() async {
        await app?.pulled()
    }
}

/// One home in its tabs: Now, Charging in a home with a charger, the
/// plan, History and Settings. Each keeps its own stack, so a node opened
/// on Now is still open after a look at the plan, and a second tap on a
/// tab takes it back to its top. Every model is the home's, built once, so
/// a tab paints at once. The car on Now's ring, Now's car row and the
/// plan's car card switch to Charging, on that car (HannesB's design,
/// Fredrik, 5 Dec 2026).
struct HomeView: View {
    let app: AppModel
    let home: HomeModels
    @State private var tab: HomeTab
    @State private var routes: TabRoutes
    @State private var sheet: HomeSheet?
    /// The car or the charger Charging shows; nil for the first.
    @State private var carPick: String?
    /// How often each tab was chosen from another. A tab opens at its top
    /// with its own choices as new, as in HannesB's drawing (docs/01: "byte
    /// av flik nollställer vyns lokala val och scrollar till toppen"): its
    /// pages read the count as `tabEntry` and reset what they hold. Its
    /// root is not made again; that froze each switch for a tenth of a
    /// second or more.
    @State private var entries: [HomeTab: Int] = [:]

    init(app: AppModel, home: HomeModels) {
        self.app = app
        self.home = home
        let start = HomeRoute.initial
        _tab = State(initialValue: start.tab)
        _routes = State(initialValue: TabRoutes(start.tab, start.path))
    }

    var body: some View {
        TabView(selection: selection) {
            Tab(HomeTab.now.title, systemImage: HomeTab.now.symbol, value: HomeTab.now) {
                TabStack(app: app, home: home, tab: .now, routes: routes, entry: entries[.now, default: 0], shown: tab == .now, set: setPath) {
                    NowView(app: app, home: home)
                        .homeBar(app: app, home: home, title: app.homeName, id: "now.title")
                }
                .equatable()
                .toolbarVisibility(.hidden, for: .tabBar)
            }
            if showsCar {
                Tab(HomeTab.car.title, systemImage: HomeTab.car.symbol, value: HomeTab.car) {
                    TabStack(app: app, home: home, tab: .car, routes: routes, entry: entries[.car, default: 0], shown: tab == .car, set: setPath) {
                        CarView(app: app, home: home, pick: $carPick)
                            .homeBar(app: app, home: home, title: HomeTab.car.title)
                    }
                    .equatable()
                    .toolbarVisibility(.hidden, for: .tabBar)
                }
            }
            Tab(HomeTab.plan.title, systemImage: HomeTab.plan.symbol, value: HomeTab.plan) {
                TabStack(app: app, home: home, tab: .plan, routes: routes, entry: entries[.plan, default: 0], shown: tab == .plan, set: setPath) {
                    PlanView(app: app, home: home)
                        .homeBar(app: app, home: home, title: HomeTab.plan.title)
                }
                .equatable()
                .toolbarVisibility(.hidden, for: .tabBar)
            }
            Tab(HomeTab.history.title, systemImage: HomeTab.history.symbol, value: HomeTab.history) {
                TabStack(app: app, home: home, tab: .history, routes: routes, entry: entries[.history, default: 0], shown: tab == .history, set: setPath) {
                    HistoryTabView(home: home)
                        .homeBar(app: app, home: home, title: HomeTab.history.title)
                }
                .equatable()
                .toolbarVisibility(.hidden, for: .tabBar)
            }
            Tab(HomeTab.home.title, systemImage: HomeTab.home.symbol, value: HomeTab.home) {
                TabStack(app: app, home: home, tab: .home, routes: routes, entry: entries[.home, default: 0], shown: tab == .home, set: setPath) {
                    HomeTabView(app: app, home: home, sheet: $sheet) { routes[.home] = [] }
                        .homeBar(app: app, home: home, title: HomeTab.home.title)
                }
                .equatable()
                .toolbarVisibility(.hidden, for: .tabBar)
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { tabBar }
        .sheet(item: $sheet) { which in
            switch which {
            case .about(let start): AboutView(app: app, start: start)
            case .devices: DeviceSetupView(model: DeviceSetupModel(box: home.site)) { sheet = nil }
            }
        }
        // A consent page's link opens its offer on Home, over anything
        // open, once this phone can grant from here. The newest link wins:
        // an offer page already open goes.
        .onChange(of: app.accessLink, initial: true) { _, link in
            guard let link, home.access != nil else { return }
            app.accessLink = nil
            sheet = nil
            var stack = routes[.home]
            stack.removeAll { if case .offer = $0 { return true } else { return false } }
            stack.append(.offer(link))
            routes[.home] = stack
            tab = .home
        }
        // A tap on "A newer FTW is ready" opens the box's version under
        // Settings, over anything open there.
        .onChange(of: app.versionAsked, initial: true) { _, asked in
            guard asked else { return }
            app.versionAsked = false
            sheet = nil
            routes[.home] = [.version]
            tab = .home
        }
        // A tap on "Which car is plugged in?" opens that charger on
        // Charging, where the question waits, and reads the chargers again:
        // the box asks a minute after the cable went in, and only a read of
        // the chargers says that it asks.
        .onChange(of: app.carAsked, initial: true) { _, asked in
            guard let asked else { return }
            app.carAsked = nil
            sheet = nil
            carPick = asked.isEmpty ? nil : asked
            routes[.car] = []
            tab = .car
            home.loadpoints.reread()
        }
        // Now and the car read the chargers from one model, so a screen
        // appearing asks the box once; the cars after each hello.
        .onAppear {
            home.loadpoints.activate()
            home.cars.activate()
        }
        .onDisappear {
            home.loadpoints.deactivate()
            home.cars.deactivate()
        }
        #if DEBUG
        // For screenshots: `-FTWAbout about`, `remove` or a file name such
        // as `LICENSE` opens Source & licenses.
        .task {
            if let start = UserDefaults.standard.string(forKey: "FTWAbout").flatMap(AboutView.Start.init) { sheet = .about(start) }
            // `-FTWOpenVersion YES` does what a tap on "A newer FTW is ready"
            // does, once the home is up.
            if UserDefaults.standard.bool(forKey: "FTWOpenVersion") {
                try? await Task.sleep(for: .seconds(1))
                app.versionAsked = true
            }
            // `-FTWOpenCar garage` does what a tap on "Which car is plugged
            // in?" does for that charger, once the home is up.
            if let lp = UserDefaults.standard.string(forKey: "FTWOpenCar") {
                try? await Task.sleep(for: .seconds(1))
                app.carAsked = lp
            }
            // `-FTWTabTour YES` goes round the menu three times by itself,
            // as a tap on each tab does, for the frame log: no test runner
            // asks the app for its elements meanwhile.
            if UserDefaults.standard.bool(forKey: "FTWTabTour") {
                let log = Logger(subsystem: "energy.ftw.app", category: "frames")
                try? await Task.sleep(for: .seconds(4))
                for _ in 0..<3 {
                    for t in Array(HomeTab.shown(charger: showsCar).dropFirst()) + [.now] {
                        log.info("tab \(t.rawValue, privacy: .public)")
                        selection.wrappedValue = t
                        try? await Task.sleep(for: .seconds(1.5))
                    }
                }
                log.info("tab tour done")
            }
            // `-FTWNodeTour battery` opens that node from Home and goes back,
            // five times, as a tap on it and the back button do, for the
            // frame log: no test runner asks the app for its elements.
            if let name = UserDefaults.standard.string(forKey: "FTWNodeTour"), let node = EnergyNode(rawValue: name) {
                let log = Logger(subsystem: "energy.ftw.app", category: "frames")
                try? await Task.sleep(for: .seconds(5))
                for _ in 0..<5 {
                    log.info("node push")
                    routes[.now] = [.node(node)]
                    try? await Task.sleep(for: .seconds(2.5))
                    log.info("node pop")
                    routes[.now] = []
                    try? await Task.sleep(for: .seconds(2.5))
                }
                log.info("node tour done")
            }
        }
        #endif
    }

    /// Floating capsule tab bar (matching the system floating layout) without
    /// the iOS 26 Liquid Glass soap-bubble morph.
    private var tabBar: some View {
        HStack(spacing: 0) {
            ForEach(HomeTab.shown(charger: showsCar), id: \.self) { t in
                let active = tab == t
                Button {
                    selection.wrappedValue = t
                } label: {
                    VStack(spacing: 2) {
                        Image(systemName: t.symbol)
                            .font(.system(size: 17, weight: active ? .semibold : .regular))
                            .frame(height: 20)
                        Text(t.title)
                            .font(.system(size: 10, weight: active ? .semibold : .medium))
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    }
                    .foregroundStyle(active ? Theme.accent : Theme.ink2)
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .background {
                        if active {
                            Capsule()
                                .fill(Theme.ink.opacity(0.08))
                                .padding(.horizontal, 4)
                        }
                    }
                    .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(active ? .isSelected : [])
                .accessibilityIdentifier("tab.\(t.rawValue)")
            }
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 4)
        .background(.bar, in: Capsule())
        .overlay(Capsule().strokeBorder(Theme.hairline, lineWidth: 1))
        .shadow(color: .black.opacity(0.18), radius: 12, y: 4)
        .padding(.horizontal, 14)
        .padding(.bottom, 4)
    }

    /// A second tap on the open tab takes it back to its top.
    private var selection: Binding<HomeTab> {
        Binding(get: { tab }, set: { chosen in
            // Whichever way, the tab opens on its main page: a subpage left open in
            // it is closed (docs/01: the tab menu goes to the view, never to a subpage).
            routes[chosen] = []
            if chosen != tab { entries[chosen, default: 0] += 1 }
            tab = chosen
        })
    }

    /// Charging is always in the menu: HannesB's drawing (`docs/01`, the
    /// tab menu) hides only Värme, never Laddning, and Laddning has a state
    /// for a car that is not plugged in. A box with no charger says so there.
    private var showsCar: Bool { true }

    /// A tab's pages, as its stack sets them. A route to the car from
    /// another tab switches to Charging on that car instead of opening it
    /// there.
    private func setPath(_ t: HomeTab, _ new: [HomeRoute]) {
        if t != .car, !home.loadpoints.points.isEmpty, new.count > routes[t].count, let last = new.last, let pick = carTarget(last) {
            carPick = pick
            routes[.car] = []
            tab = .car
            return
        }
        routes[t] = new
    }

    /// The car a route opens: a car's or a charger's id, or nil for the
    /// first; none for a route that is not the car's.
    private func carTarget(_ route: HomeRoute) -> String?? {
        switch route {
        case .car(let id): return .some(id)
        case .node(.car): return .some(home.loadpoints.points.first(where: \.pluggedIn)?.id)
        default: return .none
        }
    }
}

/// The floating tab menu's room at the foot of every tab: its 58 pt and a
/// little air. A page scrolls under it; a page that fits one screen, a
/// list's last row and a button held at a page's foot end over it.
enum TabBar {
    static let room: CGFloat = 64
}

extension EnvironmentValues {
    /// The tab menu's room under a page in a tab; none in a sheet.
    @Entry var tabRoom: CGFloat = 0
    /// How often this page's tab was chosen from another. On a new count a
    /// page resets what it holds and goes to its top (HannesB, docs/01).
    @Entry var tabEntry = 0
    /// The page's tab is in front. TabView keeps a tab behind alive, so a
    /// view there that reads each reading draws again on each one, seen or
    /// not; behind, it keeps what it last read (`Kept`). True outside tabs.
    @Entry var tabShown = true
}

/// A tab's scroll view goes back to its top when the tab is chosen from
/// another (`tabEntry`). The tabs are kept, not made again, so a page
/// scrolled down stayed there; at the largest text sizes Now, Plan and
/// Charging scroll.
private struct TopOnEntry: ViewModifier {
    @Environment(\.tabEntry) private var entry
    @State private var top = ScrollPosition(edge: .top)

    func body(content: Content) -> some View {
        content
            .scrollPosition($top)
            .onChange(of: entry) { top.scrollTo(edge: .top) }
    }
}

extension View {
    func topOnEntry() -> some View { modifier(TopOnEntry()) }
}

/// What a view last read from the site, for while its tab is behind
/// another (`tabShown`). Behind, the view shows that and reads nothing,
/// so it stops drawing again on each reading until its tab comes back to
/// the front. A plain object, not observed: keeping a value draws nothing.
@MainActor
final class Kept<Value> {
    private var value: Value?

    /// `read()` while `shown`, and the first time; behind, what it last
    /// gave, without reading.
    func callAsFunction(_ shown: Bool, _ read: () -> Value) -> Value {
        if !shown, let value { return value }
        let fresh = read()
        value = fresh
        return fresh
    }
}

/// Each tab's open pages. A tab's list is an object of its own, so a page
/// opened in one tab draws that tab's stack again and no other.
@MainActor
final class TabRoutes {
    @Observable @MainActor
    final class Stack {
        var list: [HomeRoute] = []
    }

    private var stacks: [HomeTab: Stack] = [:]

    init(_ tab: HomeTab, _ list: [HomeRoute]) {
        self[tab] = list
    }

    func stack(_ tab: HomeTab) -> Stack {
        if let s = stacks[tab] { return s }
        let s = Stack()
        stacks[tab] = s
        return s
    }

    /// A tab's pages. Setting the same list again tells no one.
    subscript(tab: HomeTab) -> [HomeRoute] {
        get { stack(tab).list }
        set { if stack(tab).list != newValue { stack(tab).list = newValue } }
    }
}

/// Keeps a page's foot over the tab menu. Every page in a tab's stack
/// takes it: the root and each route here, and each page a `PageLink`
/// opens.
private struct TabRoom: ViewModifier {
    @Environment(\.tabRoom) private var room
    func body(content: Content) -> some View {
        content.safeAreaPadding(.bottom, room)
    }
}

extension View {
    func tabRoom() -> some View { modifier(TabRoom()) }
}

/// A door to a route on the tab's own stack. A route to the car is a plain
/// button that asks the tab's rule (`HomeView.setPath`), which switches to
/// Charging: as a `NavigationLink` the stack pushed the page before the
/// rule turned it away, and that empty page stayed on the tab, behind a
/// back button, until the menu was used (xorath, 14 Dec 2026).
struct RouteLink<Label: View>: View {
    let route: HomeRoute
    @ViewBuilder let label: () -> Label
    @Environment(\.openRoute) private var openRoute

    var body: some View {
        if route.opensCar {
            Button { openRoute(route) } label: { label() }
        } else {
            NavigationLink(value: route) { label() }
        }
    }
}

/// A `NavigationLink` whose page keeps its foot over the tab menu. Use it
/// for every page pushed in a tab that is not a `HomeRoute`.
struct PageLink<Label: View, Destination: View>: View {
    @ViewBuilder let destination: () -> Destination
    @ViewBuilder let label: () -> Label

    var body: some View {
        NavigationLink { destination().tabRoom() } label: { label() }
    }
}

/// One tab's stack: its root, and every route a home's screens open. A
/// page slides in, the system's plain push (Fredrik, 9 Dec 2026). The zoom
/// out of its source cost 60 % more lost frame time on each push and pop,
/// most of it the system's own work as the zoom starts.
private struct TabStack<Root: View>: View, Equatable {
    let app: AppModel
    let home: HomeModels
    let tab: HomeTab
    let routes: TabRoutes
    /// How often the tab was chosen from another (`tabEntry`).
    var entry = 0
    /// The tab is in front (`tabShown`).
    var shown = true
    /// Sets the tab's pages: HomeView's own rule for a route to the car.
    let set: (HomeTab, [HomeRoute]) -> Void
    @ViewBuilder let root: () -> Root
    @State private var door = StackDoor()

    /// HomeView's body runs on every switch and hands each stack new
    /// closures. Taken as changes, they drew all five tabs again on each
    /// switch; the stack draws again for its own count and its own pages.
    /// A new home is a new HomeView, so the models never differ here.
    nonisolated static func == (a: Self, b: Self) -> Bool {
        a.tab == b.tab && a.entry == b.entry && a.shown == b.shown
    }

    var body: some View {
        // Read here, so this stack, and only this one, draws again when
        // its pages change.
        let _ = routes[tab]
        // The menu's room goes on each page, not on the stack: from the
        // stack it reached no page, so a list's last row and a button held
        // at a page's foot ended under the menu.
        NavigationStack(path: Binding(get: { routes[tab] }, set: { set(tab, $0) })) {
            root()
                .tabRoom()
                .background(Theme.surface)
                .navigationBarTitleDisplayMode(.inline)
                .navigationDestination(for: HomeRoute.self) { route in
                    destination(route)
                        .tabRoom()
                        .homeBar(app: app, home: home, title: route.title)
                }
        }
        .environment(\.tabRoom, TabBar.room)
        .environment(\.tabEntry, entry)
        .environment(\.tabShown, shown)
        .environment(\.openRoute, opener())
        // Each screen's list or scroll view takes the pull with
        // `.refreshable { await pull() }`, as in every other app (Fredrik,
        // 30 Nov 2026).
        .environment(\.pull, Pull(app: app))
    }

    /// The pages' way to open a route: the same value each time this stack
    /// draws, with HomeView's rule for a route to the car behind it.
    private func opener() -> OpenRoute {
        door.set = set
        return OpenRoute(tab: tab, routes: routes, door: door)
    }

    @ViewBuilder private func destination(_ route: HomeRoute) -> some View {
        switch route {
        case .car(let id):
            // In a home with a charger the car's routes switch to Charging;
            // this stands for one still on its way from the cache.
            CarPage(app: app, home: home, pick: id)
        case .node(.car):
            // The car on the ring opens the car itself, on the charger with
            // a car on it, so Charge now is one tap from Now (xorath, 6 Nov
            // 2026). History's row still opens the car's day.
            CarPage(app: app, home: home, pick: home.loadpoints.points.first(where: \.pluggedIn)?.id)
        case .node(let node):
            NodeDetailView(app: app, home: home, node: node)
        case .day(let node):
            // Every node opens on today; from History's today the same.
            NodeDetailView(app: app, home: home, node: node)
        case .history(let node, let focus):
            // Any other row of History opens the node's History on its days.
            NodeDetailView(app: app, home: home, node: node, focus: focus)
        case .peaks(let focus):
            PeakHistoryView(home: home, focus: focus)
        case .plan:
            PlanView(app: app, home: home)
        case .price(let dayMs):
            PriceView(home: home, dayMs: dayMs)
        case .savings:
            SavingsView(home: home)
        case .offer(let link):
            // Its own identity, so a newer link in the same place gets a
            // new flow, not the old one's state.
            OfferFlowView(app: app, flow: OfferFlow(link: link, lookup: app.offerLookup, keys: app.offerKeys))
                .id(link)
        case .version:
            BoxVersionView(version: home.version)
        }
    }
}

/// The car opened as a page on a tab's stack, with its own choice of car.
private struct CarPage: View {
    let app: AppModel
    let home: HomeModels
    @State var pick: String?

    var body: some View {
        CarView(app: app, home: home, pick: $pick)
    }
}

/// What opens over a home: Source & licenses. The mode and the planning
/// style are changed in one place, Plan (Fredrik, 25 October 2026).
enum HomeSheet: Hashable, Identifiable {
    case about(AboutView.Start)
    /// The devices on the home's network, as after pairing.
    case devices
    var id: Self { self }
}

/// One page that fits the screen it is on. While everything fits, nothing
/// scrolls and the parts that can grow (`fill` is true) take the room
/// there is. Only when it cannot fit, at the largest text sizes, does the
/// same page scroll, with each part at its own natural height.
struct FitScreen<Content: View>: View {
    var spacing: CGFloat = 12
    @ViewBuilder var content: (_ fill: Bool) -> Content

    var body: some View {
        ViewThatFits(in: .vertical) {
            page(fill: true)
            ScrollView {
                page(fill: false)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .background(Theme.surface)
    }

    private func page(fill: Bool) -> some View {
        VStack(alignment: .leading, spacing: spacing) { content(fill) }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .frame(maxWidth: 640, alignment: .topLeading)
            .frame(maxWidth: .infinity, maxHeight: fill ? .infinity : nil, alignment: .top)
    }
}

/// Holds a part of a fixed page at `cap` while the page has to fit the
/// screen, and lets it grow freely at the accessibility sizes, where the
/// page scrolls instead.
struct FitCap: ViewModifier {
    let cap: DynamicTypeSize
    @Environment(\.dynamicTypeSize) private var size

    func body(content: Content) -> some View {
        if size.isAccessibilitySize {
            content
        } else {
            content.dynamicTypeSize(...cap)
        }
    }
}

extension View {
    func fitCap(_ cap: DynamicTypeSize) -> some View { modifier(FitCap(cap: cap)) }
}

/// A switch whose "on" can be seen. The app's tint is ink, and an ink
/// track under the white knob left a switch on in the dark looking the
/// same as off (xorath, 11 Nov 2026). On takes the live green, as iOS's
/// own switches do.
struct OnSwitch: ToggleStyle {
    func makeBody(configuration: Configuration) -> some View {
        Toggle(configuration)
            .toggleStyle(.switch)
            .tint(Theme.live)
    }
}
