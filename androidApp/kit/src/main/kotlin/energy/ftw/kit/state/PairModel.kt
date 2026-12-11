package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.HttpSend
import energy.ftw.kit.access.OfferLink
import energy.ftw.kit.identity.CloudConsent
import energy.ftw.kit.identity.Enrollment
import energy.ftw.kit.identity.EnrollmentError
import energy.ftw.kit.identity.HelpfulError
import energy.ftw.kit.identity.LocalPairing
import energy.ftw.kit.identity.LocalPairingError
import energy.ftw.kit.identity.LocalPairingException
import energy.ftw.kit.identity.PasskeyCancelled
import energy.ftw.kit.store.Defaults
import energy.ftw.kit.store.SiteList
import energy.ftw.kit.store.StoredSite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Pairing, the first thing anyone sees. Two taps: scan, the fingerprint
 * or face. Everything that can fail does so before the passkey prompt.
 *
 * Confined to the models' thread, as [AppModel] is. Swift holds the app
 * model `unowned`; here the screen that holds this holds the app model
 * longer anyway. [defaults] is where pairing records the FTW Cloud terms
 * as accepted, Swift's `UserDefaults.standard`.
 */
public class PairModel(private val app: AppModel, private val defaults: Defaults) {
    public enum class Stage { INTRO, SCANNING, ENTERING_CODE, PAIRING, DEMOING }

    public var stage: Stage by mutableStateOf(Stage.INTRO)

    /** A sentence, when something did not work. */
    public var message: String? by mutableStateOf(null)
        private set

    /**
     * The box is newer than this app: the screen offers Google Play beside
     * [message]. Set only with it, through [say].
     */
    public var appBehind: Boolean by mutableStateOf(false)
        private set

    /**
     * The box a link points at, by the same six characters the Box screen
     * names a paired box by.
     */
    public var offeredFingerprint: String? by mutableStateOf(null)
        private set

    /**
     * This phone already holds a key and a home: something local went
     * missing, not a stranger arriving.
     */
    public var known: StoredSite? by mutableStateOf(null)
        private set
    public var boxAddress: String by mutableStateOf("ftw.local:8080")
    public var code: String by mutableStateOf("")
    public var password: String by mutableStateOf("")
    public var needsPassword: Boolean by mutableStateOf(false)
        private set
    public var codeBusy: Boolean by mutableStateOf(false)
        private set

    private var codeAttempt = 0L

    /** The one pairing, code or offer at work, which [cancel] stops. */
    private var work: Job? = null

    init {
        // A store that cannot answer, or a record that does not decode,
        // throws; as Swift's `try?`, nothing here is then known to open.
        known = try {
            if (app.vault.isEnrolled) app.sites.all().firstOrNull() else null
        } catch (_: Exception) {
            null
        }
        app.offeredLink?.let { link ->
            try {
                offeredFingerprint = SiteList.fingerprint(Enrollment.parseScanned(link).boxStaticPublic)
            } catch (_: Exception) {
                say(NodeWords.text("That link is not an FTW pairing code."))
            }
        }
    }

    /**
     * Opening the saved home needs a key and a row, and no problem that
     * says one of them is broken.
     */
    public val canOpen: Boolean get() = known != null && app.connectHelp == null

    /**
     * No box on this phone yet, and none being recovered: the screen says
     * what FTW runs on and where to start.
     */
    public val noBoxYet: Boolean get() = known == null && !app.recovering

    /**
     * Scanned with the camera or pasted: a deliberate act, so it pairs.
     * An assistant's consent page goes where its link goes.
     */
    public suspend fun pair(raw: String) {
        if (OfferLink.parse(raw) != null) return scannedOffer(raw)
        stage = Stage.PAIRING
        say(null)
        try {
            val site = app.pairing.pair(raw)
            // The pairing screen says pairing accepts the FTW Cloud terms.
            CloudConsent.acceptByPairing(site.siteId, defaults)
            app.paired(site.siteId)
        } catch (e: CancellationException) {
            // Swift's cancelled task lands in its last catch; a coroutine
            // that is cancelled has no screen left to tell.
            stage = Stage.INTRO
            throw e
        } catch (_: PasskeyCancelled) {
            // A dismissed sheet is not a fault and gets no error voice.
            stage = Stage.INTRO
        } catch (e: Exception) {
            stage = Stage.INTRO
            say((e as? HelpfulError)?.help ?: NodeWords.text("That didn't work. Try scanning again."), appBehind = (e as? EnrollmentError)?.updatesApp == true)
        }
    }

