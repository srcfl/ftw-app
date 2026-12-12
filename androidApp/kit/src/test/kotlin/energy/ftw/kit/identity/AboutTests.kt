package energy.ftw.kit.identity

import energy.ftw.kit.VectorFiles
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.InlineMarkdown
import energy.ftw.kit.store.MemoryStore
import energy.ftw.shared.Words.Language
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The repository's files, read in place: Gradle passes the root. */
object RepoFiles {
    private val root: File by lazy {
        File(checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" })
    }

    fun read(path: String): String = File(root, path).readText()

    /** The Kotlin files in a folder of the repository, as paths from its root. */
    fun list(folder: String): List<String> =
        File(root, folder).listFiles().orEmpty().map { it.name }.filter { it.endsWith(".kt") }.sorted().map { "$folder/$it" }
}

/**
 * Source & licenses and removing this phone: what the license asks the app
 * to offer, and the words it uses to offer it. The twin of AboutTests.swift.
 *
 * Not ported: `thereIsNoThirdPartyCode`, which holds the iPhone's "None.
 * FTW uses only Apple's own frameworks." Android carries AndroidX, Compose
 * and Kotlin's libraries, and its screen names them instead.
 */
class AboutTests {
    // The build's source

    @Test
    fun aCleanCommitPinsBothLinks() {
        val source = BuildSource("0.1.0", "7", SHA + "\n")
        assertEquals(BuildSource.Revision.Commit(SHA), source.revision)
        assertEquals("https://github.com/srcfl/ftw-app/tree/$SHA", source.sourceURL)
        assertEquals("https://github.com/srcfl/ftw-app/blob/$SHA/LICENSE", source.licenseURL)
        assertEquals("https://github.com/srcfl/ftw-app/blob/$SHA/", source.documentBaseURL)
        assertEquals("0.1.0 (7)", source.versionText)
        assertEquals("5a14ff0", source.revisionText)
        assertNull(source.localNote)
    }

    @Test
    fun uncommittedChangesAreALocalBuildOnTheirBase() {
        val source = BuildSource("0.1.0", "1", "$SHA-dirty")
        assertEquals(BuildSource.Revision.Local(SHA), source.revision)
        assertTrue(source.isLocal)
        assertEquals(Origin.SOURCE_URL, source.sourceURL)
        assertEquals("https://github.com/srcfl/ftw-app/blob/main/LICENSE", source.licenseURL)
        AppWords.withLanguage(Language.EN) {
            assertEquals("Local build", source.revisionText)
            assertTrue(source.localNote?.contains("5a14ff0") == true)
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Lokalt bygge", source.revisionText)
        }
    }

    /**
     * Only 40 lower-case hex digits name a commit. Anything else, including
     * nothing at all, links to the repository and says so.
     */
    @Test
    fun anythingElseIsALocalBuild() {
        for (recorded in listOf(null, "", "dev", "5a14ff0", SHA.uppercase(), SHA + "0", "g" + SHA.drop(1), "-dirty")) {
            val source = BuildSource("0.1.0", "1", recorded)
            assertEquals(BuildSource.Revision.Local(null), source.revision, "$recorded")
            assertNotNull(source.localNote)
        }
    }

    /**
     * A store review asks for the privacy policy inside the app. The pages
     * are srcfl/ftw-web's, in English and Swedish.
     */
    @Test
    fun privacyAndSupportFollowTheLanguage() {
        assertEquals("https://ftw.energy/privacy", Origin.privacyURL(Language.EN))
        assertEquals("https://ftw.energy/sv/privacy", Origin.privacyURL(Language.SV))
        assertEquals("https://ftw.energy/support", Origin.supportURL(Language.EN))
        assertEquals("https://ftw.energy/sv/support", Origin.supportURL(Language.SV))
        AppWords.withLanguage(Language.SV) {
            assertEquals(Origin.privacyURL(Language.SV), Origin.privacyURL())
        }
    }

    /**
     * The pairing line opens the section of the privacy page that names
     * the FTW Cloud terms, on ftw.energy, in the app's language.
     */
    @Test
    fun thePairingLineOpensTheTerms() {
        assertEquals("https://ftw.energy/privacy#statistics", Origin.termsURL(Language.EN))
        assertEquals("https://ftw.energy/sv/privacy#statistics", Origin.termsURL(Language.SV))
        AppWords.withLanguage(Language.SV) {
            assertEquals(Origin.termsURL(Language.SV), Origin.termsURL())
        }
    }

