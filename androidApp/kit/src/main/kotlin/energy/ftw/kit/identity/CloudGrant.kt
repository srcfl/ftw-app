package energy.ftw.kit.identity

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.state.BoxApiError
import energy.ftw.kit.state.SiteModel
import energy.ftw.kit.state.callBox
import energy.ftw.kit.state.runToEnd
import energy.ftw.kit.store.Defaults
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The current FTW Cloud terms. Statistics are part of Cloud; the box owns
 * the accepted version. A local-only statistics choice lives on the box UI.
 *
 * Each call to the box runs to its end in the site's scope, the owner's,
 * as a Swift `Task` does, so a screen that closes mid-call leaves the
 * consent settled. [defaults] keep the answers on this phone.
 */
public class CloudConsent(private val defaults: Defaults) {
    public class BoxState(json: JsonElement) {
        public val state: String = json["state"]?.string ?: "off"
        public val stats: Boolean = json["statisticsPolicy"]?.string == STATS_POLICY && json["statisticsActive"]?.bool == true
        public val termsAccepted: Boolean = json["cloudPolicy"]?.string == POLICY && json["cloudTermsAccepted"]?.bool == true
        public val connected: Boolean = json["connected"]?.bool ?: false
        public val erasedAtMs: Double? = json["purgedAtMs"]?.number?.takeIf { it > 0 }
        public val on: Boolean get() = state == "on"
        public val erasing: Boolean get() = state == "revoking"

        override fun equals(other: Any?): Boolean = other is BoxState && state == other.state && stats == other.stats &&
            termsAccepted == other.termsAccepted && connected == other.connected && erasedAtMs == other.erasedAtMs

        override fun hashCode(): Int = listOf(state, stats, termsAccepted, connected, erasedAtMs).hashCode()
    }

    public enum class Audience { OWNER, OWNER_LATER, VIEWER, UNKNOWN }

    public var answered: Boolean by mutableStateOf(defaults.string(Keys.ANSWERED) == POLICY)
        private set
    public var acceptedHome: String? by mutableStateOf(null)
        private set
    public var box: BoxState? by mutableStateOf(null)
        private set
    public var working: Boolean by mutableStateOf(false)
        private set
    public var help: String? by mutableStateOf(null)
        private set
    public var statisticsReady: Boolean by mutableStateOf(false)
        private set
    public var policyAvailable: Boolean by mutableStateOf(false)
        private set

    public fun shouldAsk(site: SiteModel?): Boolean {
        val id = site?.siteId ?: return false
        if (site.isDemo) return false
        // Read again: pairing may have answered since this was made.
        val answered = answered || defaults.string(Keys.ANSWERED) == POLICY
        val accepted = acceptedHome == id || defaults.string(Keys.asked(id)) == POLICY
        return !answered || !accepted || defaults.string(Keys.pending(id)) == POLICY
    }

    /**
     * The person accepts the current terms, and is let in at once. An
     * owner's box gets the grant now if it can take it, or else when it
     * next can: a box that has not answered, is too old or did not save it
     * never holds the app shut (Fredrik, 23 Nov 2026: a tester could not
     * get past a grey button). A viewer accepts for this phone alone; only
     * an owner can grant the home's scope.
     */
    public suspend fun accept(site: SiteModel?): Boolean {
        site ?: return false
        return site.scope.runToEnd { accepting(site) }
    }

    private suspend fun accepting(site: SiteModel): Boolean {
        record(site)
        if (audience(site) == Audience.VIEWER) return true
        site.siteId?.let { defaults.set(Keys.grant(it), POLICY) }
        grant(site, takeBoxAnswer = false)
        return true
    }

    /**
     * Give the box the grant this phone owes it, if the box can take it
     * now; a box that already runs Cloud on these terms needs none.
     */
    private suspend fun grantIfDue(site: SiteModel) {
        val id = site.siteId ?: return
        if (defaults.string(Keys.grant(id)) != POLICY) return
        grant(site, takeBoxAnswer = true)
    }

    /** The grant is kept as owed until the box takes it; a viewer owes none. */
    private suspend fun grant(site: SiteModel, takeBoxAnswer: Boolean) {
        val id = site.siteId
        when (audience(site)) {
            Audience.VIEWER -> id?.let { defaults.remove(Keys.grant(it)) }
            Audience.OWNER_LATER, Audience.UNKNOWN -> return
            Audience.OWNER -> {
                var given = false
                if (takeBoxAnswer) given = adopting(site)
                if (!given) given = turningOn(site)
                if (given) id?.let { defaults.remove(Keys.grant(it)) }
            }
        }
    }

