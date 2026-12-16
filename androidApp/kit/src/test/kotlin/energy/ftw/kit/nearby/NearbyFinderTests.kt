package energy.ftw.kit.nearby

import energy.ftw.kit.identity.EnrollmentTest
import energy.ftw.kit.support.ManualScheduler
import energy.ftw.kit.task
import energy.ftw.shared.nearby.NearbyNetwork
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Swift's `NearbyFinderTests` in `FTWKitTests/NearbyTests.swift`. Where the
 * Swift test waits a moment for the finder's own task, the test's clock
 * runs what is ready ([settle]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NearbyFinderTests {
    companion object {
        val box = NearbyBox(id = "radio-1", name = "FTW-7K2P")
        val online = NearbyWire.Info(name = "FTW-7K2P", state = "new", online = true)

        fun offline(wifi: String? = null) = NearbyWire.Info(name = "FTW-7K2P", state = "new", online = false, wifi = wifi)
    }

    /** A finder that reads the box at once while it joins. */
    private fun TestScope.finder(
        radio: ScriptedRadio,
        patience: Patience = Patience(),
        joinLook: (suspend () -> Unit)? = {},
        joinWaitMs: Double = NearbyFinder.JOIN_WAIT_MS,
    ): NearbyFinder =
        NearbyFinder(radio, backgroundScope, ManualScheduler(), patience = patience::wait, joinLook = joinLook, joinWaitMs = joinWaitMs)

    /** A finder with its own patience: the eight seconds never pass by themselves. */
    private fun TestScope.plain(radio: ScriptedRadio?): NearbyFinder = NearbyFinder(radio, backgroundScope, ManualScheduler())

    /** The box on show, found. */
    private fun TestScope.found(radio: ScriptedRadio): NearbyFinder {
        val finder = finder(radio)
        radio.send(NearbySighting.Box(box))
        finder.look()
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        return finder
    }

    /** The finder reads the radio on its own coroutine; let it run. */
    private fun TestScope.settle() = runCurrent()

    private suspend fun trouble(block: suspend () -> Unit): NearbyTrouble = assertFailsWith<NearbyException> { block() }.trouble

    @Test
    fun aBoxThatIsOnlineIsReadyToPair() = runTest {
        val radio = ScriptedRadio()
        radio.says(online)
        val finder = found(radio)
        assertTrue(finder.ready())
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
    }

    @Test
    fun aBoxWithNoWayOutAsksForANetworkAndTheIPhoneSharesIts() = runTest {
        val radio = ScriptedRadio()
        radio.says(offline(), offline(), offline("joining"), online)
        val finder = found(radio)
        assertFalse(finder.ready())
        assertEquals(NearbyFinder.Phase.Network(box), finder.phase)
        assertTrue(finder.share())
        assertEquals(1, radio.sharesAsked)
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        assertNull(finder.networkTrouble)
    }

    @Test
    fun anOldWordFromAnEarlierTryIsNotTakenForThisOne() = runTest {
        val radio = ScriptedRadio()
        // The box still says the last try's password was wrong until the
        // network the system shares arrives.
        radio.says(offline("password"), offline("password"), offline("joining"), offline("password"))
        val finder = found(radio)
        assertFalse(finder.ready())
        assertFalse(finder.share())
        assertEquals(NetworkTrouble.PASSWORD, finder.networkTrouble)
        assertEquals(NearbyFinder.Phase.Network(box), finder.phase)
        // It took the word only after the box said it was joining.
        assertEquals("password", radio.info(box).wifi)
    }

    @Test
    fun theScreenSaysJoiningFromTheTapWhileIOSStillAnswers() = runTest {
        val radio = ScriptedRadio()
        radio.says(offline(), offline("joining"), online)
        radio.sharesAfter(200)
        val finder = found(radio)
        finder.ready()
        assertEquals(NearbyFinder.Phase.Network(box), finder.phase)
        val sharing = task { finder.share() }
        // The system has not answered yet, and the Share button is already gone.
        advanceTimeBy(60)
        assertEquals(NearbyFinder.Phase.Joining(box), finder.phase)
        assertTrue(finder.asking)
        advanceUntilIdle()
        assertTrue(sharing.value)
        assertFalse(finder.asking)
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
    }

    @Test
    fun aShareTheOwnerTurnsDownOrIOSCannotMakeLeavesTyping() = runTest {
        val radio = ScriptedRadio()
        radio.says(offline())
        radio.shares(WifiShare.DECLINED, WifiShare.UNAVAILABLE)
        val finder = found(radio)
        finder.ready()
        assertFalse(finder.share())
        assertEquals(NetworkTrouble.DECLINED, finder.networkTrouble)
        assertTrue(finder.canShare)
        assertFalse(finder.share())
        assertEquals(NetworkTrouble.UNAVAILABLE, finder.networkTrouble)
        assertFalse(finder.canShare)
        assertEquals(NearbyFinder.Phase.Network(box), finder.phase)
    }

    @Test
    fun aTypedNetworkGoesToTheBoxAndAWrongPasswordSaysSo() = runTest {
        val radio = ScriptedRadio()
        radio.says(offline(), offline("joining"), offline("password"))
        val finder = found(radio)
        finder.ready()
        assertFalse(finder.give(name = "Fjord", password = "a wrong one"))
        assertEquals(1, radio.networks.size)
        assertContentEquals(NearbyNetwork.bytes(name = "Fjord", password = "a wrong one"), radio.networks[0])
        assertEquals(NetworkTrouble.PASSWORD, finder.networkTrouble)
        assertEquals(NearbyFinder.Phase.Network(box), finder.phase)
        // A password Wi-Fi could not have never leaves the phone.
        assertEquals(
            NearbyNetwork.Trouble.PASSWORD,
            assertFailsWith<NearbyNetwork.TroubleException> { finder.give(name = "Fjord", password = "short") }.trouble,
        )
        assertEquals(1, radio.networks.size)

        radio.says(offline("joining"), online)
        assertTrue(finder.give(name = "Fjord", password = "correct horse"))
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
    }

    @Test
    fun aBoxThatNeverComesOnlineIsSlow() = runTest {
        val radio = ScriptedRadio()
        radio.says(offline(), offline("joining"))
        val finder = found(radio)
        finder.ready()
        assertFalse(finder.share())
        assertEquals(NetworkTrouble.SLOW, finder.networkTrouble)
        assertEquals(NearbyFinder.Phase.Network(box), finder.phase)
    }

    @Test
    fun iOSsCardLooksAsLongAsItIsUpAndNoBoxFoundComesWhenItCloses() = runTest {
        val radio = ScriptedRadio()
        val patience = Patience()
        val finder = finder(radio, patience, joinLook = null)
        finder.look()
        radio.send(NearbySighting.Picking)
        settle()
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        // The finder's own patience runs out behind the chooser: still looking.
        patience.runOut()
        settle()
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        // The chooser closes with no box chosen: no box found.
        radio.send(NearbySighting.Dismissed)
        settle()
        assertEquals(NearbyFinder.Phase.Nothing, finder.phase)
        // A box chosen on a chooser opened again still shows.
        radio.send(NearbySighting.Picking)
        settle()
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        radio.send(NearbySighting.Box(box))
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
    }

    @Test
    fun aBoxChosenOnTheCardIsBeingReachedUntilItShowsOrTimeRunsOut() = runTest {
        val radio = ScriptedRadio()
        val finder = finder(radio, Patience(), joinLook = null)
        finder.look()
        radio.send(NearbySighting.Picking)
        radio.send(NearbySighting.Chosen)
        settle()
        assertTrue(finder.reaching)
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        radio.send(NearbySighting.Box(box))
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        assertFalse(finder.reaching)

        // One that never answers: after twice the patience, look again.
        val silent = ScriptedRadio()
        val second = Patience()
        val other = finder(silent, second, joinLook = null)
        other.look()
        silent.send(NearbySighting.Chosen)
        settle()
        assertTrue(other.reaching)
        second.runOut()
        settle()
        assertTrue(other.reaching && other.phase == NearbyFinder.Phase.Looking)
        second.runOut()
        settle()
        assertEquals(NearbyFinder.Phase.Nothing, other.phase)
        assertFalse(other.reaching)
    }

    @Test
    fun aBoxTheCardCouldNotSetUpIsLostAndOneNeverChosenIsNot() = runTest {
        val radio = ScriptedRadio()
        val finder = finder(radio, Patience(), joinLook = null)
        finder.look()
        radio.send(NearbySighting.Picking)
        radio.send(NearbySighting.Failed)
        settle()
        assertEquals(NearbyFinder.Phase.Nothing, finder.phase)
        assertTrue(finder.lost)
        // A chooser closed with no box chosen loses nothing.
        finder.lookAgain()
        assertFalse(finder.lost)
        settle()
        radio.send(NearbySighting.Picking)
        radio.send(NearbySighting.Dismissed)
        settle()
        assertEquals(NearbyFinder.Phase.Nothing, finder.phase)
        assertFalse(finder.lost)
    }

    @Test
    fun bluetoothComingOnDoesNotEndTheReachingAndALinkThatDropsIsReachedAgain() = runTest {
        val radio = ScriptedRadio()
        val patience = Patience()
        val finder = finder(radio, patience, joinLook = null)
        finder.look()
        radio.send(NearbySighting.Picking)
        radio.send(NearbySighting.Chosen)
        settle()
        assertTrue(finder.reaching)
        // Bluetooth says it is on a moment after the chooser closes.
        radio.send(NearbySighting.Available)
        settle()
        assertTrue(finder.reaching && finder.phase == NearbyFinder.Phase.Looking)
        radio.send(NearbySighting.Box(box))
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        // The link drops: the box is reached again, not looked for.
        radio.send(NearbySighting.Gone(box.id))
        radio.send(NearbySighting.Chosen)
        settle()
        assertTrue(finder.reaching)
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        // It never comes back: after twice the patience it is lost.
        patience.runOut()
        patience.runOut()
        patience.runOut()
        settle()
        assertEquals(NearbyFinder.Phase.Nothing, finder.phase)
        assertTrue(finder.lost)
    }

    @Test
    fun aSharedNetworkThatNeverReachesTheBoxSaysSo() = runTest {
        // The system said shared, but the box never starts to join: the
        // network went nowhere, and the owner can share again or type it.
        val radio = ScriptedRadio()
        radio.says(offline())
        val finder = found(radio)
        finder.ready()
        assertFalse(finder.share())
        assertEquals(NetworkTrouble.NOT_RECEIVED, finder.networkTrouble)
        assertEquals(NearbyFinder.Phase.Network(box), finder.phase)
        assertTrue(radio.reads <= NearbyFinder.FIRST_WORD_LOOKS + 1)
    }

    @Test
    fun aCableIsWaitedForAndNoWiFiWordStopsIt() = runTest {
        val radio = ScriptedRadio()
        radio.says(offline("password"), offline("password"), offline("password"), online)
        val finder = found(radio)
        finder.ready()
        assertTrue(finder.cable())
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        assertFalse(finder.byCable)

        radio.says(offline())
        finder.ready()
        assertFalse(finder.cable())
        assertEquals(NetworkTrouble.NO_CABLE, finder.networkTrouble)
    }

    @Test
    fun theOwnerStopsWaitingAndChoosesAgain() = runTest {
        val radio = ScriptedRadio()
        radio.says(offline())
        val finder = finder(radio, Patience(), joinLook = { delay(20) })
        radio.send(NearbySighting.Box(box))
        finder.look()
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        finder.ready()
        val waiting = task { finder.cable() }
        advanceTimeBy(30)
        assertEquals(NearbyFinder.Phase.Joining(box), finder.phase)
        assertTrue(finder.byCable)
        finder.stopWaiting()
        advanceUntilIdle()
        assertFalse(waiting.value)
        assertEquals(NearbyFinder.Phase.Network(box), finder.phase)
        assertNull(finder.networkTrouble)
    }

    /**
     * The time ran out while nobody read the box, as after a while in the
     * background: it is read once more before it is said to be slow.
     */
    @Test
    fun aBoxReadLateIsOnlineIfItSaysSoAndSlowOnlyIfNot() = runTest {
        val radio = ScriptedRadio()
        radio.says(offline(), online)
        val late = finder(radio, joinWaitMs = 0.0)
        radio.send(NearbySighting.Box(box))
        late.look()
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), late.phase)
        late.ready()
        assertTrue(late.share())
        assertNull(late.networkTrouble)
        assertEquals(NearbyFinder.Phase.Found(box), late.phase)

        val other = ScriptedRadio()
        other.says(offline(), offline("joining"))
        val slow = finder(other, joinWaitMs = 0.0)
        other.send(NearbySighting.Box(box))
        slow.look()
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), slow.phase)
        slow.ready()
        assertFalse(slow.share())
        assertEquals(NetworkTrouble.SLOW, slow.networkTrouble)
        assertEquals(2, other.reads)
    }

    /**
     * The owner stopped waiting while the box joined a network. The box
     * goes on with it and takes no other meanwhile, so the next network
     * waits until the box has said how the last one went.
     */
    @Test
    fun aBoxStillJoiningTheLastNetworkGetsTheNextWhenThatEnds() = runTest {
        val radio = ScriptedRadio()
        radio.says(offline())
        val look = Patience()
        val finder = finder(radio, joinLook = look::wait)
        radio.send(NearbySighting.Box(box))
        finder.look()
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        finder.ready()
        val first = task { finder.give(name = "Guest", password = "a wrong one") }
        settle()
        assertTrue(finder.phase == NearbyFinder.Phase.Joining(box) && radio.networks.size == 1)
        finder.stopWaiting()
        look.runOut()
        settle()
        assertFalse(first.value)
        assertEquals(NearbyFinder.Phase.Network(box), finder.phase)
        look.reset()

        // Still joining Guest twice, then refused there; then Fjord, joined.
        radio.says(offline("joining"), offline("joining"), offline("password"), offline("joining"), online)
        val second = task { finder.give(name = "Fjord", password = "correct horse") }
        for (turn in 0 until 400) {
            if (radio.networks.size >= 2) break
            look.runOut()
            settle()
        }
        // The box was read to the end of the last join before it got the next.
        assertEquals(listOf(1, 4), radio.readsWhenGiven)
        for (turn in 0 until 400) {
            if (finder.phase != NearbyFinder.Phase.Joining(box)) break
            look.runOut()
            settle()
        }
        assertTrue(second.value)
        assertNull(finder.networkTrouble)
        assertEquals(2, radio.networks.size)
    }

    /**
     * The join the owner stopped waiting for got the box online after
     * all: the next share has nothing to ask the system for.
     */
    @Test
    fun aJoinTheOwnerStoppedWaitingForThatWorkedNeedsNoShare() = runTest {
        val radio = ScriptedRadio()
        radio.says(offline())
        val look = Patience()
        val finder = finder(radio, joinLook = look::wait)
        radio.send(NearbySighting.Box(box))
        finder.look()
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        finder.ready()
        val first = task { finder.give(name = "Fjord", password = "correct horse") }
        settle()
        assertTrue(finder.phase == NearbyFinder.Phase.Joining(box) && radio.networks.size == 1)
        finder.stopWaiting()
        look.runOut()
        settle()
        assertFalse(first.value)
        look.reset()

        radio.says(NearbyWire.Info(name = "FTW-7K2P", state = "new", online = true, wifi = "joined"))
        // In a task: a share that went on to wait for a look nobody ends would not come back.
        val sharing = task { finder.share() }
        settle()
        assertTrue(sharing.value)
        assertEquals(0, radio.sharesAsked)
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
    }

    /**
     * A box that is online on a network that leads nowhere gets another.
     * Being online says nothing of the new one until the box has said it
     * is joining it.
     */
    @Test
    fun aBoxOnlineOnANetworkThatLeadsNowhereGetsAnother() = runTest {
        val onOld = NearbyWire.Info(name = "FTW-7K2P", state = "new", online = true, wifi = "joined")
        val switching = NearbyWire.Info(name = "FTW-7K2P", state = "new", online = true, wifi = "joining")
        val radio = ScriptedRadio()
        val finder = found(radio)
        assertTrue(finder.ready())
        finder.needNetwork()
        assertEquals(NearbyFinder.Phase.Network(box), finder.phase)

        // Typed: the box says joining from the write on.
        radio.says(switching, switching, onOld)
        val before = radio.reads
        assertTrue(finder.give(name = "Fjord", password = "correct horse"))
        assertEquals(before + 3, radio.reads)
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)

        // Shared: the system hands the network over a moment later, and
        // the box is on the old one until then.
        finder.needNetwork()
        radio.says(onOld, onOld, switching, onOld)
        val then = radio.reads
        assertTrue(finder.share())
        assertEquals(then + 4, radio.reads)
    }

    /**
     * The owner stopped waiting for the box's link. The ask on its way
     * ends by itself, the next one is sent only then, and the first one's
     * end does not take the screen back from the second.
     */
    @Test
    fun anAskTheOwnerStoppedWaitingForEndsBeforeTheNextIsSent() = runTest {
        val radio = ScriptedRadio(link = EnrollmentTest.V3)
        radio.asksAfter(120)
        val finder = found(radio)
        val first = task { finder.link() }
        settle()
        assertTrue(finder.phase == NearbyFinder.Phase.Connecting(box) && radio.asked.size == 1)
        finder.letGo()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        val second = task { finder.link() }
        settle()
        assertEquals(NearbyFinder.Phase.Connecting(box), finder.phase)
        // The box answers the first ask; Swift awaits the first task here.
        advanceTimeBy(120)
        settle()
        assertTrue(first.isDone)
        // The first has ended; the second is the one on show.
        assertEquals(NearbyFinder.Phase.Connecting(box), finder.phase)
        advanceTimeBy(120)
        settle()
        assertEquals(EnrollmentTest.V3, second.value)
        assertEquals(2, radio.asked.size)
        assertFalse(radio.asksCrossed)
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
    }

    @Test
    fun aTypedNetworkIsMadeFitForTheBox() {
        assertEquals("Fjord", NearbyNetwork.tidied("  Fjord \n"))
        // 32 bytes is all Wi-Fi has room for, cut between characters.
        assertEquals(32, NearbyNetwork.clipped("a".repeat(40)).toByteArray(Charsets.UTF_8).size)
        assertEquals("å".repeat(16), NearbyNetwork.clipped("å".repeat(20)))
        assertEquals("Fjord", NearbyNetwork.clipped("Fjord"))
        // Android's own check: a letter with its ring apart is one character,
        // and is kept whole or left out, as on iPhone.
        assertEquals("a\u030A".repeat(10), NearbyNetwork.clipped("a\u030A".repeat(20)))
        // A keyboard's dash and curly quotes, back as they were typed.
        assertEquals("it's--\"ok\"", NearbyNetwork.plain("it\u2019s\u2014\u201Cok\u201D"))
        assertEquals("correct horse", NearbyNetwork.plain("correct horse"))
        assertTrue(NearbyNetwork.isPlain("correct horse!"))
        assertFalse(NearbyNetwork.isPlain("lösenord123"))
        assertFalse(NearbyNetwork.isPlain("pass😀word"))
        // The other apostrophe, either way; none without one.
        assertEquals("Anna\u2019s", NearbyNetwork.otherSpelling("Anna's"))
        assertEquals("Anna's", NearbyNetwork.otherSpelling("Anna\u2019s"))
        assertNull(NearbyNetwork.otherSpelling("Fjord"))
        // A network that does not say its name carries the flag for it.
        assertEquals(1.toByte(), NearbyNetwork.bytes(name = "Fjord", password = "", hidden = true)[1])
        // An open network has no password, and none is sent.
        assertContentEquals(byteArrayOf(1, 0, 5) + "Fjord".toByteArray(Charsets.UTF_8), NearbyNetwork.bytes(name = "Fjord", password = ""))
    }

    @Test
    fun aBoxWithAnOwnerIsNotReady() = runTest {
        val radio = ScriptedRadio()
        radio.says(NearbyWire.Info(name = "FTW-7K2P", state = "owned", online = true))
        val finder = found(radio)
        assertEquals(NearbyTrouble.OWNED, trouble { finder.ready() })
    }

    @Test
    fun aClosedCardIsNoBoxFound() = runTest {
        val radio = ScriptedRadio()
        val finder = finder(radio)
        finder.look()
        radio.send(NearbySighting.Dismissed)
        settle()
        assertEquals(NearbyFinder.Phase.Nothing, finder.phase)
    }

    @Test
    fun showsTheFirstBoxAndHandsItsLinkOn() = runTest {
        val radio = ScriptedRadio(link = EnrollmentTest.V3)
        val finder = plain(radio)
        assertEquals(NearbyFinder.Phase.Off, finder.phase)
        finder.look()
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        radio.send(NearbySighting.Box(box))
        radio.send(NearbySighting.Box(NearbyBox(id = "radio-2", name = "FTW-OTHER")))
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        assertEquals(EnrollmentTest.V3, finder.link())
        // Still on show: a cancelled passkey asks the same box again.
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        assertEquals(listOf("radio-1"), radio.asked)
    }

    @Test
    fun aBoxThatLeavesIsTakenOffShow() = runTest {
        val radio = ScriptedRadio(link = EnrollmentTest.V3)
        val finder = plain(radio)
        finder.look()
        radio.send(NearbySighting.Box(box))
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        radio.send(NearbySighting.Gone("radio-1"))
        settle()
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        radio.send(NearbySighting.Unavailable(NearbyTrouble.OFF))
        settle()
        assertEquals(NearbyTrouble.OFF, finder.trouble)
        finder.stop()
        assertEquals(NearbyFinder.Phase.Off, finder.phase)
        assertNull(finder.trouble)
    }

    @Test
    fun saysWhyABoxGaveNoLink() = runTest {
        val cases = listOf(
            NearbyWire.refusal("owned") to NearbyTrouble.OWNED,
            NearbyWire.refusal("offline") to NearbyTrouble.OFFLINE,
            NearbyWire.refusal("busy") to NearbyTrouble.FAILED,
            byteArrayOf(9, 9) to NearbyTrouble.FAILED,
        )
        for ((reply, expected) in cases) {
            val radio = ScriptedRadio(reply = reply)
            val finder = plain(radio)
            finder.look()
            radio.send(NearbySighting.Box(box))
            settle()
            assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
            assertEquals(expected, trouble { finder.link() })
            assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        }
        val silent = ScriptedRadio(failure = NearbyTrouble.UNREACHABLE)
        val finder = plain(silent)
        finder.look()
        silent.send(NearbySighting.Box(box))
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        assertEquals(NearbyTrouble.UNREACHABLE, trouble { finder.link() })
    }

    @Test
    fun withoutARadioItNeverLooks() = runTest {
        val finder = plain(null)
        finder.look()
        assertEquals(NearbyFinder.Phase.Off, finder.phase)
        finder.lookAgain()
        assertEquals(NearbyFinder.Phase.Off, finder.phase)
        assertEquals(NearbyTrouble.UNREACHABLE, trouble { finder.link() })
    }

    @Test
    fun aLookThatSeesNoBoxSaysSoAndTheOwnerLooksAgain() = runTest {
        val radio = ScriptedRadio(link = EnrollmentTest.V3)
        val patience = Patience()
        val finder = finder(radio, patience, joinLook = null)
        finder.look()
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        patience.runOut()
        settle()
        assertEquals(NearbyFinder.Phase.Nothing, finder.phase)
        assertNull(finder.box)

        // Another look starts the radio over, and its box comes on show.
        finder.lookAgain()
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        settle()
        assertEquals(2, radio.looks)
        radio.send(NearbySighting.Box(box))
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        // A box on show stays on show, however long it has been.
        patience.runOut()
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
    }

    @Test
    fun aBoxThatTurnsUpLateStillComesOnShow() = runTest {
        val radio = ScriptedRadio(link = EnrollmentTest.V3)
        val patience = Patience()
        val finder = finder(radio, patience, joinLook = null)
        finder.look()
        patience.runOut()
        settle()
        assertEquals(NearbyFinder.Phase.Nothing, finder.phase)
        // Nobody asked again: the radio was listening all along.
        radio.send(NearbySighting.Box(box))
        settle()
        assertEquals(NearbyFinder.Phase.Found(box), finder.phase)
        assertEquals(1, radio.looks)
        // It leaves, and the look that follows runs out as the first did.
        radio.send(NearbySighting.Gone("radio-1"))
        settle()
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        patience.runOut()
        settle()
        assertEquals(NearbyFinder.Phase.Nothing, finder.phase)
    }

    @Test
    fun bluetoothThatCannotLookIsNotABoxNotFound() = runTest {
        val radio = ScriptedRadio(link = EnrollmentTest.V3)
        val patience = Patience()
        val finder = finder(radio, patience, joinLook = null)
        finder.look()
        radio.send(NearbySighting.Unavailable(NearbyTrouble.OFF))
        settle()
        assertEquals(NearbyTrouble.OFF, finder.trouble)
        patience.runOut()
        settle()
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        assertEquals(NearbyTrouble.OFF, finder.trouble)

        // Switched back on: the sentence goes and the look starts over.
        patience.reset()
        radio.send(NearbySighting.Available)
        settle()
        assertNull(finder.trouble)
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        patience.runOut()
        settle()
        assertEquals(NearbyFinder.Phase.Nothing, finder.phase)
    }

    /** Android's own: the finder's own waits run on the scheduler's clock, and a join ends by that clock too. */
    @Test
    fun itsOwnPatienceAndTheJoinsEndRunOnTheSchedulersClock() = runTest {
        val clock = ManualScheduler()
        val radio = ScriptedRadio()
        radio.says(offline())
        val finder = NearbyFinder(radio, backgroundScope, clock)
        finder.look()
        settle()
        clock.advance(NearbyFinder.PATIENCE_MS - 1)
        settle()
        assertEquals(NearbyFinder.Phase.Looking, finder.phase)
        clock.advance(1.0)
        settle()
        assertEquals(NearbyFinder.Phase.Nothing, finder.phase)

        radio.send(NearbySighting.Box(box))
        settle()
        finder.ready()
        val waiting = task { finder.cable() }
        settle()
        assertEquals(NearbyFinder.Phase.Joining(box), finder.phase)
        // Three minutes on, however few reads were made, the wait is over.
        clock.advance(NearbyFinder.CABLE_WAIT_MS + NearbyFinder.JOIN_LOOK_MS)
        settle()
        assertFalse(waiting.value)
        assertEquals(NetworkTrouble.NO_CABLE, finder.networkTrouble)
    }
}