    /** Someone with the app and no FTW gets the one page on how to start. */
    @Test
    fun noFTWYetHasItsPage() {
        assertEquals("https://ftw.energy/start", Origin.START_URL)
    }

    /** Not in Swift, which pins the RP ID in AGENTS.md: changing it strands every passkey. */
    @Test
    fun theRelyingPartyIsTheAppSubdomain() {
        assertEquals("app.ftw.energy", Origin.RP_ID)
        assertEquals(Origin.APP_HOST, Enrollment.HOST)
    }

    // The license files

    /**
     * Joining lines must never change the text: every word of every file,
     * in order, and nothing else.
     */
    @Test
    fun reflowKeepsEveryWord() {
        for (document in LicenseText.Document.entries) {
            val text = RepoFiles.read(document.rawValue)
            val blocks = LicenseText.blocks(text, document.isMarkdown)
            val original = text.split(Regex("\r\n|[\n\r]"))
                .filter { it.isNotEmpty() }
                .map { it.trim { c -> c == ' ' || c == '\t' } }
                .filter { !LicenseText.isRule(it) }
                .map { if (document.isMarkdown) it.replace(Regex("^#{1,6} "), "") else it }
                .flatMap { it.split(Regex("\\s+")).filter(String::isNotEmpty) }
            val shown = blocks.flatMap { it.text.split(Regex("\\s+")).filter(String::isNotEmpty) }
            assertEquals(original, shown, document.rawValue)
            assertTrue(blocks.isNotEmpty())
        }
    }

    @Test
    fun theLicenseIsTheAgplWithBothPermissions() {
        val text = RepoFiles.read("LICENSE")
        val blocks = LicenseText.blocks(text, markdown = false)
        assertEquals("FTW native apps\nCopyright 2026 Sourceful Labs AB and contributors.", blocks.first().text)
        assertTrue(blocks.any { it.kind == LicenseText.Block.Kind.Heading(1) && it.text == "GNU AFFERO GENERAL PUBLIC LICENSE\nVersion 3, 19 November 2007" })
        assertTrue("FTW app store distribution permission" in text)
        assertTrue("FTW Energyplan combination permission" in text)
        assertEquals("https://github.com/srcfl/ftw-app", Origin.SOURCE_URL)
    }

    @Test
    fun licensingMarkdownHasItsHeadings() {
        val blocks = LicenseText.blocks(RepoFiles.read("LICENSING.md"), markdown = true)
        assertEquals(LicenseText.Block(0, LicenseText.Block.Kind.Heading(1), "FTW native apps licensing"), blocks.first())
        assertTrue(blocks.any { it.kind == LicenseText.Block.Kind.Heading(2) && it.text == "Source for a distributed version" })
        assertFalse(blocks.any { it.text.startsWith("#") })
    }

    @Test
    fun relativeLinksOpenTheFileAtTheBuildsCommit() {
        val source = BuildSource("0.1.0", "1", SHA)
        val text = LicenseText.inline(
            "See [LICENSE](LICENSE) and [the vision](https://github.com/srcfl/ftw/blob/master/VISION.md).",
            source.documentBaseURL,
        )
        val links = text.mapNotNull { it.link }
        assertEquals(
            listOf(
                "https://github.com/srcfl/ftw-app/blob/$SHA/LICENSE",
                "https://github.com/srcfl/ftw/blob/master/VISION.md",
            ),
            links,
        )
        assertEquals("See LICENSE and the vision.", InlineMarkdown.plain(text))
    }

    @Test
    fun listsAndShortLinesKeepTheirBreaks() {
        val text = """
            All other conditions of the GNU AGPL remain in force. In particular:

            - Offer the Corresponding Source of the exact version you convey, under the
              GNU AGPL and at no charge, outside the service and free of its terms.
            - Make the license text and that source offer reachable from within the
              program.
        """.trimIndent()
        val blocks = LicenseText.blocks(text, markdown = false)
        assertEquals(2, blocks.size)
        assertEquals(
            "- Offer the Corresponding Source of the exact version you convey, under the GNU AGPL and at no charge, outside the service and free of its terms.\n" +
                "- Make the license text and that source offer reachable from within the program.",
            blocks[1].text,
        )
    }