    /**
     * An assistant's consent QR in the pairing scanner, taken as its link:
     * the home this phone opens shows the offer, or keeps it until it can
     * open. With no home there is nothing to grant from.
     */
    private fun scannedOffer(raw: String) {
        stage = Stage.INTRO
        val enrolled = try {
            app.vault.isEnrolled
        } catch (e: Exception) {
            // A store that cannot answer is not a phone without a home.
            say((e as? HelpfulError)?.help ?: NodeWords.text("That didn't work. Try scanning again."))
            return
        }
        val home = if (enrolled) app.sites.current() else null
        if (home == null) {
            say(NodeWords.text("That is an assistant's QR code. Connect your box first, then scan it with the phone's camera."))
            return
        }
        app.offer(raw)
        if (app.connectHelp == null) {
            app.paired(home.siteId)
        } else {
            say(NodeWords.text("The assistant's request opens once your home does."))
        }
    }

    /** Pair with the link that arrived, now that someone said so. */
    public suspend fun acceptOffer() {
        val link = app.offeredLink ?: return
        pair(link)
    }

    public fun enterCode() {
        say(null)
        stage = Stage.ENTERING_CODE
    }

    /**
     * Redeem the short code with the box on the home network, then pair
     * with the link it gives. Swift's default `LocalPairing()` sends over
     * the platform's own HTTP; here that is [LocalPairing.request].
     */
    public suspend fun connectCode(local: LocalPairing = LocalPairing(HttpSend { LocalPairing.request(it) })) {
        if (codeBusy) return
        codeAttempt += 1
        val attempt = codeAttempt
        codeBusy = true
        try {
            say(null)
            try {
                val link = if (runCatching { Enrollment.parseScanned(code) }.isSuccess) code else local.redeem(boxAddress, code, password)
                if (attempt != codeAttempt || !currentCoroutineContext().isActive) return
                codeBusy = false
                password = ""
                pair(link)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt != codeAttempt || !currentCoroutineContext().isActive) return
                codeBusy = false
                password = ""
                needsPassword = (e as? LocalPairingException)?.error == LocalPairingError.PASSWORD
                say((e as? HelpfulError)?.help ?: LocalPairingError.UNREACHABLE.help)
            }
        } finally {
            if (attempt == codeAttempt) {
                codeBusy = false
                password = ""
            }
        }
    }

    public fun declineOffer() {
        app.offeredLink = null
        offeredFingerprint = null
    }

    public fun openKnown() {
        val known = known ?: return
        app.paired(known.siteId)
    }

    /** A picture was read and held no pairing code. */
    public fun noCodeFound() {
        stage = Stage.INTRO
        say(NodeWords.text("There is no FTW pairing code in that picture. Try a closer screenshot of the QR."))
    }

    /**
     * Android's own: the camera would not open, or the phone has none. The
     * picture, a pasted link and the short code need no camera.
     */
    public fun cannotScan() {
        stage = Stage.INTRO
        say(NodeWords.text("This phone cannot scan a QR code right now. Choose a picture of the QR, paste the link or enter the pairing code."))
    }

    /**
     * The camera was refused. Android asks again on the next scan unless
     * the person chose not to be asked ([forGood]); then only Settings
     * gives it, as on iPhone. Either way the other three ways are named.
     */
    public fun cameraRefused(forGood: Boolean) {
        stage = Stage.INTRO
        val others = NodeWords.text("Without the camera, choose a picture of the QR, paste the link or enter the pairing code.")
        say(if (forGood) NodeWords.text("FTW needs the camera to read the pairing code. Allow it in Settings, then try again.") + " " + others else others)
    }

    /**
     * Every sentence goes through here, so the store's offer never
     * outlives the sentence it belongs to.
     */
    private fun say(text: String?, appBehind: Boolean = false) {
        message = text
        this.appBehind = appBehind
    }

    public fun tryDemo() {
        stage = Stage.DEMOING
        app.startDemo()
    }

    /**
     * Android's own: runs [step] ([pair], [acceptOffer] or [connectCode])
     * in [scope] as the one piece of work [cancel] stops, so Cancel ends a
     * passkey sheet and the home does not open behind it. A new step ends
     * the one before, so a pairing never runs twice. The iPhone starts the
     * same calls in a `Task` its Cancel does not reach.
     */
    public fun start(scope: CoroutineScope, step: suspend PairModel.() -> Unit): Job {
        work?.cancel()
        return scope.launch { step() }.also { work = it }
    }

    /**
     * Android's own: what a rotation keeps, the step and what was typed.
     * Never the house password.
     */
    public fun saved(): List<String> = listOf(stage.name, boxAddress, code)

    /**
     * Back after a rotation. A pairing or a demo that was under way ended
     * with the screen, so the screen starts over from the intro rather than
     * wait on work that no longer runs.
     */
    public fun restore(saved: List<String>) {
        if (saved.size != 3) return
        val was = Stage.entries.firstOrNull { it.name == saved[0] } ?: return
        stage = if (was == Stage.PAIRING || was == Stage.DEMOING) Stage.INTRO else was
        boxAddress = saved[1]
        code = saved[2]
    }

    public fun cancel() {
        work?.cancel()
        work = null
        codeAttempt += 1
        codeBusy = false
        password = ""
        stage = Stage.INTRO
        say(null)
    }

    public fun dismiss() {
        app.recovering = false
    }
}