    /**
     * The owner accepted the current terms on the box's own page, and the
     * box runs FTW Cloud with them: that is this phone's answer too, so
     * the owner is never asked twice. Reads only; it never grants.
     */
    public suspend fun adoptBoxAcceptance(site: SiteModel): Boolean = site.scope.runToEnd { adopting(site) }

    private suspend fun adopting(site: SiteModel): Boolean {
        if (audience(site) != Audience.OWNER) return false
        refreshing(site)
        val box = box ?: return false
        if (!box.on || !box.termsAccepted) return false
        record(site)
        return true
    }

    private fun record(site: SiteModel) {
        site.siteId?.let { id ->
            defaults.set(Keys.asked(id), POLICY)
            defaults.remove(Keys.pending(id))
        }
        defaults.set(Keys.ANSWERED, POLICY)
        acceptedHome = site.siteId
        answered = true
    }

    public fun review() {
        defaults.remove(Keys.ANSWERED)
        answered = false
    }

    /**
     * Reading terms never reconnects. Only the explicit accept action saves
     * this per-home intent; fresh box policy is checked after reconnecting.
     */
    public fun prepareReconnect(id: String) {
        defaults.set(Keys.pending(id), POLICY)
    }

    public fun cancelReconnect(id: String) {
        defaults.remove(Keys.pending(id))
    }

    public suspend fun finishPendingAcceptance(site: SiteModel) {
        val id = site.siteId ?: return
        if (!site.heardFromBox || working) return
        if (defaults.string(Keys.pending(id)) != POLICY) return site.scope.runToEnd { grantIfDue(site) }
        working = true
        try {
            accept(site)
        } finally {
            working = false
        }
    }

    public suspend fun refresh(site: SiteModel) {
        site.scope.runToEnd { refreshing(site) }
    }

    private suspend fun refreshing(site: SiteModel) {
        if (!site.canConfigure) return
        try {
            box = site.callBox(ApiMethod.GET, "/api/cloud")?.let(::BoxState)
            refreshingPolicy(site)
            help = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: BoxApiError) {
            help = e.help
        } catch (_: Exception) {
            help = CloudWords.text("The choice could not be saved. Check the box status before trying again.")
        }
    }

    public suspend fun turnOn(site: SiteModel): Boolean = site.scope.runToEnd { turningOn(site) }

    private suspend fun turningOn(site: SiteModel): Boolean {
        if (!site.canConfigure) return false
        refreshingPolicy(site)
        if (!policyAvailable) {
            help = CloudWords.text("Update your box before accepting the new Cloud terms.")
            return false
        }
        return act {
            val body = JsonObject(mapOf("scopes" to JsonArray(Contract.CLOUD_SCOPES.map(::JsonPrimitive)), "policy" to JsonPrimitive(POLICY)))
            box = site.callBox(ApiMethod.POST, "/api/cloud/grant", body = body)?.let(::BoxState)
            site.siteId?.let { defaults.set(Keys.asked(it), POLICY) }
        }
    }

    /**
     * This ends all Cloud functions, rather than opting out of statistics.
     * A remote connection can close before its deletion receipt arrives;
     * the local box remains the place to verify that receipt.
     */
    public suspend fun turnOff(site: SiteModel): Boolean = site.scope.runToEnd {
        site.siteId?.let { defaults.set(Keys.asked(it), POLICY) }
        act { box = site.callBox(ApiMethod.DELETE, "/api/cloud")?.let(::BoxState) }
    }

    /**
     * Turning FTW Cloud off and [then] what follows on this phone (the app
     * model's `pauseCloud`), as one piece of work in the site's scope. The
     * iPhone runs the two in one unstructured `Task`, which no screen can
     * cancel; here a screen that goes between the box's answer and the
     * pause, by a rotation, the back gesture or another tab, leaves the
     * phone paused all the same. Android's own.
     */
    public suspend fun turnOff(site: SiteModel, then: () -> Unit): Boolean = site.scope.runToEnd {
        val off = turnOff(site)
        if (off) then()
        off
    }

    public suspend fun refreshStatisticsPolicy(site: SiteModel) {
        site.scope.runToEnd { refreshingPolicy(site) }
    }

    private suspend fun refreshingPolicy(site: SiteModel) {
        if (!site.canConfigure) {
            policyAvailable = false
            statisticsReady = false
            return
        }
        try {
            val p = site.callBox(ApiMethod.GET, "/api/cloud/stats-policy")
            policyAvailable = p?.get("policy")?.string == STATS_POLICY && p?.get("cloud_policy")?.string == POLICY &&
                p?.get("cloud_includes_statistics")?.bool == true
            statisticsReady = policyAvailable && p?.get("available")?.bool == true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            policyAvailable = false
            statisticsReady = false
        }
    }