/** A radio that says what a test tells it to and answers as a box would. */
class ScriptedRadio(
    private val link: String? = null,
    private val reply: ByteArray? = null,
    private val failure: NearbyTrouble? = null,
    /** Android's own: a phone that shares no Wi-Fi at all. */
    override val sharesWifi: Boolean = true,
) : NearbyRadio {
    private var sink: SendChannel<NearbySighting>? = null
    private val waiting = mutableListOf<NearbySighting>()
    private val askedIds = mutableListOf<String>()

    /** How many times the radio was asked to look. */
    var looks = 0
        private set

    /**
     * What the box says of itself, read after read: the last one stays.
     * None said: new and online.
     */
    private var infos = mutableListOf<NearbyWire.Info>()
    private val given = mutableListOf<ByteArray>()
    private var shares = mutableListOf<WifiShare>()
    private var queued = mutableListOf<ByteArray>()
    private var shareWaitMs: Long? = null
    private var askWaitMs: Long? = null
    private var asking = 0
    private val readsThen = mutableListOf<Int>()

    var sharesAsked = 0
        private set
    var reads = 0
        private set

    /** Two asks were on their way to the box at once, which it refuses. */
    var asksCrossed = false
        private set

    /** How many times the box had been read when it was given each network. */
    val readsWhenGiven: List<Int> get() = readsThen.toList()
    val networks: List<ByteArray> get() = given.toList()
    val asked: List<String> get() = askedIds.toList()

    /** The box answers these asks first, one an ask, then as it was made to. */
    fun answers(vararg replies: ByteArray) {
        queued = replies.toMutableList()
    }

    /** The box says these, one a read. */
    fun says(vararg said: NearbyWire.Info) {
        infos = said.toMutableList()
    }

    /** The system takes this long to answer a share, as it does after the owner's yes. */
    fun sharesAfter(ms: Long) {
        shareWaitMs = ms
    }

    /** The system answers these, one a share. */
    fun shares(vararg answers: WifiShare) {
        shares = answers.toMutableList()
    }

    /** The box takes this long to answer an ask. */
    fun asksAfter(ms: Long) {
        askWaitMs = ms
    }

    /** A box told nothing says it is new and online. */
    override suspend fun info(box: NearbyBox): NearbyWire.Info {
        reads += 1
        val first = infos.firstOrNull() ?: return NearbyWire.Info(name = box.name, state = "new", online = true)
        if (infos.size > 1) infos.removeAt(0)
        return first
    }

    override suspend fun give(box: NearbyBox, network: ByteArray) {
        given += network
        readsThen += reads
    }

    /** Android's own: what the owner answers when the phone asks to pair, once it is let through. */
    var pairs: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    var securesAsked = 0
        private set

    override suspend fun secure(box: NearbyBox): Boolean {
        securesAsked += 1
        return pairs?.await() ?: true
    }

    override suspend fun shareWifi(box: NearbyBox): WifiShare {
        shareWaitMs?.let { delay(it) }
        sharesAsked += 1
        return if (shares.isEmpty()) WifiShare.SHARED else shares.removeAt(0)
    }

    fun send(sighting: NearbySighting) {
        val sink = sink
        if (sink != null) sink.trySend(sighting) else waiting += sighting
    }

    override fun sightings(): Flow<NearbySighting> = channelFlow {
        looks += 1
        waiting.forEach { send(it) }
        waiting.clear()
        sink = channel
        awaitClose { if (sink === channel) sink = null }
    }.buffer(Channel.UNLIMITED)

    override suspend fun ask(box: NearbyBox, request: ByteArray): ByteArray {
        askedIds += box.id
        asking += 1
        if (asking > 1) asksCrossed = true
        try {
            askWaitMs?.let { delay(it) }
            if (queued.isNotEmpty()) return queued.removeAt(0)
            failure?.let { throw NearbyException(it) }
            reply?.let { return it }
            return NearbyWire.answer(request, link ?: "")
        } finally {
            asking -= 1
        }
    }
}

/**
 * A finder's patience, which a test ends by hand: each [runOut] lets one
 * look that is waiting, or the next one to wait, see that it found nothing.
 */
class Patience {
    private var tokens = Channel<Unit>(Channel.UNLIMITED)

    suspend fun wait() {
        tokens.receive()
    }

    fun runOut() {
        tokens.trySend(Unit)
    }

    /** Forgets a [runOut] no look took. */
    fun reset() {
        while (tokens.tryReceive().isSuccess) Unit
    }
}
