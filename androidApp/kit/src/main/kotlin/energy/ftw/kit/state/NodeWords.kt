package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.ModeInfo

/**
 * The words of Now's nodes and its status line, in English or Swedish as
 * the phone prefers. Keyed by the English, so a missing entry shows
 * English rather than nothing. It follows [AppWords.language], so the app
 * speaks one language, and falls back to [AppWords] for the sentences the
 * rest of the app shares.
 *
 * A slice of the iPhone's `FTWKit/State/NodeWords.swift`: the table holds
 * the words Now's nodes, its status line, the pairing screen, the mode
 * model and the price model use, copied exactly but for the sentences
 * that name the iPhone's settings, Safari or Face ID. The node views, history and the plan bring
 * the rest of it.
 */
public object NodeWords {
    /** The word for [en] in the current language. */
    public fun text(en: String): String =
        if (AppWords.language == Words.Language.SV) sv[en] ?: AppWords.text(en) else en

    /** [en]'s words with `%@` in order, or `%1$@` by position, replaced with ready text. */
    public fun format(en: String, vararg args: String): String = AppWords.fill(text(en), args)

    internal val sv: Map<String, String> = mapOf(
        // The plan's screens (PlanView, PlanStrip, ModeSheet, StyleScale, ControlSheet, ReceiptView, the status line)
        "Show the plan as" to "Visa planen som",
        "Reading the plan from your box…" to "Läser planen från boxen …",
        "%@ with the forecast" to "%@ med prognosen",
        "Planned %@" to "Planerad %@",
        "sun forecast" to "solprognos",
        "battery level" to "batteriets nivå",
        "No goal" to "Inget mål",
        "Mode" to "Läge",
        "Change mode" to "Byt läge",
        "Price now" to "Elpris nu",
        "Opens the plan." to "Öppnar planen.",
        "Close" to "Stäng",
        "How your home is run" to "Så styrs ditt hem",
        "Let the battery sell to the grid when it pays" to "Låt batteriet sälja till elnätet när det lönar sig",
        "Manual" to "Manuellt",
        "A manual mode runs until you choose another." to "Ett manuellt läge gäller tills du väljer ett annat.",
        "Waiting for your box. You can choose when it answers." to "Väntar på boxen. Du kan välja när den svarar.",
        "Planning style" to "Planeringsstil",
        "Try again" to "Försök igen",
        "Read from your box at %@." to "Läst från boxen kl. %@.",
        "Your box sends no more detail to this phone." to "Boxen skickar inga fler detaljer till den här telefonen.",
        "Readings" to "Mätvärden",
        "Simulated on this phone" to "Simulerade i telefonen",
        "Light means live" to "Ljus betyder live",
        "Lit: read just now." to "Tänt: läst nyss.",
        "Grey: the last reading." to "Grått: senaste avläsningen.",
        "Pale: the plan." to "Blekt: planen.",
        "Shows whether FTW is in control, and how it knows." to "Visar om FTW styr, och hur det vet det.",
        "Status" to "Status",
        // The plan's reasons (PlanText.reasons)
        "power costs less" to "elen kostar mindre",
        "power costs more" to "elen kostar mer",
        "spare solar" to "solen ger överskott",
        "holding the grid limit" to "håller effekttaket",
        "keeping a reserve" to "behåller en reserv",
        "selling pays" to "det lönar sig att sälja",
        "nothing to gain" to "inget att vinna",
        // The plan (PlanModel, PlanText, GridPhases)
        "Couldn't get the plan from your box. Still trying." to "Fick ingen plan från boxen. Försöker igen.",
        "Your box couldn't plan ahead just now, so it runs on safe defaults." to "Boxen kunde inte planera framåt just nu, så den kör på säkra standardval.",
        "No plan for the hours ahead yet." to "Ingen plan för de kommande timmarna än.",
        "Charges at up to %@ until %@, %@." to "Laddar med upp till %@ till %@, %@.",
        "Gives the home up to %@ until %@, %@." to "Ger hemmet upp till %@ till %@, %@.",
        "Rests until %@, %@." to "Vilar till %@, %@.",
        "Then charges, %@." to "Sedan laddar batteriet, %@.",
        "Then discharges, %@." to "Sedan laddar batteriet ur, %@.",
        "Then rests." to "Sedan vilar batteriet.",
        "Expects to buy %@ and sell %@ over the next 12 hours." to "Räknar med att köpa %@ och sälja %@ de närmaste 12 timmarna.",
        "Expects to buy %@ over the next 12 hours." to "Räknar med att köpa %@ de närmaste 12 timmarna.",
        "No charging planned in the next 12 hours." to "Ingen laddning planerad de närmaste 12 timmarna.",
        "Charges %@–%@, %@ in all." to "Laddar %@–%@, %@ totalt.",
        "No forecast for the hours ahead yet." to "Ingen prognos för de kommande timmarna än.",
        "No sun expected in the next 12 hours." to "Ingen sol väntas de närmaste 12 timmarna.",
        "Expects the sun to make %@ in the next 12 hours." to "Räknar med att solen ger %@ de närmaste 12 timmarna.",
        "Expects the home to use %@ in the next 12 hours." to "Räknar med att hemmet använder %@ de närmaste 12 timmarna.",
        "PHASES" to "FASER",
        "PHASES · FUSE %@" to "FASER · SÄKRING %@",
        "The phases are not live." to "Faserna är inte live.",
        "nearest the fuse" to "närmast säkringen",
        // Settings, the fourth tab
        "Homes" to "Hem",
        "Settings" to "Inställningar",
        "About FTW" to "Om FTW",
        "Appearance" to "Utseende",
        "Dark" to "Mörkt",
        "Light" to "Ljust",
        // The pairing screen (PairView), as the iPhone's words it
        "No FTW yet?" to "Ingen FTW än?",
        "FTW runs on a computer at home: Home Assistant, a Raspberry Pi or another Linux computer." to
            "FTW körs på en dator hemma: Home Assistant, en Raspberry Pi eller en annan Linuxdator.",
        "See how to start" to "Se hur du kommer igång",
        "Interactive demo" to "Interaktiv demo",
        "See a home running" to "Se ett hem i drift",
        "Simulated data. Nothing is saved." to "Simulerad data. Inget sparas.",
        "Try the live demo" to "Prova demon",
        "Connect your own box" to "Anslut din egen box",
        "Scan the pairing QR" to "Skanna QR-koden",
        "Enter pairing code" to "Ange parkod",
        "Securing this phone" to "Skyddar telefonen",
        "Connect to a different box?" to "Ansluta en annan box?",
        "Connect this box?" to "Ansluta den här boxen?",
        "Get this phone back in" to "Få in telefonen igen",
        "Welcome back" to "Välkommen tillbaka",
        "Connect FTW" to "Anslut FTW",
        "On the box's page in your browser (where you set FTW up), open Settings → FTW app. Hold the pairing QR inside the frame." to
            "Öppna Settings → FTW app på boxens sida i webbläsaren (där du satte upp FTW). Håll QR-koden inom ramen.",
        "Stay on your home Wi-Fi." to "Anslut till hemmets wifi.",
        "Box address" to "Boxens adress",
        "Pairing code" to "Parkod",
        "House password" to "Huslösenord",
        "Connecting to your box" to "Ansluter till boxen",
        "How?" to "Hur?",
        "Loading a simulated home." to "Laddar ett simulerat hem.",
        "Connect" to "Anslut",
        "Connect %@" to "Anslut %@",
        "Connect this box" to "Anslut den här boxen",
        "Not now" to "Inte nu",
        "Open %@" to "Öppna %@",
        "Scan a new pairing QR" to "Skanna en ny QR-kod",
        "This link points at box %@. Connecting it replaces %@ as the home this app shows and controls. Your key for %@ stays on this phone." to
            "Länken pekar på boxen %@. Ansluter du den ersätter den %@ som hemmet appen visar och styr. Din nyckel för %@ finns kvar på telefonen.",
        "This link points at box %@. Only continue if you just opened Settings → FTW app and chose Show pairing code in this box's local dashboard." to
            "Länken pekar på boxen %@. Fortsätt bara om du nyss öppnade Settings → FTW app och valde Show pairing code i boxens lokala dashboard.",
        "Your key is still on this phone. Nothing to set up again." to "Din nyckel finns kvar på telefonen. Inget behöver ställas in igen.",
        "Use a new QR from Settings → FTW app if this key no longer works." to
            "Använd en ny QR-kod från Settings → FTW app om nyckeln inte längre fungerar.",
        "1. On the box's page in your browser (where you set FTW up), open Settings → FTW app." to
            "1. Öppna Settings → FTW app på boxens sida i webbläsaren (där du satte upp FTW).",
        "2. Choose Show pairing code, then scan the QR here." to "2. Välj Show pairing code och skanna QR-koden här.",
        "The QR code is inside FTW Settings. It is not printed on the Raspberry Pi or its case." to
            "QR-koden finns i FTW:s inställningar. Den står inte på Raspberry Pi:n eller dess låda.",
        "Can't see Show pairing code? Turn on Let the FTW app connect to this box, then choose Save and restart FTW in the dashboard." to
            "Ser du inte Show pairing code? Slå på Let the FTW app connect to this box och välj sedan Save and restart FTW i webbgränssnittet.",
        "Choose a picture of the QR" to "Välj en bild på QR-koden",
        // What a scanned code says when it cannot pair (EnrollmentError)
        "That code did not scan. Try again." to "Koden gick inte att skanna. Försök igen.",
        "That code did not read cleanly. Hold the phone steady and scan it again." to
            "Koden lästes inte in ordentligt. Håll telefonen stilla och skanna igen.",
        "That is not an FTW pairing code. Open your box's local dashboard, then Settings → FTW app → Show pairing code, and scan the QR shown there." to
            "Det är ingen FTW-kod för parkoppling. Öppna boxens lokala dashboard, välj Settings → FTW app → Show pairing code och skanna QR-koden som visas där.",
        "This box needs a newer version of the app. Update the app, then scan again." to
            "Boxen behöver en nyare version av appen. Uppdatera appen och skanna sedan igen.",
        "This box needs a software update before it can pair. On the box's page open Settings and update, or update the FTW app in Home Assistant. Then scan again." to
            "Boxen behöver en programuppdatering innan den kan parkopplas. Öppna Settings på boxens sida och uppdatera, eller uppdatera FTW-appen i Home Assistant. Skanna sedan igen.",
        // The camera, as the iPhone asks for it (NSCameraUsageDescription)
        // and as its scanner words a refusal. The iPhone has no Swedish for
        // either yet; these are Android's.
        "FTW uses the camera to read the pairing code from your box." to "FTW använder kameran för att läsa parkoden från din box.",
        "FTW needs the camera to read the pairing code. Allow it in Settings, then try again." to
            "FTW behöver kameran för att läsa parkoden. Tillåt den i Inställningar och försök igen.",
        // Android's own on the pairing screen. The iPhone's sentences name
        // Safari, this iPhone and Face ID or Touch ID; these name the
        // browser, this phone and what a passkey provider asks for.
        // iOS names its Paste button itself. A refused camera, and a phone
        // whose camera will not open, name the other three ways in.
        "On this phone, open your box in the browser. In Settings → FTW app, choose Use a pairing code. Return here and enter it while on your home Wi-Fi." to
            "Öppna boxen i webbläsaren på den här telefonen. Välj Use a pairing code under Settings → FTW app. Gå tillbaka hit och ange koden medan du är på hemmets wifi.",
        "Copying the code in the browser includes the box address. You can also paste a full pairing link here." to
            "När du kopierar koden i webbläsaren följer boxens adress med. Du kan också klistra in en hel parkopplingslänk här.",
        "Only this phone? On the box's page in the browser (where you set FTW up), open Settings → FTW app. Open the pairing link, or choose Use a pairing code if you see it." to
            "Bara den här telefonen? Öppna Settings → FTW app på boxens sida i webbläsaren (där du satte upp FTW). Öppna parkopplingslänken, eller välj Use a pairing code om du ser det.",
        "Can't see Use a pairing code? Choose Show pairing code, then open the pairing link on this phone." to
            "Ser du inte Use a pairing code? Välj Show pairing code och öppna sedan parkopplingslänken på den här telefonen.",
        "Next, your phone asks for your fingerprint, face or screen lock to protect your FTW key. There is no FTW account or password. If this phone loses its key, a new Settings QR is the way back." to
            "Sedan ber telefonen om fingeravtryck, ansikte eller skärmlås för att skydda din FTW-nyckel. Det finns inget FTW-konto och inget lösenord. Tappar telefonen nyckeln tar en ny QR-kod från Settings dig tillbaka.",
        "Paste" to "Klistra in",
        "This phone cannot scan a QR code right now. Choose a picture of the QR, paste the link or enter the pairing code." to
            "Telefonen kan inte skanna en QR-kod just nu. Välj en bild på QR-koden, klistra in länken eller ange parkoden.",
        "Without the camera, choose a picture of the QR, paste the link or enter the pairing code." to
            "Utan kameran kan du välja en bild på QR-koden, klistra in länken eller ange parkoden.",
        // Android's own: an assistant's consent link, before access is ported (A7).
        "Assistants come in a later build of FTW for Android." to "Assistenter kommer i en senare version av FTW för Android.",
        "OK" to "OK",
        // Android's own: the iPhone's "Match iPhone" ("Som iPhone"), and
        // the bar's way back and a page's share button, which iOS names itself.
        "Match the phone" to "Som telefonen",
        "Back" to "Tillbaka",
        "Share" to "Dela",
        // The nodes
        "Solar" to "Sol",
        "Battery" to "Batteri",
        "Usage" to "Förbrukning",
        "Grid" to "Elnät",
        "Car" to "Bil",
        "SOLAR" to "SOL",
        "BATTERY" to "BATTERI",
        "USAGE" to "FÖRBRUKNING",
        "GRID" to "ELNÄT",
        "CAR" to "BIL",
        "resting" to "vilar",
        "producing" to "producerar",
        "charging" to "laddar",
        "discharging" to "laddar ur",
        "using" to "använder",
        "no reading" to "ingen mätning",
        "balanced" to "i balans",
        "buying" to "köper",
        "selling" to "säljer",
        // The status line
        "AS OF %@" to "PER %@",
        "NOT LIVE" to "INTE LIVE",
        "LIVE" to "LIVE",
        "DEMO" to "DEMO",
        "CONNECTING…" to "ANSLUTER…",
        "CAN'T REACH THE BOX" to "NÅR INTE BOXEN",
        "Check that the box has power." to "Kontrollera att boxen har ström.",
        "Check the home's internet." to "Kontrollera hemmets internet.",
        "The box may be updating. Try again in a few minutes." to "Boxen kanske uppdateras. Försök igen om några minuter.",
        "PHONE OFFLINE" to "TELEFONEN OFFLINE",
        "FTW BUSY" to "FTW UPPTAGET",
        "BOX STARTING" to "BOXEN STARTAR",
        "ACCESS ENDED" to "ÅTKOMSTEN SLUT",
        "SIMULATED HOME" to "SIMULERAT HEM",
        "FTW IN CONTROL" to "FTW STYR",
        "YOU'RE IN CONTROL" to "DU STYR",
        "▲ PAUSED" to "▲ PAUSAD",
        "METER STALE" to "MÄTAREN TYST",
        "▲ 1 DEVICE QUIET" to "▲ 1 ENHET TYST",
        "▲ %@ DEVICES QUIET" to "▲ %@ ENHETER TYSTA",
        "▲ %@ DEVICES NEED A LOOK" to "▲ %@ ENHETER BEHÖVER SES ÖVER",
        "SENDING…" to "SKICKAR…",
        "▲ NOT CONFIRMED" to "▲ EJ BEKRÄFTAT",
        // Modes, by the registry's keys
        "Plan" to "Plan",
        "Plan, selling too" to "Plan, säljer också",
        "Plan for own use" to "Plan för egen förbrukning",
        "Plan for cheap hours" to "Plan för billiga timmar",
        "Own use" to "Egen förbrukning",
        "Peak shaving" to "Kapa toppar",
        "Charge the battery" to "Ladda batteriet",
        "Stop batteries" to "Stoppa batterierna",
        "Charges when cheap, covers the home when dear, and never sells from the battery." to
            "Laddar när det är billigt, täcker hemmet när det är dyrt och säljer aldrig från batteriet.",
        "Like Plan, and also sells from the battery when the price is high enough." to
            "Som Plan, och säljer också från batteriet när priset är tillräckligt högt.",
        "The battery takes spare solar and covers the home as it happens." to
            "Batteriet tar överskott från solen och täcker hemmet allt eftersom.",
        "The battery holds what the home buys under the peak limit." to
            "Batteriet håller köpet från elnätet under effekttaket.",
        "Charges the battery full whatever the price." to "Laddar batteriet fullt oavsett pris.",
        "Every battery holds at 0 W. Fuse protection and car charging carry on." to
            "Alla batterier står still på 0 W. Säkringsskyddet och billaddningen fortsätter.",
        // Planning styles
        "Very careful" to "Mycket försiktig",
        "Careful" to "Försiktig",
        "Balanced" to "Balanserad",
        "Bold" to "Djärv",
        "Very bold" to "Mycket djärv",
        "Plans for a poor day: much less sun and more use than forecast. Keeps the most in the battery." to
            "Planerar för en dålig dag: mycket mindre sol och mer förbrukning än prognosen. Sparar mest i batteriet.",
        "Plans for less sun and more use than forecast." to "Planerar för mindre sol och mer förbrukning än prognosen.",
        "Plans for a little less sun and a little more use than forecast. A good start for most homes." to
            "Planerar för lite mindre sol och lite mer förbrukning än prognosen. En bra start för de flesta hem.",
        "Plans close to the forecast." to "Planerar nära prognosen.",
        "Plans for a poor day." to "Planerar för en dålig dag.",
        "Plans for less sun." to "Planerar för mindre sol.",
        "Plans with a little margin." to "Planerar med lite marginal.",
        "Plans on the forecast as it is." to "Planerar efter prognosen som den är.",
        "Plans on the forecast as it is. Earns the most when it is right and costs more when it is wrong." to
            "Planerar efter prognosen som den är. Tjänar mest när den stämmer och kostar mer när den slår fel.",
        "Your box has it. Planning again…" to "Boxen har tagit emot det. Planerar om …",
        "Sending to your box…" to "Skickar till boxen …",
        "The planning style is now %@." to "Planeringsstilen är nu %@.",
        "The battery may now sell when it pays." to "Batteriet får nu sälja när det lönar sig.",
        "The battery no longer sells to the grid." to "Batteriet säljer inte längre till elnätet.",
        // Mode: what a change says on its way and once the box answered
        "Sending %@ to your box…" to "Skickar %@ till boxen …",
        "Your box has it. Switching to %@…" to "Boxen har tagit emot det. Byter till %@ …",
        "Your box now runs %@." to "Boxen kör nu %@.",
        "Something else changed the mode first. Have a look and try again." to "Något annat bytte läge först. Titta efter och försök igen.",
        "Your box took it but has not confirmed it yet." to "Boxen tog emot det men har inte bekräftat än.",
        "That took too long to reach your box. Try again." to "Det tog för lång tid att nå boxen. Försök igen.",
        "Something changed at home while this was sending. Try again." to "Något ändrades hemma medan det skickades. Försök igen.",
        "Only the home's owner can change how it runs." to "Bara hemmets ägare kan ändra hur det styrs.",
        "Your box is starting. Give it a minute." to "Boxen startar. Vänta en minut.",
        "Your box cannot do this yet. It may need an update." to "Boxen kan inte det här än. Den kan behöva en uppdatering.",
        "Your box did not change the mode. Nothing else changed." to "Boxen bytte inte läge. Inget annat ändrades.",
        "That did not reach your box. Try again." to "Det nådde inte boxen. Försök igen.",
        "Not connected to your box right now. Try again when the connection is back." to
            "Inte ansluten till boxen just nu. Försök igen när anslutningen är tillbaka.",
        "That did not go through. Try again." to "Det gick inte igenom. Försök igen.",
        "Waiting for the connection…" to "Väntar på anslutningen …",
        "Asked for %@. Your box has not confirmed it." to "Bad om %@. Boxen har inte bekräftat det.",
        "selling to the grid" to "försäljning till nätet",
        "not selling to the grid" to "ingen försäljning till nätet",
        // Pairing with a short code (LocalPairingError). The iPhone's
        // unreachable sentence names its Local Network setting; Android has
        // none, so its sentence is its own.
        "Enter the box address shown beside the pairing code, for example ftw.local:8080." to
            "Ange boxens adress som står vid parkoden, till exempel ftw.local:8080.",
        "That code has expired, was used or is incorrect. Make a new pairing code in Settings → FTW app." to
            "Koden har gått ut, har använts eller stämmer inte. Skapa en ny parkod under Settings → FTW app.",
        "Enter the house password you use in the box's dashboard." to
            "Ange det huslösenord du använder i boxens webbgränssnitt.",
        "Could not reach the box. Stay on your home Wi-Fi, check its address and pause any VPN on this phone." to
            "Kunde inte nå boxen. Anslut till hemmets wifi, kontrollera adressen och pausa eventuell VPN i telefonen.",
        "Could not pair with a code. Update the box, make a new code and try again, or use a picture of its QR." to
            "Kunde inte parkoppla med kod. Uppdatera boxen, skapa en ny kod och försök igen, eller använd en bild av QR-koden.",
        // PairModel. The iPhone's assistant sentence names the iPhone
        // Camera; on Android it names the phone's camera.
        "That link is not an FTW pairing code." to "Länken är ingen FTW-kod för parkoppling.",
        "That didn't work. Try scanning again." to "Det gick inte. Försök skanna igen.",
        "There is no FTW pairing code in that picture. Try a closer screenshot of the QR." to
            "Bilden har ingen FTW-kod för parkoppling. Prova en närmare skärmbild av QR-koden.",
        "That is an assistant's QR code. Connect your box first, then scan it with the phone's camera." to
            "Det är en assistents QR-kod. Anslut boxen först och skanna den sedan med telefonens kamera.",
        "The assistant's request opens once your home does." to "Assistentens begäran öppnas när ditt hem öppnas.",
        // The price model's days behind
        "Your box can't send its prices right now. Still trying." to "Boxen kan inte skicka sina priser just nu. Försöker igen.",
        "No prices yet. Your box is out of reach." to "Inga priser än. Boxen är inte nåbar.",
    )
}

