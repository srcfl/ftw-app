package energy.ftw.kit.format

import energy.ftw.kit.rounded
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.Words
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.floor
import kotlin.math.max

/**
 * The app's own words in English or Swedish. The English sentence is the
 * key, so a missing translation shows English rather than a code.
 *
 * `:shared` keeps its Swedish in [Words]; `:kit`'s Swedish lives in the
 * table below. Tests pin a language with [withLanguage].
 *
 * The iPhone keeps `AppWords` in `FTWKit/Format/EV.swift`; here it has a
 * file of its own. The language is [Words]' one switch, so the app never
 * speaks two languages at once.
 */
public object AppWords {
    /** The language the app speaks: the one switch in [Words]. */
    public val language: Words.Language
        get() = Words.language

    /** Runs [block] in [language], as the iPhone's `AppWords.$language.withValue`. */
    public fun <T> withLanguage(language: Words.Language, block: () -> T): T = Words.withLanguage(language, block)

    /** The word for [en] in the current language. */
    public fun text(en: String): String = if (language == Words.Language.SV) sv[en] ?: en else en

    /** `%@` in order, or `%1$@` by position, replaced with ready text. */
    public fun format(en: String, vararg args: String): String = fill(text(en), args)

    /** A decimal in the language's own way: "7.2" or "7,2". */
    public fun decimal(text: String): String = Words.decimal(text)

    /** "80 %", kept on one line. */
    public fun percent(v: Double): String = "${v.rounded().toInt()} %"

    /** "7.2 kW" or "7,2 kW". */
    public fun power(watts: Double): String {
        val p = PowerFormat.parts(watts)
        return "${decimal(p.text)} ${p.unit}"
    }

    /** "14 kWh", one decimal below ten. */
    public fun energy(wh: Double): String {
        val kwh = max(0.0, wh) / 1000
        return "${decimal(if (kwh >= 10) kwh.rounded().toInt().toString() else PowerFormat.fixed(kwh, 1))} kWh"
    }

    /** "07:00" in [zone], the 24-hour clock both languages use for FTW. */
    public fun clock(ms: Double, zone: ZoneId): String {
        val offsetMs = zone.rules.getOffset(Instant.ofEpochMilli(floor(ms).toLong())).totalSeconds * 1000.0
        val minute = Math.floorMod(floor((ms + offsetMs) / 60_000).toLong(), 1440L).toInt()
        return clock(minute)
    }

    /** "07:00" for a minute of the day, wrapping past midnight. */
    public fun clock(minute: Int): String {
        val m = Math.floorMod(minute, 1440)
        return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
    }

