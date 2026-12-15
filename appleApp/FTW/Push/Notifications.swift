import FTWKit
import os
import UIKit
import UserNotifications

/// The one UIKit piece besides the camera: Apple hands the push token to an
/// app delegate and nowhere else.
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        Notifications.start()
        return true
    }

    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
        Notifications.received(token: deviceToken)
    }

    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: any Error) {
        Notifications.log.notice("push: no token: \(error.localizedDescription, privacy: .public)")
    }
}

/// FTW's notifications on the app's side: the buttons, the token, and what a
/// button does. The words are the extension's (FTWNotify).
@MainActor
enum Notifications {
    static let log = Logger(subsystem: "energy.ftw.app", category: "push")
    /// The center holds its delegate weakly.
    private static let delegate = NotificationButtons()

    /// A development build talks to Apple's sandbox.
    static var environment: PushEnvironment {
        #if DEBUG
        return .sandbox
        #else
        return .production
        #endif
    }

    /// At launch, before a button pressed on the lock screen is handed over.
    static func start() {
        let center = UNUserNotificationCenter.current()
        center.delegate = delegate
        // The categories replace the ones registered before, so the cars'
        // come from the App Group row: a launch in the background for a
        // push keeps its "Which car?" buttons.
        cars = CloudKeys.shared()?.lastCars() ?? []
        center.setNotificationCategories(categories(.preferred()))
        // "Which car?" names the owner's cars on its buttons: registered
        // again whenever the cars or their names change.
        SiteModel.carButtons = { cars in
            Self.cars = cars
            UNUserNotificationCenter.current().setNotificationCategories(categories(.preferred()))
        }
        PushTokens.setAsk { await askAndRegister() }
        #if DEBUG
        if UserDefaults.standard.bool(forKey: "FTWPushRegister") {
            Task { await askAndRegister() }
            return
        }
        #endif
        // Allowed before: a new launch can bring a new token. Nobody is
        // asked here; FTW Cloud asks when it is turned on (PushTokens).
        Task {
            let status = await center.notificationSettings().authorizationStatus
            if status == .authorized || status == .provisional || status == .ephemeral {
                UIApplication.shared.registerForRemoteNotifications()
            }
        }
    }

    /// The first setup is under way. The question about notifications
    /// waits for its end: among the devices it has nothing to do with what
    /// is on the screen, and it costs a tap there.
    @MainActor static var settingUp: () -> Bool = { false }
    @MainActor private static var owed = false

    /// The first setup ended: the question is asked now, if something
    /// wanted pushes meanwhile.
    @MainActor static func setupEnded() {
        guard owed else { return }
        owed = false
        Task { await askAndRegister() }
    }

    static func askAndRegister() async {
        let waits = await MainActor.run { () -> Bool in
            guard settingUp() else { return false }
            owed = true
            return true
        }
        if waits { return }
        do {
            let allowed = try await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
            log.info("push: notifications \(allowed ? "allowed" : "not allowed", privacy: .public)")
            if allowed { UIApplication.shared.registerForRemoteNotifications() }
        } catch {
            log.notice("push: could not ask: \(error.localizedDescription, privacy: .public)")
        }
    }

    /// Whether this iPhone lets FTW notify, for Home's notifications.
    static func allowed() async -> UNAuthorizationStatus {
        await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
    }

    /// FTW's own page in the iPhone's Settings, where a refusal is undone.
    static var settingsURL: URL? { URL(string: UIApplication.openNotificationSettingsURLString) }

    static func received(token: Data) {
        #if DEBUG
        log.notice("push token \(token.byteArray.hex, privacy: .public) (\(environment.rawValue, privacy: .public))")
        #endif
        Task { await PushTokens.received(token, environment: environment) }
    }

    /// The owner's cars, for the buttons of "Which car?".
    private static var cars: [CloudHome.Car] = []

    /// The level and Charge now run behind the lock screen once the phone is
    /// unlocked; Open brings the app up. "Which car?" gets one category for
    /// each set of the owner's cars, a button per car and None of these.
    static func categories(_ language: PushText.Language) -> Set<UNNotificationCategory> {
        let which = PushActions.carCategories(cars).map { set in
            UNNotificationCategory(
                identifier: set.id,
                actions: set.cars.map { car in
                    UNNotificationAction(identifier: PushActions.carAction(car.id), title: car.name, options: [.authenticationRequired], icon: UNNotificationActionIcon(systemImageName: "car.side"))
                } + [UNNotificationAction(identifier: PushActions.carAction(nil), title: PushActions.noneTitle(language), options: [.authenticationRequired])],
                intentIdentifiers: []
            )
        }
        return Set(which).union(PushActions.Category.allCases.map { category in
            UNNotificationCategory(
                identifier: category.rawValue,
                actions: category.actions.map { action in
                    UNNotificationAction(
                        identifier: action.rawValue,
                        title: PushActions.title(action, language),
                        options: PushActions.opensApp(action) ? [.foreground] : [.authenticationRequired],
                        icon: UNNotificationActionIcon(systemImageName: PushActions.symbol(action))
                    )
                },
                intentIdentifiers: []
            )
        })
    }