/**
 * A mode in words. The registry's keys get this app's own wording, short
 * enough for a label on Now; a mode this app has never heard of keeps the
 * box's own label, because the box is the authority on what exists.
 */
public object ModeWords {
    internal val names: Map<String, String> = mapOf(
        "planner_passive_arbitrage" to "Plan",
        "planner_arbitrage" to "Plan, selling too",
        "planner_self" to "Plan for own use",
        "planner_cheap" to "Plan for cheap hours",
        "self_consumption" to "Own use",
        "peak_shaving" to "Peak shaving",
        "charge" to "Charge the battery",
        "idle" to "Stop batteries",
    )

    internal val helps: Map<String, String> = mapOf(
        "planner_passive_arbitrage" to "Charges when cheap, covers the home when dear, and never sells from the battery.",
        "planner_arbitrage" to "Like Plan, and also sells from the battery when the price is high enough.",
        "self_consumption" to "The battery takes spare solar and covers the home as it happens.",
        "peak_shaving" to "The battery holds what the home buys under the peak limit.",
        "charge" to "Charges the battery full whatever the price.",
        "idle" to "Every battery holds at 0 W. Fuse protection and car charging carry on.",
    )

    public fun name(mode: ModeInfo?): String {
        if (mode == null) return "—"
        return names[mode.key]?.let(NodeWords::text) ?: mode.label
    }

    public fun help(mode: ModeInfo?): String {
        if (mode == null) return ""
        return helps[mode.key]?.let(NodeWords::text) ?: mode.tooltip
    }

    /** A mode the planner drives, rather than a manual fallback. */
    public fun isPlan(key: String?): Boolean = key?.startsWith("planner_") ?: false
}