    private suspend fun act(work: suspend () -> Unit): Boolean {
        working = true
        try {
            work()
            help = null
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: BoxApiError) {
            help = e.help
        } catch (_: Exception) {
            help = CloudWords.text("The choice could not be saved. Check the box status before trying again.")
        } finally {
            working = false
        }
        return false
    }

    internal object Keys {
        const val ANSWERED: String = "FTWCloudConsent"

        fun asked(id: String): String = "FTWCloudAsked-$id"

        fun pending(id: String): String = "FTWCloudPending-$id"

        /** The grant this phone owes the box, after the person accepted. */
        fun grant(id: String): String = "FTWCloudGrant-$id"
    }

    public companion object {
        public const val POLICY: String = "ftw-cloud-2026-10-v3"
        public const val STATS_POLICY: String = "ftw-project-stats-2026-10-v3"
        public const val STATISTICS_DETAILS: String =
            "Recorded hourly energy, configured battery capacity, battery and charger power limits, and solar capacity help Sourceful improve FTW and publish group totals. Values are rounded to 10 Wh or W. No names, addresses or device ids."
        public const val STATISTICS_PRIVACY: String =
            "Sourceful links reports to your Cloud home for deletion. They are not anonymous and stay for 48 hours. Public values need at least 20 homes, with no home above 30% of a sum. Turning FTW Cloud off deletes unpublished reports when the box reaches Cloud; published totals remain."
        public const val STATISTICS_WAITING: String = "Your box sends no hourly reports yet."

        /**
         * Under the pairing buttons: pairing is how the terms are accepted
         * (Fredrik, 23 Nov 2026). A tap opens the privacy page.
         */
        public const val PAIRING_NOTE: String = "By pairing you accept the FTW Cloud terms."
        public const val INCLUDED: String =
            "Everyone using FTW Cloud contributes to project statistics. There is no separate statistics switch. If you do not want to contribute, use FTW locally without Cloud. Local users can choose to share statistics without enabling remote access."

        /**
         * Pairing a home accepts the current terms for it (Fredrik, 23 Nov
         * 2026: "if you pair, the terms come with it"). The box gets the
         * grant when this phone next reaches it as its owner
         * ([finishPendingAcceptance]).
         */
        public fun acceptByPairing(siteId: String, defaults: Defaults) {
            defaults.set(Keys.ANSWERED, POLICY)
            defaults.set(Keys.asked(siteId), POLICY)
            defaults.set(Keys.grant(siteId), POLICY)
        }

        public fun audience(site: SiteModel): Audience = when {
            !site.heardFromBox -> Audience.UNKNOWN
            !site.canConfigure -> Audience.VIEWER
            Contract.CAP_CLOUD_LINK in site.session.caps -> Audience.OWNER
            else -> Audience.OWNER_LATER
        }
    }
}

/**
 * The words of the consent screen and the FTW Cloud row in About, in
 * English or Swedish, with the language [AppWords] uses.
 */
public object CloudWords {
    public fun text(en: String): String = if (AppWords.language == Words.Language.SV) sv[en] ?: en else en

    /** Each `%@` in order, as on iPhone. */
    public fun format(en: String, vararg args: String): String {
        var out = text(en)
        for (a in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.replaceRange(at, at + 2, a)
        }
        return out
    }