    /// A button was pressed. The payload is checked again, with the time it
    /// arrived, and the button acts only for a verified event whose kind
    /// offers it, on the charger the event named, in the home this app
    /// opens. The box's answer is logged; nothing here claims more.
    static func act(_ action: PushActions.Action, _ command: RemoteCommand, alert: PushAlert, home: CloudHome?) async {
        guard PushActions.allows(action, for: alert) else {
            log.notice("push: \(action.rawValue, privacy: .public) not sent: \(alert.verdict.rawValue, privacy: .public) \(alert.kind, privacy: .public)")
            return
        }
        guard let home, let loadpointID = home.loadpointID(opaque: alert.lp) else {
            log.notice("push: \(action.rawValue, privacy: .public) not sent: no charger for this event on this phone")
            return
        }
        guard let runner = IntentRunner.shared, runner.opens(siteId: home.siteId) else {
            log.notice("push: \(action.rawValue, privacy: .public) not sent: not the home this app opens")
            return
        }
        let out = await runner.run(command, loadpointID: loadpointID)
        log.info("push: \(action.rawValue, privacy: .public): \(String(describing: out.kind), privacy: .public): \(out.text, privacy: .public)")
    }

    /// Where a tap on the notification itself goes: only for a verified
    /// event that names a place, in the home this app opens.
    static func open(_ response: UNNotificationResponse) {
        let keys = CloudKeys.shared()
        let alert = PushAlert.read(
            userInfo: response.notification.request.content.userInfo,
            boxKey: { keys?.boxKey(home: $0) },
            offset: { keys?.offset(home: $0) },
            nowMs: Int64(response.notification.date.timeIntervalSince1970 * 1000)
        )
        guard let place = PushActions.place(for: alert) else { return }
        guard let home = keys?.read(home: alert.home), let runner = IntentRunner.shared, runner.opens(siteId: home.siteId) else {
            log.notice("push: tap not followed: not the home this app opens")
            return
        }
        switch place {
        case .version: runner.app.versionAsked = true
        case .car(let lp): runner.app.carAsked = home.loadpointID(opaque: lp) ?? ""
        }
    }

    /// A car's button on "Which car?": only for a verified event that
    /// offered that car, on the plug-in it named, in the home this app opens.
    static func choose(_ carID: String, alert: PushAlert, home: CloudHome?) async {
        guard PushActions.allowsCar(carID, for: alert, home: home) else {
            log.notice("push: car not sent: \(alert.verdict.rawValue, privacy: .public) \(alert.kind, privacy: .public)")
            return
        }
        guard let home, let loadpointID = home.loadpointID(opaque: alert.lp), let session = alert.args["session"], !session.isEmpty else {
            log.notice("push: car not sent: no charger or plug-in for this event on this phone")
            return
        }
        guard let runner = IntentRunner.shared, runner.opens(siteId: home.siteId) else {
            log.notice("push: car not sent: not the home this app opens")
            return
        }
        let out = await runner.hold { await $0.cars.perform(choice: carID.isEmpty ? nil : carID, loadpointID: loadpointID, session: session) }
        log.info("push: car: \(String(describing: out?.kind), privacy: .public): \(out?.text ?? "", privacy: .public)")
    }
}

/// Where the system hands a pressed button and a notification that arrives
/// while FTW is open. On the main actor, so the system's completion handlers
/// run on the main thread: UIKit asserts if a button that launched the app in
/// the background completes on another thread. The conformance is isolated
/// because the protocol's async requirements are nonisolated and the UN types
/// are not Sendable.
@MainActor
final class NotificationButtons: NSObject, @MainActor UNUserNotificationCenterDelegate {
    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        // A tap on the notification, Open, or a dismissal asks the box
        // nothing. A tap may open a place: "A newer FTW is ready" opens the
        // box's version, and "Which car is plugged in?" the charger's car
        // view, in the home it came from.
        if response.actionIdentifier == UNNotificationDefaultActionIdentifier {
            Notifications.open(response)
            return
        }
        let car = PushActions.carChoice(response.actionIdentifier)
        let action = PushActions.Action(rawValue: response.actionIdentifier)
        guard car != nil || action.flatMap(PushActions.command) != nil else { return }
        let keys = CloudKeys.shared()
        let alert = PushAlert.read(
            userInfo: response.notification.request.content.userInfo,
            boxKey: { keys?.boxKey(home: $0) },
            offset: { keys?.offset(home: $0) },
            nowMs: Int64(response.notification.date.timeIntervalSince1970 * 1000)
        )
        let home = keys?.read(home: alert.home)
        if let car {
            await Notifications.choose(car, alert: alert, home: home)
        } else if let action, let command = PushActions.command(action) {
            await Notifications.act(action, command, alert: alert, home: home)
        }
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .list, .sound]
    }
}