    /** "today 07:00", "tomorrow 07:00", "Tue 07:00", else "12 Oct 07:00". */
    public fun day(ms: Double, nowMs: Double, zone: ZoneId): String {
        val at = Instant.ofEpochMilli(floor(ms).toLong()).atZone(zone)
        val now = Instant.ofEpochMilli(floor(nowMs).toLong()).atZone(zone)
        val days = ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())
        val time = clock(ms, zone)
        return when (days) {
            0L -> format("today %@", time)
            1L -> format("tomorrow %@", time)
            in 2L..6L -> "${text(EVText.dayLabels[at.dayOfWeek.value - 1])} $time"
            else -> "${at.dayOfMonth} ${text(monthLabels[at.monthValue - 1])} $time"
        }
    }

    internal val monthLabels: List<String> = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** `%1$@` by position first, then each `%@` in order, as on iPhone. */
    internal fun fill(template: String, args: Array<out String>): String {
        var out = template
        args.forEachIndexed { i, a -> out = out.replace("%${i + 1}\$@", a) }
        for (a in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.replaceRange(at, at + 2, a)
        }
        return out
    }

    internal val sv: Map<String, String> = mapOf(
        "Apple Watch" to "Apple Watch",
        "Let the watch work without your iPhone" to "Låt klockan fungera utan din iPhone",
        "Works without your iPhone" to "Fungerar utan din iPhone",
        "The watch charges the car and reads your home through FTW Cloud when this iPhone is away. Your box checks every command." to "Klockan laddar bilen och läser hemmet genom FTW Cloud när den här iPhonen är borta. Boxen kontrollerar varje kommando.",
        "Confirm with your passkey. The watch can then charge the car from anywhere, never more than this phone may." to "Bekräfta med din passkey. Klockan kan sedan ladda bilen var som helst, aldrig mer än den här telefonen får.",
        // Connecting, and the device key (AppModel.connect, Vault)
        "This phone has no record of that home." to "Telefonen har inga uppgifter om det hemmet.",
        "This device has no key for that home." to "Den här enheten har ingen nyckel till det hemmet.",
        "Pair this home again with a new QR from Settings → FTW app on your box." to "Parkoppla hemmet igen med en ny QR-kod från Settings → FTW app på boxen.",
        "Unlocking was cancelled. Try again to open your home." to "Upplåsningen avbröts. Försök igen för att öppna ditt hem.",
        "This device can no longer unlock its key. Open your box's local dashboard, then Settings → FTW app → Show pairing code, and scan a new QR." to "Enheten kan inte längre låsa upp sin nyckel. Öppna boxens lokala dashboard, välj Settings → FTW app → Show pairing code och skanna en ny QR-kod.",
        "This phone is already set up for a home. Sign out of it first." to "Telefonen är redan kopplad till ett hem. Logga ut från det först.",
        "That is the only passkey that can unlock this device. Add another one first." to "Det är den enda passkey som kan låsa upp enheten. Lägg till en till först.",
        "This passkey has not been given access yet. Unlock with the one you set up first." to "Den här passkeyn har inte fått åtkomst än. Lås upp med den du skapade först.",
        "Open your box's local dashboard, then Settings → FTW app → Show pairing code, and scan the QR." to "Öppna boxens lokala dashboard, välj Settings → FTW app → Show pairing code och skanna QR-koden.",
        // A stored key that no longer reads (E_VAULT_UNREADABLE), as the
        // iPhone words it in srcfl/ftw-app#190.
        "This phone can no longer read its key. Choose Remove this phone, then pair it again." to "Telefonen kan inte längre läsa sin nyckel. Välj Ta bort den här telefonen och parkoppla den sedan igen.",
        // The update page's (BoxVersion). The iPhone keeps its Swedish in
        // AccessWords alone, so there it shows in English.
        "Your box didn't answer. Nothing has changed. Try again when the home is live." to "Boxen svarade inte. Inget har ändrats. Försök igen när hemmet är live.",
        // Clock and calendar
        "today %@" to "i dag %@",
        "tomorrow %@" to "i morgon %@",
        "Mon" to "mån", "Tue" to "tis", "Wed" to "ons", "Thu" to "tor", "Fri" to "fre", "Sat" to "lör", "Sun" to "sön",
        "Jan" to "jan", "Feb" to "feb", "Mar" to "mar", "Apr" to "apr", "May" to "maj", "Jun" to "jun",
        "Jul" to "jul", "Aug" to "aug", "Sep" to "sep", "Oct" to "okt", "Nov" to "nov", "Dec" to "dec",
        "every day" to "varje dag",
        "weekdays" to "vardagar",
        "weekends" to "helger",
        "once" to "en gång",
        "on weekdays" to "vardagar",
        "on weekends" to "helger",
        "on %@" to "%@",

        // The car view
        "Your car" to "Bilen",
        "Car" to "Bilen",
        "Plugged in" to "Inkopplad",
        "Not plugged in" to "Inte inkopplad",
        "How full is the car?" to "Hur full är bilen?",
        "Correct the level" to "Rätta nivån",
        "Plug in the car to tell FTW its level." to "Koppla in bilen för att ange nivån.",
        "FTW takes a level only while the car is plugged in." to "FTW tar emot nivån bara när bilen är inkopplad.",
        "Level unknown" to "Nivån är okänd",
        "From the car" to "Från bilen",
        "From the car, last reported %@" to "Från bilen, senast rapporterad %@",
        "You set %1\$@ at %2\$@" to "Du angav %1\$@ kl. %2\$@",
        "You set %1\$@ at %2\$@. FTW adds what has charged since." to "Du angav %1\$@ kl. %2\$@. FTW räknar in det som laddats sedan.",
        "FTW's estimate from energy delivered" to "FTW:s uppskattning från laddad energi",
        "FTW assumes %@. Nobody has told it the real level." to "FTW antar %@. Ingen har angett den riktiga nivån.",
        "FTW assumes" to "FTW antar",
        "Nobody has told FTW the car's level yet. Choose it below." to "Ingen har angett bilens nivå än. Välj den nedan.",
        "from the car" to "från bilen",
        "reported %@" to "rapporterad %@",
        "you set" to "du angav",
        "estimated" to "uppskattad",
        "not confirmed" to "inte bekräftad",
        "The car stopped charging. Its level is not confirmed." to "Bilen slutade ladda. Nivån är inte bekräftad.",
        "Only correct it if the car shows something else." to "Rätta bara om bilen visar något annat.",

        "Goal" to "Mål",
        "Ready by" to "Klar till",
        "%1\$@ by %2\$@ %3\$@" to "%1\$@ till %2\$@ %3\$@",
        "Charge to the car's limit by %1\$@ %2\$@" to "Ladda till bilens gräns till %1\$@ %2\$@",
        "Next: %@" to "Nästa gång: %@",
        "Next: %@, home time" to "Nästa gång: %@, hemmatid",
        "%@ UTC" to "%@ UTC",
        "Next: %@ UTC. FTW's clock is set to UTC." to "Nästa gång: %@ UTC. FTW:s klocka går på UTC.",
        "No goal yet. Without one, FTW only charges from spare solar." to "Inget mål än. Utan mål laddar FTW bara med solöverskott.",
        "Use %@" to "Använd %@",
        "Change" to "Ändra",
        "Save" to "Spara",
        "Cancel" to "Avbryt",
        "Remove goal" to "Ta bort målet",
        "Charge to" to "Ladda till",
        "Repeat" to "Upprepa",
        "Weekdays" to "Vardagar",
        "Every day" to "Varje dag",
        "Weekends" to "Helger",
        "Once" to "En gång",
        "This box has no charger." to "Boxen har ingen laddare.",
        "Set %@" to "Ange %@",
        "Saving the goal…" to "Sparar målet…",
        "Goal saved. FTW is updating the plan." to "Målet är sparat. FTW räknar om planen.",
        "Goal removed." to "Målet är borttaget.",
        "Choose at least one day." to "Välj minst en dag.",

        "Updating the plan…" to "Planen räknas om…",
        "Charging times are unavailable. Your goal is saved." to "Laddtiderna saknas just nu. Målet är sparat.",
        "Waiting for tomorrow's prices. Spare solar can charge meanwhile." to "Väntar på morgondagens priser. Solöverskott kan ladda under tiden.",
        "Charging %1\$@–%2\$@, about %3\$@." to "Laddar %1\$@–%2\$@, cirka %3\$@.",
        "Charging %1\$@–%2\$@, about %3\$@, and %4\$@ more times." to "Laddar %1\$@–%2\$@, cirka %3\$@, och %4\$@ gånger till.",
        "No charging planned yet." to "Ingen laddning planerad än.",
        "On track: %1\$@ by %2\$@." to "Hinner bli klar: %1\$@ till %2\$@.",
        "Will not make it: about %1\$@ by %2\$@, not %3\$@." to "Hinner inte: cirka %1\$@ till %2\$@, inte %3\$@.",
        "Goal reached." to "Målet är nått.",
        "Counted from FTW's guess of %@." to "Räknat från FTW:s antagande, %@.",
        "Counted from the level you gave." to "Räknat från nivån du angav.",

        "Charge now" to "Ladda nu",
        "Pause" to "Pausa",
        "Back to the plan" to "Tillbaka till planen",
        "Charge now runs until you go back to the plan or unplug." to "Ladda nu kör tills du går tillbaka till planen eller kopplar ur.",
        "Sent" to "Skickat",
        "Received" to "Mottaget",
        "Done" to "Utfört",

        // What the charger does
        "Charger status is out of date." to "Laddarens status är inaktuell.",
        "Waiting for the charger's first report." to "Väntar på laddarens första rapport.",
        "Paused by you" to "Pausad av dig",
        "Charging waits for a choice. FTW could not confirm the charger." to "Laddningen väntar på ett val. FTW kunde inte bekräfta laddaren.",
        "Charging now at %@" to "Laddar nu med %@",
        "Charging at %@" to "Laddar med %@",
        "Charge now sent to the charger" to "Ladda nu är skickat till laddaren",
        "The charger is starting…" to "Laddaren startar…",
        "The car is not taking power. Check the car's charge limit." to "Bilen tar ingen ström. Kolla bilens laddgräns.",
        "The charger has not responded. Check the charger." to "Laddaren har inte svarat. Kolla laddaren.",
        "The main fuse limits charging right now." to "Huvudsäkringen begränsar laddningen just nu.",
        "The charger limits the current." to "Laddaren begränsar strömmen.",
        "Pause sent. Waiting for the charger to stop." to "Paus skickad. Väntar på att laddaren stannar.",
        "The car stopped asking for power." to "Bilen vill inte ta mer ström.",
        "Paused for safety: the electricity meter is not reporting." to "Pausad för säkerhets skull: elmätaren rapporterar inte.",
        "Paused by the main fuse. It resumes on its own." to "Pausad av huvudsäkringen. Den fortsätter av sig själv.",
        "Plugged in · charges at %@" to "Inkopplad · laddar kl. %@",
        "Plugged in, not charging now" to "Inkopplad, laddar inte nu",
        "%@ this session" to "%@ den här laddningen",

        // A command's outcome
        "Sending %@ to FTW…" to "Skickar %@ till FTW…",
        "FTW received %@." to "FTW har tagit emot %@.",
        "FTW now plans from %@." to "FTW planerar nu från %@.",
        "FTW kept %@. A newer level came first." to "FTW behöll %@. Ett nyare värde kom före.",
        "FTW received %@ but has not confirmed it yet." to "FTW har tagit emot %@ men inte bekräftat det än.",
        "Sending Charge now…" to "Skickar Ladda nu…",
        "Sending Pause…" to "Skickar Pausa…",
        "Sending Back to the plan…" to "Skickar Tillbaka till planen…",
        "FTW received it." to "FTW har tagit emot det.",
        "FTW received it but has not confirmed the result yet." to "FTW har tagit emot det men inte bekräftat resultatet än.",
        "FTW started charging. Waiting for the car to draw power." to "FTW har startat laddningen. Väntar på att bilen tar ström.",
        "%@. The plan waits until you go back to it." to "%@. Planen väntar tills du går tillbaka till den.",
        "Paused. The car will not charge until you choose." to "Pausad. Bilen laddar inte förrän du väljer.",
        "Back to the plan. FTW decides when to charge." to "Tillbaka till planen. FTW bestämmer när bilen laddar.",
        "Something else changed charging first. Try again." to "Något annat ändrade laddningen först. Försök igen.",

        // Why not
        "Plug the car in first. FTW takes a level only while the car is plugged in." to "Koppla in bilen först. FTW tar emot nivån bara när bilen är inkopplad.",
        "FTW cannot reach the charger right now. Try again shortly." to "FTW når inte laddaren just nu. Försök igen om en stund.",
        "Something changed at home while this was sending. Try again." to "Något ändrades hemma medan det skickades. Försök igen.",
        "Only the home's owner can control charging." to "Bara hemmets ägare kan styra laddningen.",
        "That took too long to reach FTW. Try again." to "Det tog för lång tid att nå FTW. Försök igen.",
        "FTW is starting. Give it a minute." to "FTW startar. Vänta en minut.",
        "Your box cannot do this yet. It may need an update." to "Din box kan inte det här än. Den kan behöva uppdateras.",
        "That did not go through. Try again." to "Det gick inte igenom. Försök igen.",
        "Did not reach FTW. Try again." to "Nådde inte FTW. Försök igen.",
        "Not connected to FTW right now. Try again when the connection is back." to "Inte ansluten till FTW just nu. Försök igen när anslutningen är tillbaka.",
        "FTW received it but could not save it for a restart." to "FTW har tagit emot det men kunde inte spara det inför en omstart.",

        // The box's API, said for people
        "Your box doesn't have that yet — it may be running older software." to "Din box har inte det här än. Den kan köra äldre programvara.",
        "Your box is busy with something else. This will fill in shortly." to "Din box är upptagen med något annat. Det här fylls i snart.",
        "Your box can't answer that right now. Still trying." to "Din box kan inte svara just nu. Försöker igen.",
        "Only the owner of this home can change that." to "Bara hemmets ägare kan ändra det.",
        "Your access to this home was withdrawn by its owner." to "Ägaren har dragit tillbaka din åtkomst till hemmet.",
        "That has to be done from the controls on the home screen." to "Det görs med knapparna i appen.",
        "That one is only available on your box's own page, from home." to "Det går bara att göra på boxens egen sida, hemifrån.",
        "That's more than we can send over your connection — narrow the range." to "Det är mer än anslutningen klarar. Välj ett mindre intervall.",
        "Your box needs more proof than this phone can give. Do it on your box." to "Din box kräver mer bevis än telefonen kan ge. Gör det på boxen.",
        "That didn't work. Nothing on your box has changed." to "Det fungerade inte. Inget på boxen har ändrats.",
        "Someone has to own this home, so the last owner cannot be removed." to "Någon måste äga hemmet, så den sista ägaren kan inte tas bort.",
        "That's no longer on your box." to "Det finns inte längre på boxen.",
        "Your box refused that from this phone." to "Din box nekade det från den här telefonen.",
        "Something changed on your box first. Nothing here was applied." to "Något ändrades på boxen först. Inget härifrån har genomförts.",
        "Your box can't answer that yet. Still trying." to "Din box kan inte svara på det än. Försöker igen.",
        "Something went wrong on your box. Nothing has changed." to "Något gick fel på boxen. Inget har ändrats.",
        "Your box couldn't do that." to "Din box kunde inte göra det.",
        "Your box didn't answer. Still trying." to "Din box svarade inte. Försöker igen.",
        "Your box sent something this app couldn't read." to "Din box skickade något som appen inte kunde läsa.",
        "Choose a valid ready time." to "Välj en giltig klartid.",
        "Choose a charge target from 10 to 100 %." to "Välj ett laddmål mellan 10 och 100 %.",
        "Not up to date — your box is out of reach" to "Inte aktuellt – boxen går inte att nå",

        // Is FTW in control?
        "Is FTW in control?" to "Styr FTW?",
        "Yes, FTW is in control" to "Ja, FTW styr",
        "Nothing blocks it, and every device reports." to "Inget stoppar FTW, och alla enheter rapporterar.",
        "%@ is not reporting" to "%@ rapporterar inte",
        "%@ devices are not reporting" to "%@ enheter rapporterar inte",
        "The meter" to "Elmätaren",
        "The inverter" to "Växelriktaren",
        "Read at %@" to "Läst kl. %@",
        "Not live right now" to "Inte live just nu",
        "Last known %@." to "Senast känt %@.",
        "Waiting for your box." to "Väntar på din box.",
        "FTW is not in control right now" to "FTW styr inte just nu",
        "A meter stopped reporting. Your home runs on grid power as usual." to "En mätare har slutat rapportera. Hemmet går på nätet som vanligt.",
        "The battery" to "Batteriet",
        "The charger" to "Laddaren",
        "A device" to "En enhet",

        // Now
        "Now" to "Nu",
        "Market now" to "Elpris nu",
        "Electricity price" to "Elpris",
        "incl. fees and VAT" to "inkl. avgifter och moms",
        "Cheapest 2 h" to "Billigast 2 h",
        "No 2 h window published" to "Inget 2 h-fönster publicerat",
        "No prices published ahead yet." to "Inga priser framåt är publicerade än.",
        "Dotted line: average ahead, %@" to "Streckad linje: snitt framåt, %@",
        "Some hours are missing their price." to "Några timmar saknar pris.",
        "Tomorrow's rates aren't published yet." to "Morgondagens priser är inte publicerade än.",
        "Price to import" to "Pris att köpa",
        "now" to "nu",
        "HOME" to "HEMMET",
        "%@ self-powered today" to "%@ egen el i dag",
        "Home using %@" to "Hemmet använder %@",
        "GRID" to "ELNÄT", "SOLAR" to "SOL", "BATTERY" to "BATTERI", "EV CHARGER" to "LADDARE",
        "balanced" to "i balans", "importing" to "köper", "exporting" to "säljer", "no data" to "ingen data",
        "idle" to "vilar", "charging" to "laddar", "discharging" to "laddar ur", "observe only" to "bara övervakning",
        "Device details are out of date." to "Enhetsdetaljerna är inaktuella.",
        "Device details are out of date. Showing live totals." to "Enhetsdetaljerna är inaktuella. Visar live-summor.",

        // The shell
        "Live demo · simulated home" to "Livedemo · simulerat hem",
        "Starting the demo" to "Startar demon",
        "Exit demo" to "Avsluta demon",
        "Demo" to "Demo",
        "Plug in the car" to "Koppla in bilen",
        "Unplug the car" to "Koppla ur bilen",
        "The demo plugs in a car FTW cannot read, so FTW assumes 20 %." to "Demon kopplar in en bil som FTW inte kan läsa av, så FTW antar 20 %.",
        "Your box is starting" to "Din box startar",
        "This can take a few minutes after an update. Nothing is wrong. Your home appears here when it is ready." to "Det kan ta några minuter efter en uppdatering. Inget är fel. Hemmet visas här när boxen är klar.",
        "Access ended" to "Åtkomsten är avslutad",
        "This session ended." to "Sessionen är avslutad.",
        "Your box won't let this phone in?" to "Släpper boxen inte in telefonen?",
        "Nothing from your box yet" to "Inget från din box än",
        "This phone is paired to it and keeps trying on its own. Your home appears here as soon as the box answers." to "Telefonen är parkopplad och försöker själv. Hemmet visas här så fort boxen svarar.",
        "Get this phone back in" to "Släpp in telefonen igen",
        "This app is older than your box. Some things are hidden until it updates." to "Appen är äldre än din box. En del döljs tills appen uppdateras.",

        // Savings (Savings.swift, SavingsView)
        "Savings" to "Besparing",
        "Day" to "Dag",
        "Week" to "Vecka",
        "Month" to "Månad",
        "Saved today so far" to "Sparat hittills i dag",
        "Cost more today so far" to "Kostade mer hittills i dag",
        "Saved %@" to "Sparat %@",
        "Cost more %@" to "Kostade mer %@",
        "Cost %@" to "Kostade %@",
        "Earned %@" to "Tjänade %@",
        "with no solar or battery %@" to "utan sol och batteri %@",
        "Bought for %@, sold for %@" to "Köpt för %@, sålt för %@",
        "Bought %@, sold %@" to "Köpt %@, sålt %@",
        "The box had prices for %@ of the time." to "Boxen hade priser för %@ av tiden.",
        "The box had no prices then, so it counts no money." to "Boxen hade inga priser då och räknar inga pengar.",
        "Your box counts savings once it knows your price area." to "Boxen räknar besparing när den vet ditt elområde.",
        "Reading the savings from your box…" to "Läser besparingen från boxen…",
        "PARTIAL" to "DELVIS",
        "TODAY" to "I DAG",
        "NO PRICES" to "INGA PRISER",
        "%@ yesterday" to "%@ i går",
        "cost %@ more yesterday" to "kostade %@ mer i går",
        "yesterday" to "i går",
        "Today" to "I dag",
        "Your box counts the day's saving once the day is over." to "Boxen räknar dagens besparing när dagen är slut.",
        "Savings by day" to "Besparing per dag",
        "%@ DAYS" to "%@ DAGAR",
    )
}