    internal val sv: Map<String, String> = mapOf(
        "Demo: no reports leave this phone." to "Demo: inga rapporter lämnar telefonen.",
        CloudConsent.STATISTICS_DETAILS to
            "Dela registrerad timenergi, inställd batterikapacitet, effektgränser för batterier och laddare samt solkapacitet med Sourceful för att förbättra FTW och publicera gruppsummor. Värden avrundas till 10 Wh eller W. Inga namn, adresser eller enhets-id:n.",
        CloudConsent.STATISTICS_PRIVACY to
            "Sourceful kopplar rapporterna till ditt Cloud-hem för att kunna radera dem. De är inte anonyma och sparas i 48 timmar. Publika värden kräver minst 20 hem och att inget hem står för mer än 30 procent av summan. Stänger du av FTW Cloud raderas opublicerade rapporter när boxen når Cloud; publicerade gruppsummor finns kvar.",
        CloudConsent.PAIRING_NOTE to "Genom att para godkänner du villkoren för FTW Cloud.",
        CloudConsent.STATISTICS_WAITING to "Boxen skickar inga timrapporter än.",
        CloudConsent.INCLUDED to
            "Alla som använder FTW Cloud bidrar till projektstatistik. Det finns inget separat statistikval. Vill du inte bidra använder du FTW lokalt utan Cloud. Lokala användare kan välja att dela statistik utan att slå på fjärråtkomst.",
        "Accept Cloud terms" to "Godkänn Cloud-villkoren",
        "Homes" to "Hem",
        "Pair a home" to "Parkoppla ett hem",
        "Use the box locally" to "Använd boxen lokalt",
        "Statistics are included with FTW Cloud" to "Statistik ingår i FTW Cloud",
        "Update your box before accepting the new Cloud terms." to "Uppdatera boxen innan du godkänner de nya Cloud-villkoren.",
        "This phone has stopped using FTW Cloud. Your box keeps working locally." to "Den här telefonen har slutat använda FTW Cloud. Boxen fungerar vidare lokalt.",
        "Not saved. Your earlier choice stands. Try again." to "Inte sparat. Ditt tidigare val gäller. Försök igen.",
        "Review Cloud terms" to "Läs Cloud-villkoren",
        "Turning FTW Cloud off stops remote access for phones and assistants. The box keeps working locally. You may need to pair phones again later. Check the local box for the deletion receipt." to
            "Stänger du av FTW Cloud förlorar telefoner och assistenter sin fjärråtkomst. Boxen fungerar vidare lokalt. Du kan behöva parkoppla telefonerna igen senare. Boxens lokala sida visar kvittot på radering.",
        "Turn FTW Cloud off?" to "Stänga av FTW Cloud?",
        "Turn off" to "Stäng av",
        "Cancel" to "Avbryt",
        "Review the new statistics policy" to "Läs den nya statistikpolicyn",

        "The FTW app uses FTW Cloud" to "FTW-appen använder FTW Cloud",
        "FTW Cloud is part of the service. It keeps a copy of your home, signed by your box, so the app opens at once and stays up to date." to
            "FTW Cloud ingår i tjänsten. Den håller en kopia av ditt hem, signerad av din box, så att appen öppnar direkt och håller sig uppdaterad.",
        "Your box still decides. Commands stay encrypted between this phone and your box." to
            "Boxen bestämmer fortfarande. Kommandon är krypterade mellan telefonen och boxen.",
        "Contribute to statistics" to "Bidra till statistik",
        "Hourly energy totals, without your name or address, help make FTW better. Off unless you turn it on." to
            "Energisummor per timme, utan namn eller adress, hjälper oss att göra FTW bättre. Av tills du slår på det.",
        "Ask the owner of this home to turn on FTW Cloud." to "Be ägaren av hemmet att slå på FTW Cloud.",
        "Your box turns on FTW Cloud after its next update." to "Din box slår på FTW Cloud efter nästa uppdatering.",
        "Continue" to "Fortsätt",
        "Privacy policy" to "Integritetspolicy",
        "You can turn FTW Cloud off in About." to "Du kan stänga av FTW Cloud under Om.",
        "The choice could not be saved. Check the box status before trying again." to "Valet kunde inte sparas. Kontrollera boxens status innan du försöker igen.",
        "FTW Cloud" to "FTW Cloud",
        "On" to "På",
        "Off" to "Av",
        "Erasing the copy" to "Raderar kopian",
        "Copy erased %@" to "Kopian raderad %@",
        "Connected" to "Ansluten",
        "Not connected" to "Inte ansluten",
        "Only the owner of this home can change this." to "Bara ägaren av hemmet kan ändra det här.",
        "FTW Cloud is on for this home." to "FTW Cloud är på för det här hemmet.",
        "FTW Cloud is off for this home." to "FTW Cloud är av för det här hemmet.",
        "Your box can't use FTW Cloud yet." to "Din box kan inte använda FTW Cloud än.",
        "Turning it off ends remote access and requests deletion. Check the local box for the receipt." to
            "Stänger du av upphör fjärråtkomst och boxen begär radering. Boxens lokala sida visar kvittot.",
        "With FTW Cloud on, Sourceful keeps a copy of your home's readings, signed by your box, to serve this app. Commands travel encrypted between this phone and your box, and Sourceful cannot read them." to
            "Med FTW Cloud på håller Sourceful en kopia av hemmets mätvärden, signerad av din box, för den här appen. Kommandon går krypterade mellan telefonen och boxen, och Sourceful kan inte läsa dem.",
    )
}
