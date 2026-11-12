package energy.ftw.shared

import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The twin of PushStoreTests.swift, test for test: what the app leaves for
 * the push check, and what the push check remembers between pushes. A
 * temporary directory stands in for the App Group, as on iPhone.
 */
class PushStoreTest {
    private companion object {
        const val HOME = "fjzyr67buzpyncqmjliwgezvde"
        val key = byteArrayOf(4) + ByteArray(64) { 0x11 }

        fun event(home: String = HOME, boot: Int = 0xb0, seq: ULong): PushAlert =
            PushAlert(PushAlert.Verdict.EVENT, home, kind = PushKind.CHARGING_CONNECTED, boot = ByteArray(16) { boot.toByte() }, seq = seq, atMs = 1)
    }

    private val dir: File = Files.createTempDirectory("ftw-push-").toFile()

    @AfterTest
    fun clean() {
        dir.deleteRecursively()
    }

    // CloudKeys

    @Test
    fun aHomeReadsBackAsWritten() {
        val keys = CloudKeys(DirectoryFiles(dir))
        val row = CloudHome(HOME, "site", key, loadpoints = mapOf("j3HZORNCWHs" to "garage"), sources = mapOf("DUYWWQmn-Xg" to "Easee"))
        keys.write(row)
        assertEquals(row, keys.read(HOME))
        assertTrue(key.contentEquals(keys.boxKey(HOME)))
        assertNull(keys.read("t3w5bfotxeygcjxjdhjaeo6pvq"))
        keys.remove(HOME)
        assertNull(keys.read(HOME))
    }

    /** The home id comes from a push. It never names a file outside the store, and a key that is not a point is refused at the door. */
    @Test
    fun onlyAHomeIDAndAPointAreKept() {
        val keys = CloudKeys(DirectoryFiles(dir))
        for (bad in listOf("../../etc/passwd", "FJZYR67BUZPYNCQMJLIWGEZVDE", "fjzyr67buzpyncqmjliwgezvd", "fjzyr67buzpyncqmjliwgezvd1", "")) {
            assertFalse(CloudKeys.isHomeID(bad), bad)
            assertFailsWith<CloudKeys.Refused> { keys.write(CloudHome(bad, "s", key)) }
            assertNull(keys.read(bad))
        }
        assertTrue(CloudKeys.isHomeID(HOME))
        assertFailsWith<CloudKeys.Refused> { keys.write(CloudHome(HOME, "s", key.copyOfRange(1, key.size))) }
        assertFailsWith<CloudKeys.Refused> { keys.write(CloudHome(HOME, "s", byteArrayOf(2) + key.copyOfRange(1, key.size))) }
    }

    /** The event's charger, through the box's table. A home with one charger needs no name for it; an unknown name is not guessed. */
    @Test
    fun theChargerAnEventMeans() {
        val one = CloudHome(HOME, "s", key, loadpoints = mapOf("j3HZORNCWHs" to "garage"))
        assertEquals("garage", one.loadpointID("j3HZORNCWHs"))
        assertEquals("garage", one.loadpointID(null))
        assertNull(one.loadpointID("unknown"))
        val two = CloudHome(HOME, "s", key, loadpoints = mapOf("a" to "garage", "b" to "street"))
        assertNull(two.loadpointID(null))
        assertEquals("street", two.loadpointID("b"))
        assertNull(CloudHome(HOME, "s", key).loadpointID(null))
    }

    // PushSeen

    @Test
    fun anEventIsShownOnce() {
        val seen = PushSeen(DirectoryFiles(dir))
        assertTrue(seen.accept(event(seq = 9u), 1.0))
        assertFalse(seen.accept(event(seq = 9u), 2.0))
        // A notice numbered before an event shown, and late: shown once.
        assertTrue(seen.accept(event(seq = 8u), 3.0))
        assertFalse(seen.accept(event(seq = 8u), 3.0))
        assertTrue(seen.accept(event(seq = 10u), 4.0))
        // A restart counts again; another home counts on its own.
        assertTrue(seen.accept(event(boot = 0xc0, seq = 1u), 5.0))
        assertTrue(seen.accept(event(home = "t3w5bfotxeygcjxjdhjaeo6pvq", seq = 9u), 6.0))
        // Remembered across processes: a fresh reader of the same file.
        assertFalse(PushSeen(DirectoryFiles(dir), seen.name).accept(event(seq = 10u), 7.0))
        // Only events carry a number.
        assertTrue(seen.accept(PushAlert(PushAlert.Verdict.UNREACHABLE, HOME), 8.0))
        assertTrue(seen.accept(PushAlert(PushAlert.Verdict.UNREACHABLE, HOME), 9.0))
        assertTrue(seen.accept(PushAlert(PushAlert.Verdict.GENERIC, HOME), 10.0))
    }

    /** Past `recent` numbers the oldest fall below the floor, which counts as shown; a file from before the list keeps its highest as the floor. */
    @Test
    fun theNumbersKeptAreBounded() {
        val files = DirectoryFiles(dir)
        val seen = PushSeen(files)
        for (seq in 1uL..(PushSeen.RECENT + 1).toULong()) {
            assertTrue(seen.accept(event(seq = seq * 2u), seq.toDouble()))
        }
        val entry = assertNotNull(seen.load().firstOrNull())
        assertTrue(entry.shown?.size == PushSeen.RECENT && entry.seq == 2uL)
        assertFalse(seen.accept(event(seq = 1u), 100.0))
        assertTrue(seen.accept(event(seq = 5u), 101.0))

        val legacy = PushSeen(files, "legacy")
        val boot = Base64.getEncoder().encodeToString(assertNotNull(event(seq = 1u).boot))
        files.write("legacy", """[{"home":"$HOME","boot":"$boot","seq":9,"atMs":1}]""".encodeToByteArray())
        assertFalse(legacy.accept(event(seq = 8u), 2.0))
        assertTrue(legacy.accept(event(seq = 10u), 3.0))
    }

    @Test
    fun theFileStaysSmall() {
        val seen = PushSeen(DirectoryFiles(dir))
        for (boot in 0 until PushSeen.LIMIT + 8) {
            assertTrue(seen.accept(event(boot = boot, seq = 1u), boot.toDouble()))
        }
        val kept = seen.load()
        assertEquals(PushSeen.LIMIT, kept.size)
        // The oldest went first.
        assertFalse(kept.any { it.boot.contentEquals(ByteArray(16)) })
        assertTrue(kept.any { it.boot.contentEquals(ByteArray(16) { (PushSeen.LIMIT + 7).toByte() }) })
    }
}
