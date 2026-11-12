package energy.ftw.shared

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * From CarShareTests.swift, the tests of CloudKeys and CloudHome. The rest
 * of that file tests the car's cache record, the push buttons and the
 * watch's car page, which come with their own ports.
 */
class CarShareTest {
    private companion object {
        const val TESLA = "6f1d2a3b4c5d6e7f8091a2b3c4d5e6f7"
        const val ZOE = "0a1b2c3d4e5f60718293a4b5c6d7e8f9"
        val cars = listOf(CloudHome.Car("oT", TESLA, "Model Y"), CloudHome.Car("oZ", ZOE, "Zoe"))
    }

    /** At launch the buttons come from the row written last. */
    @Test
    fun theButtonsAtLaunchComeFromTheLastRow() {
        val dir = Files.createTempDirectory("carkeys-").toFile()
        try {
            val keys = CloudKeys(DirectoryFiles(dir))
            assertTrue(keys.lastCars().isEmpty())
            val key = byteArrayOf(4) + ByteArray(64) { 1 }
            keys.write(CloudHome("aaaaaaaaaaaaaaaaaaaaaaaaaa", "s1", key, cars = cars))
            assertEquals(cars, keys.lastCars())
            keys.write(CloudHome("bbbbbbbbbbbbbbbbbbbbbbbbbb", "s2", key))
            assertEquals(cars, keys.lastCars())
        } finally {
            dir.deleteRecursively()
        }
    }

    /** A record an older build left, before cars, still reads. (Swift also reads an old car record here; that comes with the cache.) */
    @Test
    fun aRecordFromBeforeCarsStillReads() {
        val home = CloudHome.decode(CloudHome.encode(CloudHome("h", "s1", ByteArray(0))))
        assertNull(home?.cars)
        assertEquals(CloudHome("h", "s1", ByteArray(0)), home)
    }
}