    // Removing this phone

    @Test
    fun theBoxNamesThePhoneByItsKey() {
        val vectors = VectorFiles.identity
        val name = PhoneRemoval.nameOnBox(vectors.enrollment.deviceIdOnBox)
        assertEquals("Phone ${vectors.enrollment.deviceIdOnBox}", name)
        AppWords.withLanguage(Language.EN) {
            assertEquals("Choose Remove next to Phone abcd1234.", PhoneRemoval.boxSteps("abcd1234").last())
        }
        AppWords.withLanguage(Language.SV) {
            assertEquals("Välj Remove bredvid Phone abcd1234.", PhoneRemoval.boxSteps("abcd1234").last())
        }
    }

    @Test
    fun theNameOnTheBoxIsTheVaultsOwn() {
        val vault = Vault(MemoryStore())
        assertNull(vault.deviceIDOnBox)
        vault.deviceKey(vault.localWrappingKey())
        val id = assertNotNull(vault.deviceIDOnBox)
        assertEquals(Vault.BOX_DEVICE_ID_CHARS, id.length)
        assertTrue(PhoneRemoval.nameOnBox(id).endsWith(id))
    }

    // Words

    /**
     * Help goes to ftw.energy, never to an invite or a vendor's page:
     * ftw.energy/discord redirects to the current invite, so a new invite
     * needs no new app. Swedish opens the Swedish channel.
     */
    @Test
    fun helpLinksStayOnFtwEnergy() {
        assertEquals("https://ftw.energy/start#assistant", Origin.assistantURL(Language.EN))
        assertEquals("https://ftw.energy/sv/start#assistant", Origin.assistantURL(Language.SV))
        assertEquals("https://ftw.energy/discord", Origin.discordURL(Language.EN))
        assertEquals("https://ftw.energy/sv/discord", Origin.discordURL(Language.SV))
        AppWords.withLanguage(Language.SV) {
            assertEquals(Origin.discordURL(Language.SV), Origin.discordURL())
        }
    }

    /**
     * Help says the same in both apps: each of its sentences has the
     * iPhone's Swedish, read from appleApp's `AboutWords.swift` in place.
     */
    @Test
    fun helpSaysWhatTheIPhoneSays() {
        val swift = RepoFiles.read("appleApp/FTWKit/Sources/FTWKit/Identity/AboutWords.swift")
        val help = listOf("Help", "Ask your assistant first", "Ask the community on Discord", "Start here for setup, device connections, settings and troubleshooting.")
        for (english in help) {
            val entry = Regex("""^\s*"${Regex.escape(english)}":\s*"((?:[^"\\]|\\.)*)",\s*$""", RegexOption.MULTILINE).find(swift)
            assertNotNull(entry, "the iPhone has no \"$english\"")
            assertEquals(entry.groupValues[1], AboutWords.sv[english], english)
        }
    }

    /**
     * Every sentence the About screens hand to `AboutWords` has a Swedish
     * entry. Read from the source, so a new sentence cannot slip through.
     */
    @Test
    fun everySentenceHasSwedish() {
        val files = listOf(
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/identity/BuildSource.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/identity/LicenseText.kt",
            "androidApp/kit/src/main/kotlin/energy/ftw/kit/identity/PhoneRemoval.kt",
        ) + RepoFiles.list("androidApp/app/src/main/kotlin/energy/ftw/app/about")
        val pattern = Regex("""AboutWords\.(?:text|format)\(\s*"((?:[^"\\]|\\.)*)"""")
        var seen = 0
        for (file in files) {
            for (match in pattern.findAll(RepoFiles.read(file))) {
                val english = match.groupValues[1].replace("\\\"", "\"").replace("\\$", "$")
                seen += 1
                assertNotNull(AboutWords.sv[english], "no Swedish for \"$english\" in $file")
            }
        }
        assertTrue(seen > 20, "$seen sentences")
        for ((english, swedish) in AboutWords.sv) {
            assertTrue(swedish.isNotEmpty())
            assertEquals(english.split("%@").size, swedish.split("%@").size, english)
        }
    }

    private companion object {
        const val SHA = "5a14ff0960d99fa0ca982c82fb2b7c1d5e213d25"
    }
}
