package energy.ftw.shared

import energy.ftw.shared.charts.DialWord
import energy.ftw.shared.charts.PriceWord
import energy.ftw.shared.watch.WatchWord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Each Swedish table in `:shared` is the iPhone's `.strings` file, read in
 * place: Kotlin keeps a copy because it has no bundle, and this test fails
 * the moment the two part. The iPhone's own tests check that each word has
 * Swedish; the ports of those (`everyWordHasSwedish` and the rest) say the
 * same here.
 */
class WordTablesTest {
    @Test
    fun theDefaultTableIsLocalizable() = assertEquals(StringsTables.sv("Localizable"), Words.sv)

    @Test
    fun thePlanTableIsPlan() = assertEquals(StringsTables.sv("Plan"), PlanWord.sv)

    @Test
    fun thePriceTableIsPrice() = assertEquals(StringsTables.sv("Price"), PriceWord.sv)

    @Test
    fun theDialTableIsDial() = assertEquals(StringsTables.sv("Dial"), DialWord.sv)

    @Test
    fun theGridTableIsGrid() = assertEquals(StringsTables.sv("Grid"), GridWord.sv)

    /** Only the words `PlanDial.what` reads are ported; each is the file's. */
    @Test
    fun theWatchSliceIsWatch() {
        val file = StringsTables.sv("Watch")
        for ((en, sv) in WatchWord.sv) assertEquals(file[en], sv, en)
        for (w in WatchWord.entries) assertNotNull(WatchWord.sv[w.raw], w.raw)
    }

    /** The words that read the default table, as on iPhone, each have their Swedish there. */
    @Test
    fun theWordsOfTheDefaultTableAreInIt() {
        for (w in GlanceWord.entries) assertNotNull(Words.sv[w.raw], w.raw)
        for (w in ChargeNowWord.entries) assertNotNull(Words.sv[w.raw], w.raw)
    }
}
