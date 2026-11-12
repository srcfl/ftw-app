package energy.ftw.shared

import energy.ftw.shared.Words.Language
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The Swedish side of the words, which the iPhone's tests leave to the
 * strings file. New on Android: the table lives in code here, so a test
 * holds it.
 */
class WordsTests {
    @Test
    fun aSwedishPhoneWritesADecimalComma() {
        Words.withLanguage(Language.SV) {
            assertEquals("7,5 kW", PowerFormat.scale(7_500.0))
            assertEquals("65,5", Words.decimal("65.5"))
        }
        Words.withLanguage(Language.EN) {
            assertEquals("7.5 kW", PowerFormat.scale(7_500.0))
        }
    }

    @Test
    fun anAgeInSwedish() {
        Words.withLanguage(Language.SV) {
            assertEquals("nyss", PowerFormat.age(0.0))
            assertEquals("för 30 s sedan", PowerFormat.age(30_000.0))
            assertEquals("för 1 min sedan", PowerFormat.age(90_000.0))
            assertEquals("för 2 d sedan", PowerFormat.age(2 * 86_400_000.0))
            assertEquals("okänt", PowerFormat.age(null))
        }
    }

    @Test
    fun theBandInSwedish() {
        Words.withLanguage(Language.SV) {
            val band = Freshness.band(
                carrier = CarrierKind.CACHE, transport = CarrierKind.NONE, srcState = SourceState.STALE, ageMs = 120_000.0,
                phase = SessionPhase.FAILED, waitMs = 25_000.0, bootPct = null, noCarrier = false, lastReading = "14:02",
            )
            assertEquals("Når inte din box · senaste mätvärde 14:02", band.message)
            assertEquals("för 2 min sedan", band.age)
        }
    }

    /** A pinned language holds only inside its block, then the phone's comes back. */
    @Test
    fun aPinnedLanguageEndsWithItsBlock() {
        val before = Words.language
        Words.withLanguage(if (before == Language.SV) Language.EN else Language.SV) {
            assertEquals(if (before == Language.SV) Language.EN else Language.SV, Words.language)
        }
        assertEquals(before, Words.language)
        assertEquals(Language.SV, Language.of(Locale.forLanguageTag("sv-SE")))
        assertEquals(Language.EN, Language.of(Locale.forLanguageTag("de-DE")))
    }

    /** Half away from zero, as on iPhone, where Kotlin's own round goes to even. */
    @Test
    fun figuresRoundHalfAwayFromZero() {
        assertEquals("3", PowerFormat.soc(25.0))
        assertEquals("-3", PowerFormat.soc(-25.0))
        assertEquals("3", PowerFormat.parts(2.5).text)
        assertEquals("0.3", PowerFormat.fixed(0.25, 1))
    }
}
