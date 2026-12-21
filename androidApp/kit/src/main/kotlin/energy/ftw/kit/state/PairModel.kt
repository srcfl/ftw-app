package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import energy.ftw.kit.nearby.NearbyBox
import energy.ftw.kit.nearby.NearbyException
import energy.ftw.kit.nearby.NearbyFinder
import energy.ftw.kit.nearby.NearbyTrouble
import energy.ftw.kit.nearby.NetworkTrouble
import energy.ftw.kit.nearby.help
import energy.ftw.kit.nearby.isPlain
import energy.ftw.kit.nearby.otherSpelling
import energy.ftw.kit.nearby.plain
import energy.ftw.kit.nearby.sleep
import energy.ftw.kit.nearby.tidied
import energy.ftw.shared.nearby.NearbyNetwork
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
public class PairModel(
    private val app: AppModel,
    private val defaults: Defaults,
    /** Looks for a new box beside the phone, over Bluetooth. */
    public val nearby: NearbyFinder = NearbyFinder(null, app.worksIn, app.clock),
    /**
     * How long a box that says it cannot reach FTW Cloud is asked again
     * before that is said, and the pause between two asks. A box that has
     * just got its network needs a moment before FTW Cloud hears it.
     */
    private val cloudPatienceMs: Double = 75_000.0,
    cloudPause: (suspend () -> Unit)? = null,
    /**
     * How long the box may say it cannot reach FTW Cloud before the screen
     * says that is what it waits for. A box asked for its link waits some
     * seconds for FTW Cloud itself before it says it cannot reach it: one
     * such answer is enough.
     */
    private val cloudSlowMs: Double = 6_000.0,
    /**
     * How long the screen says the box was found, came online, and is
     * paired, before it goes on: a success is seen, not passed by. The
     * mark draws itself for a second before the found words come.
     */
    foundMoment: (suspend () -> Unit)? = null,
    onlineMoment: (suspend () -> Unit)? = null,
    pairedMoment: (suspend () -> Unit)? = null,
) {
    private val cloudPause: suspend () -> Unit = cloudPause ?: { app.clock.sleep(3_000.0) }
    private val foundMoment: suspend () -> Unit = foundMoment ?: { app.clock.sleep(2_600.0) }
    private val onlineMoment: suspend () -> Unit = onlineMoment ?: { app.clock.sleep(1_200.0) }
    private val pairedMoment: suspend () -> Unit = pairedMoment ?: { app.clock.sleep(1_400.0) }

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
     * The link that arrived is for the home this phone already holds: the
     * screen must not call it a different box.
     */
    public var offersKnownBox: Boolean by mutableStateOf(false)
        private set

    /**
     * This phone already holds a key and a home: something local went
     * missing, not a stranger arriving.
     */
    public var known: StoredSite? by mutableStateOf(null)
        private set
    public var boxAddress: String by mutableStateOf("ftw.local:8080")

    /** A network the owner types for a box with none. */
    public var wifiName: String by mutableStateOf("")
    public var wifiPassword: String by mutableStateOf("")

    /** The owner chose to type a network rather than share the phone's. */
    public var typingNetwork: Boolean by mutableStateOf(false)
    public var code: String by mutableStateOf("")
    public var password: String by mutableStateOf("")
    public var needsPassword: Boolean by mutableStateOf(false)
        private set
    public var codeBusy: Boolean by mutableStateOf(false)
        private set

    /** The box found beside the phone is being readied, linked or paired. */
    public var connectingNearby: Boolean by mutableStateOf(false)
        private set

    /**
     * How the box just came online. The screen says so for a moment before
     * the passkey is asked for, so the owner sees the network step end.
     */
    public enum class CameOnline { WIFI, CABLE }

    public var cameOnline: CameOnline? by mutableStateOf(null)
        private set

    /**
     * The box just came on show: the screen says it was found, for a
     * moment of its own, before it goes on.
     */
    public var showingFound: Boolean by mutableStateOf(false)
        private set

    /**
     * The box is online and its link is being fetched, the step the
     * passkey follows.
     */
    public var securing: Boolean by mutableStateOf(false)
        private set

    /** The phone is paired: the screen says so for a moment before the devices. */
    public var justPaired: Boolean by mutableStateOf(false)
        private set

    /**
     * The system was asked once, by itself, to share this phone's Wi-Fi
     * with a box that has no network; after a no it is the owner's to ask
     * again.
     */
    private var askedToShare = false

    /**
     * The box has said for a while that it cannot reach FTW Cloud yet, and
     * is still asked: the screen says what it waits for, and the owner may
     * stop waiting.
     */
    public var reachingCloud: Boolean by mutableStateOf(false)
        private set

    /**
     * The box could not reach FTW Cloud on the network it has: the screen
     * offers to give it another.
     */
    public var cloudUnreachable: Boolean by mutableStateOf(false)
        private set

    /**
     * The box could not see the network typed: it may be one that does not
     * say its name, and the screen offers to try it as one.
     */
    public var offersHidden: Boolean by mutableStateOf(false)
        private set

    /** A field of the typed network. */
    public enum class NetworkField { NAME, PASSWORD }

    /** The field the last try's fault is in, when it is in one: the cursor goes there. */
    public var faultyField: NetworkField? by mutableStateOf(null)
        private set

    /**
     * Which try at the box is the owner's: one they stopped waiting for
     * ends by itself and changes nothing.
     */
    private var attempt = 0

    /**
     * Android's own: the phone is pairing with the box over Bluetooth, and
     * Android is asking the owner whether to. The network's form waits for
     * the answer, so the question and the form do not come at once.
     */
    public var pairingLink: Boolean by mutableStateOf(false)
        private set

    /**
     * Where the first setup is, one thing at a time. Each has its own
     * headline on the screen, so no two steps read alike.
     */
    public sealed interface Chapter {
        /** Nothing looks: before Discover, or after a look with no box. */
        public data object Start : Chapter

        /** A look is under way, or a chosen box is being reached. */
        public data object Looking : Chapter

        /** The box came on show. */
        public data object Found : Chapter

        /** Android's own: the phone pairs with the box, and the system asks the owner. */
        public data object Pairing : Chapter

        /** The box has no network and the owner chooses how it gets one. */
        public data object Network : Chapter

        /** A link arrived from outside, and waits for the owner's yes. */
        public data object Offer : Chapter

        /** The system asks whether to share this phone's Wi-Fi. */
        public data object Asking : Chapter

        public data class Joining(val cable: Boolean) : Chapter

        public data class Online(val how: CameOnline) : Chapter

        /** The link is fetched and the passkey made. */
        public data object Securing : Chapter

        /** Paired. */
        public data object Connected : Chapter

        /** It stopped: Connect tries again. */
        public data object Waiting : Chapter
    }

    /** The app has a simulated home to show. */
    public val canDemo: Boolean get() = app.canDemo && !app.pairingAnother

    public val chapter: Chapter
        get() {
            if (justPaired) return Chapter.Connected
            if (stage == Stage.PAIRING || securing) return Chapter.Securing
            cameOnline?.let { return Chapter.Online(it) }
            if (offeredFingerprint != null) return Chapter.Offer
            if (pairingLink) return Chapter.Pairing
            return when (nearby.phase) {
                NearbyFinder.Phase.Off, NearbyFinder.Phase.Nothing -> Chapter.Start
                NearbyFinder.Phase.Looking -> Chapter.Looking
                is NearbyFinder.Phase.Network -> Chapter.Network
                is NearbyFinder.Phase.Joining -> if (nearby.asking) Chapter.Asking else Chapter.Joining(nearby.byCable)
                is NearbyFinder.Phase.Connecting -> Chapter.Securing
                is NearbyFinder.Phase.Found -> if (showingFound || connectingNearby || goesOn()) Chapter.Found else Chapter.Waiting
            }
        }

    /**
     * The box was just found and is about to go on by itself
     * ([connectFoundBox]): between the two there is a frame or more, and
     * Connect must not show in it only to go again.
     */
    private fun goesOn(): Boolean {
        val box = nearby.box ?: return false
        return noBoxYet && offeredFingerprint == null && triedNearby[box.id] == null
    }

    /**
     * Boxes this phone has gone on with by itself: finding the box was the
     * owner's ask, so the box found connects at once. A box tried waits for
     * the owner's Connect; one whose link dropped and came back goes on by
     * itself again, a few times.
     */
    private val triedNearby = mutableStateMapOf<String, Int>()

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
                val box = Enrollment.parseScanned(link).boxStaticPublic
                offeredFingerprint = SiteList.fingerprint(box)
                offersKnownBox = known?.siteId == SiteList.siteID(box)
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
    public val noBoxYet: Boolean get() = known == null && !app.recovering || app.pairingAnother

    /**
     * Scanned with the camera or pasted: a deliberate act, so it pairs.
     * An assistant's consent page goes where its link goes.
     */
    public suspend fun pair(raw: String) {
        pair(raw, retry = NodeWords.text("That didn't work. Try scanning again."), newBox = false)
    }

    /**
     * [retry] is the sentence for a failure with no words of its own: a
     * link that was never scanned does not say to scan again.
     */
    private suspend fun pair(raw: String, retry: String, newBox: Boolean) {
        if (OfferLink.parse(raw) != null) return scannedOffer(raw)
        stage = Stage.PAIRING
        say(null)
        try {
            val site = app.pairing.pair(raw)
            // The pairing screen says pairing accepts the FTW Cloud terms.
            CloudConsent.acceptByPairing(site.siteId, defaults)
            if (newBox) {
                justPaired = true
                pairedMoment()
            }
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
            say((e as? HelpfulError)?.help ?: retry, appBehind = (e as? EnrollmentError)?.updatesApp == true)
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

    /**
     * The owner asked to discover a box: a phone with no home looks for a
     * new box beside it, afresh each time. A phone that has a home, or a
     * link in hand, has nothing to look for. Nothing looks before this.
     */
    public fun lookNearby() {
        if (!noBoxYet || offeredFingerprint != null) return
        say(null)
        triedNearby.clear()
        askedToShare = false
        nearby.lookAgain()
    }

    /**
     * A look ended with no box. One that lost a box the owner had chosen
     * says so; one that found none is the start again, with nothing said.
     */
    public fun lookEnded() {
        if (nearby.lost) say(NearbyTrouble.UNREACHABLE.help)
        nearby.stop()
    }

    /**
     * The box found beside the phone hands over its pairing link, which
     * then pairs as a scanned one does. A box with no way to the internet
     * asks for a network first, and the screen offers one.
     */
    public suspend fun connectNearby() {
        if (connectingNearby) return
        say(null)
        if (pairOrNeedsNetwork()) shareWifi()
    }

    /**
     * Readies the box and pairs with it. True for a box with no network
     * that the system can be asked to share this phone's Wi-Fi with: it
     * asks at once, the first time, with no tap of ours before its own.
     */
    private suspend fun pairOrNeedsNetwork(): Boolean {
        attempt += 1
        val mine = attempt
        connectingNearby = true
        cloudUnreachable = false
        try {
            val online = nearby.ready()
            if (mine != attempt) return false
            if (!online) {
                if (nearby.canShare && !askedToShare) {
                    askedToShare = true
                    return true
                }
                // Android's own: the link is made fit for a network first,
                // and the form comes once Android's question is answered.
                // A no leaves the form too; the network's write asks again.
                if (!nearby.canShare) {
                    pairingLink = true
                    try {
                        nearby.secure()
                    } finally {
                        pairingLink = false
                    }
                    if (mine != attempt) return false
                }
                typingNetwork = typingNetwork || !nearby.canShare
                return false
            }
            securing = true
            val link = linkOnceTheBoxReachesCloud(mine)
            if (mine != attempt) return false
            pair(link, retry = NodeWords.text("That didn't work. Try again."), newBox = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A try the owner stopped waiting for says nothing.
            if (mine != attempt) return false
            cloudUnreachable = (e as? NearbyException)?.trouble == NearbyTrouble.OFFLINE
            say((e as? HelpfulError)?.help ?: NodeWords.text("That didn't work. Try again."))
        } finally {
            if (mine == attempt) {
                connectingNearby = false
                securing = false
                reachingCloud = false
            }
        }
        return false
    }

    /** The owner stopped waiting for this try: it ends without a word. */
    private class Stopped : Exception()

    /**
     * The found box's pairing link. A box that has just got its network
     * says it cannot reach FTW Cloud for a moment yet, and that is nothing
     * for its owner to do anything about: the box is asked again, quietly.
     * After [cloudSlowMs] the screen says that is what it waits for, and
     * the owner may stop. Only a box that still cannot after
     * [cloudPatienceMs] is said to be offline.
     */
    private suspend fun linkOnceTheBoxReachesCloud(mine: Int): String {
        val begun = app.clock.monoMs
        val end = begun + cloudPatienceMs
        while (true) {
            try {
                return nearby.link()
            } catch (e: NearbyException) {
                if (e.trouble != NearbyTrouble.OFFLINE || app.clock.monoMs >= end || mine != attempt) throw e
                if (app.clock.monoMs - begun >= cloudSlowMs) reachingCloud = true
                cloudPause()
                if (mine != attempt) throw Stopped()
            }
        }
    }

    /**
     * The owner stops waiting for the box to reach FTW Cloud. The box stays
     * on show; the ask on its way ends by itself and changes nothing.
     * Nothing stops once the passkey is made: the box has its owner then.
     */
    public fun stopSecuring() {
        if (!connectingNearby || stage == Stage.PAIRING) return
        attempt += 1
        // Waited long enough to be told why: another network is offered.
        cloudUnreachable = reachingCloud
        connectingNearby = false
        securing = false
        reachingCloud = false
        nearby.letGo()
        say(null)
    }

    /**
     * The box is online but does not reach FTW Cloud: the owner gives it
     * another network, as for a box with none.
     */
    public fun chooseAnotherNetwork() {
        if (chapter != Chapter.Waiting) return
        say(null)
        cloudUnreachable = false
        nearby.needNetwork()
        typingNetwork = !nearby.canShare
    }

    /** Where Back leads from here, when the owner can go back. */
    public enum class Back {
        /** From the typed network to the ways to give the box one. */
        CHOICES,

        /** To the start, where Discover looks again. */
        START,

        /** From the typed code to the camera. */
        SCAN,

        /** Out of pairing one more home, to the one that is open. */
        HOME,
    }

    /**
     * Android's own, for its two screens: the camera, the typed code, or the
     * passkey one of them leads to is on show, not the search for a box.
     */
    public val byCode: Boolean
        get() = stage == Stage.SCANNING || stage == Stage.ENTERING_CODE || stage == Stage.PAIRING && nearby.box == null

    /**
     * Back is offered where the owner chooses and nothing is under way: the
     * camera and the typed code, the network step, a box that stopped, and a
     * look Bluetooth cannot make. What is under way has Cancel, or is over
     * in a moment.
     */
    public val back: Back?
        get() = if (stage == Stage.SCANNING) Back.START else if (stage == Stage.ENTERING_CODE) Back.SCAN else when (chapter) {
            Chapter.Start -> if (app.pairingAnother) Back.HOME else null
            Chapter.Network -> if (typingNetwork && nearby.canShare) Back.CHOICES else Back.START
            Chapter.Waiting -> Back.START
            // Android's own: no system card stands over a look here, so
            // Back ends one under way too; the iPhone's card has its own
            // way out, and Back there is for a look Bluetooth cannot make.
            Chapter.Looking -> Back.START
            else -> null
        }

    public fun goBack() {
        when (back) {
            Back.CHOICES -> {
                say(null)
                faultyField = null
                offersHidden = false
                typingNetwork = false
            }
            Back.START -> startOver()
            Back.SCAN -> scan()
            Back.HOME -> app.pairingAnother = false
            null -> Unit
        }
    }

    /**
     * The box the look found connects without another tap: Discover was
     * the owner's yes. Each box goes on by itself once; after a failure it
     * waits for Connect.
     */
    public suspend fun connectFoundBox() {
        val box = (nearby.phase as? NearbyFinder.Phase.Found)?.box
        if (!noBoxYet || offeredFingerprint != null || connectingNearby || showingFound || box == null) return
        val tried = triedNearby[box.id] ?: 0
        if (tried >= OWN_TRIES) return
        triedNearby[box.id] = tried + 1
        if (tried == 0) {
            // Found: said for a moment of its own.
            showingFound = true
            try {
                foundMoment()
            } finally {
                showingFound = false
            }
            if (nearby.phase != NearbyFinder.Phase.Found(box)) return
        }
        connectNearby()
    }

    /** The found box went on by itself and stopped: Connect tries again. */
    public fun waitsForConnect(box: NearbyBox): Boolean =
        !connectingNearby && !showingFound && !justPaired && cameOnline == null && (triedNearby[box.id] ?: 0) > 0

    /**
     * Shares this phone's Wi-Fi with the box; once the box is online it
     * pairs, as Connect does.
     */
    public suspend fun shareWifi() {
        say(null)
        typingNetwork = false
        faultyField = null
        offersHidden = false
        if (!nearby.share()) {
            // A share the owner turned down, or one this phone cannot
            // make, is no fault: the other ways are on the screen, and
            // nothing is said in an error's voice.
            val trouble = nearby.networkTrouble
            if (trouble != null && trouble != NetworkTrouble.DECLINED && trouble != NetworkTrouble.UNAVAILABLE) say(trouble.help)
            if (!nearby.canShare) typingNetwork = true
            return
        }
        onlineThenConnect(CameOnline.WIFI)
    }

    /** Waits for the box to come online through a cable; once it is, it pairs. */
    public suspend fun useCable() {
        say(null)
        typingNetwork = false
        faultyField = null
        offersHidden = false
        if (!nearby.cable()) {
            say(nearby.networkTrouble?.help)
            return
        }
        onlineThenConnect(CameOnline.CABLE)
    }

    /**
     * The box came online: the screen says so for a moment, then the box
     * connects, which is where the passkey is asked for.
     */
    private suspend fun onlineThenConnect(how: CameOnline) {
        cameOnline = how
        try {
            onlineMoment()
        } finally {
            cameOnline = null
        }
        connectNearby()
    }

    /**
     * The start again: nothing looks, nothing typed is kept, and Discover
     * looks afresh.
     */
    private fun startOver() {
        attempt += 1
        stage = Stage.INTRO
        say(null)
        typingNetwork = false
        wifiName = ""
        wifiPassword = ""
        faultyField = null
        offersHidden = false
        cloudUnreachable = false
        connectingNearby = false
        securing = false
        reachingCloud = false
        pairingLink = false
        nearby.stop()
    }

    /** The owner stops waiting for the box and picks another way. */
    public fun stopWaiting() {
        say(null)
        nearby.stopWaiting()
    }

    /**
     * Gives the box the network the owner typed; once the box is online it
     * pairs. The name goes without the spaces around it, and the password
     * as it was typed, before a keyboard made dashes and curly quotes of
     * it. A name the box cannot see is tried once more with its apostrophes
     * the other way, since the two look alike. [hidden] is a network that
     * does not say its name.
     */
    public suspend fun joinTypedNetwork(hidden: Boolean = false) {
        say(null)
        faultyField = null
        offersHidden = false
        val name = NearbyNetwork.tidied(wifiName)
        val password = NearbyNetwork.plain(wifiPassword)
        wifiName = name
        wifiPassword = password
        try {
            var joined = nearby.give(name = name, password = password, hidden = hidden)
            if (!joined && nearby.networkTrouble == NetworkTrouble.NOT_FOUND) {
                val other = NearbyNetwork.otherSpelling(name)
                if (other != null && runCatching { NearbyNetwork.bytes(name = other, password = password) }.isSuccess) {
                    joined = nearby.give(name = other, password = password, hidden = hidden)
                    if (joined) wifiName = other
                }
            }
            if (!joined) {
                val trouble = nearby.networkTrouble
                say(trouble?.help)
                offersHidden = trouble == NetworkTrouble.NOT_FOUND && !hidden
                // A password the network refused is the one thing to mend;
                // a network not seen has more than one way on.
                faultyField = if (trouble == NetworkTrouble.PASSWORD) NetworkField.PASSWORD else null
                return
            }
            wifiPassword = ""
            onlineThenConnect(CameOnline.WIFI)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NearbyNetwork.TroubleException) {
            when (e.trouble) {
                NearbyNetwork.Trouble.NAME -> {
                    faultyField = NetworkField.NAME
                    say(NearbyNetwork.Trouble.NAME.help)
                }
                NearbyNetwork.Trouble.PASSWORD -> {
                    faultyField = NetworkField.PASSWORD
                    say(
                        if (NearbyNetwork.isPlain(password)) {
                            NearbyNetwork.Trouble.PASSWORD.help
                        } else {
                            NodeWords.text("A Wi-Fi password has only plain letters, digits and signs: no å, ä, ö or emoji.")
                        },
                    )
                }
            }
        } catch (e: Exception) {
            say((e as? HelpfulError)?.help ?: NodeWords.text("That didn't work. Try again."))
        }
    }

    /** The typed network can be sent: it has a name. */
    public val canJoinTyped: Boolean get() = NearbyNetwork.tidied(wifiName).isNotEmpty()

    /**
     * The way in for a box that is already set up: its QR through the
     * camera. From the typed code this is the way back, and ends a code on
     * its way.
     */
    public fun scan() {
        work?.cancel()
        work = null
        codeAttempt += 1
        codeBusy = false
        password = ""
        needsPassword = false
        say(null)
        stage = Stage.SCANNING
    }

    public fun enterCode() {
        say(null)
        stage = Stage.ENTERING_CODE
    }

    /**
     * What was typed or pasted says where the box is: a whole pairing link,
     * or a code copied from the box's page with its address. The address is
     * then not asked for.
     */
    public val codeHasAddress: Boolean
        get() {
            val typed = code.trim()
            if (runCatching { Enrollment.parseScanned(typed) }.isSuccess) return true
            val link = runCatching { java.net.URI(typed) }.getOrNull() ?: return false
            return link.scheme != null && !link.rawFragment.isNullOrEmpty()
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
        offersKnownBox = false
    }

    /**
     * Android's own, where the start lives on while a link arrives: one that
     * is no pairing code is let go, and the start says so.
     */
    public fun letGoOfBrokenLink() {
        val link = app.offeredLink ?: return
        if (reads(link)) return
        cancel()
        app.offeredLink = null
        say(NodeWords.text("That link is not an FTW pairing code."))
    }

    public fun openKnown() {
        val known = known ?: return
        app.paired(known.siteId)
    }

    /**
     * A picture was read and held no pairing code. The camera and the other
     * ways stay where they are.
     */
    public fun noCodeFound() {
        say(NodeWords.text("There is no FTW pairing code in that picture. Try a closer screenshot of the QR."))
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
        wifiPassword = ""
        stage = Stage.INTRO
        say(null)
    }

    public fun dismiss() {
        app.recovering = false
    }

    public companion object {
        private const val OWN_TRIES = 3

        /** [link] is a pairing link whole enough to ask about. */
        public fun reads(link: String): Boolean = runCatching { Enrollment.parseScanned(link) }.isSuccess
    }
}
