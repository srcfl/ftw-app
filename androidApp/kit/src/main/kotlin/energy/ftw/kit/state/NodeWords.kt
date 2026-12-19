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

    /** What a timeline draws, for VoiceOver's chart and TalkBack: the history's step, the live readings, and what comes after now. */
    public fun timelineMaterial(sampleMs: Double, planned: Boolean): String {
        val minutes = kotlin.math.max(1L, kotlin.math.floor(sampleMs / 60_000 + 0.5).toLong())
        val history = if (minutes % 60 == 0L) {
            format("History: closed %@-hour means", "${minutes / 60}")
        } else {
            format("History: closed %@-minute means", "$minutes")
        }
        return history + " · " + text("live: source readings") + " · " + text(if (planned) "future bars: plan" else "dashed: forecast")
    }

    internal val sv: Map<String, String> = mapOf(
        // A new box's first setup over Bluetooth (NearbyFinder, PairModel, NearbyPairView, NearbyStage)
        "Discover FTW box" to "Hitta FTW-box",
        "Pair with your box" to "Parkoppla med din box",
        "Allow pairing when your phone asks." to "Tillåt parkopplingen när telefonen frågar.",
        "Waiting for your box to reach FTW Cloud…" to "Väntar på att boxen når FTW Cloud…",
        "Choose another network" to "Välj ett annat nätverk",
        "Try as a hidden network" to "Prova som dolt nätverk",
        "A Wi-Fi password has only plain letters, digits and signs: no å, ä, ö or emoji." to
            "Ett Wi-Fi-lösenord har bara vanliga bokstäver, siffror och tecken: inga å, ä, ö eller emojier.",
        "No devices added" to "Inga enheter tillagda",
        "You left them out for now. Add them any time under Settings, Look for devices." to
            "Du hoppade över dem för nu. Lägg till dem när du vill under Inställningar, Leta efter enheter.",
        "Looking for your box. Keep this phone close to it." to "Letar efter din box. Håll telefonen nära den.",
        "Connecting to your box…" to "Ansluter till din box…",
        "FTW box found" to "FTW-box hittad",
        "Right beside you and ready to connect." to "Precis bredvid dig och redo att ansluta.",
        "Ready to connect." to "Redo att ansluta.",
        "Connect your box to Wi-Fi" to "Anslut boxen till Wi-Fi",
        "Type the network's name and its password." to "Skriv nätverkets namn och lösenord.",
        "Joining Wi-Fi…" to "Ansluter till Wi-Fi…",
        "This takes a few seconds." to "Det tar några sekunder.",
        "Plug in a network cable" to "Sätt i en nätverkskabel",
        "The box connects by itself." to "Boxen ansluter av sig själv.",
        "Connected to Wi-Fi" to "Ansluten till Wi-Fi",
        "Connected by cable" to "Ansluten med kabel",
        "Secure your box" to "Säkra din box",
        "A passkey lets only this phone in." to "En passkey släpper bara in den här telefonen.",
        "Your box is connected" to "Din box är ansluten",
        "Network name" to "Nätverkets namn",
        "Wi-Fi password" to "Wi-Fi-lösenord",
        "Show" to "Visa",
        "Hide" to "Dölj",
        "Use a cable" to "Använd kabel",
        "Join this network" to "Anslut till nätverket",
        "The network said no to that password. Check it and try again." to "Nätverket godtog inte lösenordet. Kontrollera det och försök igen.",
        "The box can't see that network. Move it closer to the router, or choose another network." to
            "Boxen ser inte det nätverket. Flytta den närmare routern eller välj ett annat nätverk.",
        "The box joined the network but got no address. Check the router and try again." to
            "Boxen anslöt till nätverket men fick ingen adress. Kontrollera routern och försök igen.",
        "The box could not join that network. Try again." to "Boxen kunde inte ansluta till nätverket. Försök igen.",
        "The box is not online yet. Check the network and try again." to "Boxen är inte online än. Kontrollera nätverket och försök igen.",
        "The box did not get the network. Share it again, or choose a network and type its password." to
            "Boxen fick inte nätverket. Dela det igen, eller välj ett nätverk och skriv in lösenordet.",
        "The box is not online through the cable yet. Check that the cable goes to the router, then try again." to
            "Boxen är inte online via kabeln än. Kontrollera att kabeln går till routern och försök igen.",
        "Wi-Fi was not shared. Share it, or choose a network and type its password." to
            "Wi-Fi delades inte. Dela det, eller välj ett nätverk och skriv in lösenordet.",
        "This phone can't share its Wi-Fi here. Choose a network and type its password." to
            "Den här telefonen kan inte dela sitt Wi-Fi här. Välj ett nätverk och skriv in lösenordet.",
        "Type the network's name." to "Skriv nätverkets namn.",
        "A Wi-Fi password is 8 to 63 characters." to "Ett Wi-Fi-lösenord är 8 till 63 tecken.",
        "Turn on Bluetooth to find a new box near you." to "Slå på Bluetooth för att hitta en ny box nära dig.",
        "Allow FTW to find nearby devices in the phone's Settings to find a new box near you." to
            "Tillåt FTW att hitta enheter i närheten i telefonens inställningar för att hitta en ny box nära dig.",
        "This device has no Bluetooth to find a box with." to "Den här enheten har ingen Bluetooth att hitta en box med.",
        "The box did not answer. Stay close to it and try again." to "Boxen svarade inte. Håll dig nära den och försök igen.",
        "This box already has an owner." to "Den här boxen har redan en ägare.",
        "The box could not pair right now. Try again." to "Boxen kunde inte parkopplas just nu. Försök igen.",
        "The box can't reach FTW Cloud. Check that it is online, then try again." to
            "Boxen når inte FTW Cloud. Kontrollera att den är online och försök igen.",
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
        // The pairing screen (PairView), as the iPhone's words it. The
        // box's page is in English: its labels stay, and Swedish sets its
        // button names in ” ”.
        "No FTW yet?" to "Ingen FTW än?",
        "Update on Google Play" to "Uppdatera på Google Play",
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
        "This link points at box %@. Only continue if you asked for this link: from your assistant, or under Settings → FTW app on this box's page." to
            "Länken pekar på boxen %@. Fortsätt bara om du bad om länken: från din assistent, eller under Settings → FTW app på boxens sida.",
        "Your key is still on this phone. Nothing to set up again." to "Din nyckel finns kvar på telefonen. Inget behöver ställas in igen.",
        "Use a new QR from Settings → FTW app if this key no longer works." to
            "Använd en ny QR-kod från Settings → FTW app om nyckeln inte längre fungerar.",
        "Ask your assistant for a phone link and open it on this phone. Or, on the box's page, open Settings → FTW app, choose Show pairing code and scan the QR here." to
            "Be din assistent om en länk till telefonen och öppna den här. Eller öppna Settings → FTW app på boxens sida, välj ”Show pairing code” och skanna QR-koden här.",
        "The QR code is inside FTW Settings. It is not printed on the Raspberry Pi or its case." to
            "QR-koden finns i FTW:s inställningar. Den står inte på Raspberry Pi:n eller dess låda.",
        "Can't see Show pairing code? Turn on Let the FTW app connect to this box, then choose Save and restart FTW on the box's page." to
            "Ser du inte ”Show pairing code”? Slå på ”Let the FTW app connect to this box” och välj sedan ”Save and restart FTW” på boxens sida.",
        "Choose a picture of the QR" to "Välj en bild på QR-koden",
        // What a scanned code says when it cannot pair (EnrollmentError)
        "That code did not scan. Try again." to "Koden gick inte att skanna. Försök igen.",
        "That code did not read cleanly. Hold the phone steady and scan it again." to
            "Koden lästes inte in ordentligt. Håll telefonen stilla och skanna igen.",
        "That is not an FTW pairing code. On the box's page, open Settings → FTW app, choose Show pairing code and scan the QR shown there." to
            "Det är ingen FTW-kod för parkoppling. Öppna Settings → FTW app på boxens sida, välj ”Show pairing code” och skanna QR-koden som visas där.",
        "This box needs a newer version of the app. Update the app, then scan again." to
            "Boxen behöver en nyare version av appen. Uppdatera appen och skanna sedan igen.",
        "This box needs a software update before it can pair. On the box's page open More → Version and choose Update FTW, or in Home Assistant open Settings → Updates. Then scan again." to
            "Boxen behöver en programuppdatering innan den kan parkopplas. Öppna More → Version på boxens sida och välj ”Update FTW”, eller öppna Inställningar → Uppdateringar i Home Assistant. Skanna sedan igen.",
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
        "On this phone, open the box's page in the browser. In Settings → FTW app, choose Use a pairing code. Return here and enter it while on your home Wi-Fi." to
            "Öppna boxens sida i webbläsaren på den här telefonen. Välj ”Use a pairing code” under Settings → FTW app. Gå tillbaka hit och ange koden medan du är på hemmets wifi.",
        "Copying the code in the browser includes the box address. You can also paste a full pairing link here." to
            "När du kopierar koden i webbläsaren följer boxens adress med. Du kan också klistra in en hel parkopplingslänk här.",
        "Only this phone? Choose Show pairing code, then Open in FTW on this phone. Or choose Use a pairing code (not shown in Home Assistant) and enter it under Enter pairing code." to
            "Bara den här telefonen? Välj ”Show pairing code” och sedan ”Open in FTW on this phone”. Eller välj ”Use a pairing code” (visas inte i Home Assistant) och ange koden under Ange parkod.",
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
        "Enter the house password you use on the box's page." to
            "Ange det huslösenord du använder på boxens sida.",
        "Could not reach the box. Stay on your home Wi-Fi, check its address and pause any VPN on this phone." to
            "Kunde inte nå boxen. Anslut till hemmets wifi, kontrollera adressen och pausa eventuell VPN i telefonen.",
        "Could not pair with a code. Update the box under More → Version on its page, make a new code and try again, or use a picture of its QR." to
            "Kunde inte parkoppla med kod. Uppdatera boxen under More → Version på boxens sida, skapa en ny kod och försök igen, eller använd en bild av QR-koden.",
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
        // The rest of NodeWords.swift: the node views, history, savings
        // and the plan. Sentences that name the iPhone stay out.
        // Notifications, under Home.
        "Notifications" to "Notiser",
        "Open Settings" to "Öppna Inställningar",
        "Notifications from your box" to "Notiser från din box",
        "Notices about access come even with this off." to "Notiser om åtkomst kommer även när det här är av.",
        "The car" to "Bilen",
        "The box and its devices" to "Boxen och enheterna",
        "Access" to "Åtkomst",
        "Notifications are chosen by this home's owner." to "Notiserna väljs av hemmets ägare.",
        "Shown when your box is in reach." to "Visas när boxen går att nå.",
        "Reading your box…" to "Läser från din box…",
        "Not saved. Nothing changed on your box." to "Inte sparat. Inget ändrades på din box.",
        "When the car is plugged in" to "När bilen kopplas in",
        "When the car finishes charging" to "När bilen är färdigladdad",
        "If the car may not be ready in time" to "Om bilen kanske inte blir klar i tid",
        "If charging stops before it is done" to "Om laddningen avbryts innan den är klar",
        "When the box asks which car is plugged in" to "När boxen frågar vilken bil som är inkopplad",
        "When a newer FTW is ready to install" to "När en nyare FTW finns att installera",
        "When an update is done" to "När en uppdatering är klar",
        "If a device goes quiet" to "Om en enhet tystnar",
        "If the house draws more than the fuse allows" to "Om huset drar mer än säkringen klarar",
        "If a device does not do what FTW asks" to "Om en enhet inte gör som FTW ber",
        "When FTW Cloud is turned on" to "När FTW Cloud slås på",
        "When FTW Cloud is turned off" to "När FTW Cloud stängs av",
        "When an assistant or Sourceful gets access" to "När en assistent eller Sourceful får åtkomst",
        "When an assistant asks to change a setting" to "När en assistent vill ändra en inställning",
        "When an assistant's or Sourceful's access is about to end" to "När en assistents eller Sourcefuls åtkomst snart upphör",
        "When a phone sets up the key that approves access" to "När en telefon sätter upp nyckeln som godkänner åtkomst",
        "When a phone is paired as an owner" to "När en telefon paras som ägare",
        "History and live readings" to "Historik och livevärden",
        "Swipe up or down to move through time. Actions change the zoom." to "Svep uppåt eller nedåt för att flytta tiden. Åtgärder ändrar zoom.",
        "Zoom in" to "Zooma in",
        "Zoom out" to "Zooma ut",
        "History: closed %@-minute means" to "Historik: avslutade %@-minutersmedel",
        "History: closed %@-hour means" to "Historik: avslutade %@-timmarsmedel",
        "live: source readings" to "live: källvärden",
        "future bars: plan" to "framtida staplar: plan",
        "dashed: forecast" to "streckat: prognos",
        "source reading" to "källvärde",
        "interval mean" to "intervallmedel",
        "forecast" to "prognos",
        "planned" to "planerat",
        "No plan for this time." to "Ingen plan för den här tiden.",
        "No forecast for this time." to "Ingen prognos för den här tiden.",
        "Fetching history…" to "Hämtar historik…",
        "No recorded history in this window." to "Ingen sparad historik i det här tidsfönstret.",
        "No recorded energy in this window." to "Ingen sparad energi i det här tidsfönstret.",
        "Waiting for history" to "Väntar på historik",
        // Live, history and the plan
        "Live" to "Live",
        "Live · last 5 min" to "Live · senaste 5 min",
        "CALCULATED" to "BERÄKNAD",
        "NO READING YET" to "INGEN MÄTNING ÄN",
        // The control sheet's legend: the rule every screen keeps.
        "Light means live" to "Ljus betyder live",
        "Lit: read just now." to "Tänt: läst nyss.",
        "Grey: the last reading." to "Grått: senaste avläsningen.",
        "Pale: the plan." to "Blekt: planen.",
        "VIA RELAY" to "VIA RELÄ",
        "VIA DIRECT LINK" to "VIA DIREKTLÄNK",
        "VIA FTW CLOUD" to "VIA FTW CLOUD",
        "ENCRYPTED VIA FTW CLOUD" to "KRYPTERAT VIA FTW CLOUD",
        "SAVED ON THIS PHONE" to "SPARAD PÅ TELEFONEN",
        "NOT CONNECTED" to "INTE ANSLUTEN",
        // The grid's phases against the main fuse.
        "PHASES" to "FASER",
        "PHASES · FUSE %@" to "FASER · SÄKRING %@",
        "nearest the fuse" to "närmast säkringen",
        "The phases are not live." to "Faserna är inte live.",
        "READS EVERY %@ S" to "LÄSER VAR %@ S",
        "LAST 5 MIN" to "SENASTE 5 MIN",
        "LIVE · LAST 5 MIN" to "LIVE · SENASTE 5 MIN",
        "5 min: made %@" to "5 min: producerat %@",
        "5 min: charged %@ · discharged %@" to "5 min: laddat %@ · laddat ur %@",
        "5 min: used %@" to "5 min: använt %@",
        "5 min: bought %@ · sold %@" to "5 min: köpt %@ · sålt %@",
        "5 min: charged %@" to "5 min: laddat %@",
        "earns ≈ %@" to "tjänar ≈ %@",
        "%@ of forecast" to "%@ av prognosen",
        "%@ expected" to "%@ väntas",
        "sun from about %@" to "sol från cirka %@",
        "Live, the last five minutes" to "Live, de senaste fem minuterna",
        "calculated" to "beräknad",
        "Play as sound" to "Spela som ljud",
        "%@-minute means" to "%@-minutersmedel",
        "Close" to "Stäng",
        "Enlarge the chart" to "Förstora diagrammet",
        "FETCHING…" to "HÄMTAS …",
        "NOW" to "NU",
        "Drawing as readings arrive…" to "Ritas när mätningarna kommer …",
        "No live readings while your box is out of reach." to "Inga livevärden medan boxen inte går att nå.",
        "No reading yet" to "Ingen mätning än",
        "Not live, %@" to "Inte live, %@",
        "Not reporting, %@" to "Rapporterar inte, %@",
        "Saved on this phone, %@" to "Sparat i telefonen, %@",
        "Split read at %@" to "Fördelningen läst %@",
        "Your box sends no reading for this." to "Boxen skickar ingen mätning för det här.",
        "Period" to "Period",
        "Today" to "Idag",
        "Yesterday" to "I går",
        // The timeline's lines and readout.
        "So far: %@" to "Hittills: %@",
        "saved" to "sparad",
        "plan" to "plan",
        "What FTW plans, not measured." to "Det FTW planerar, inte uppmätt.",
        "What FTW forecasts, not measured." to "Det FTW förutser, inte uppmätt.",
        "Tomorrow" to "Imorgon",
        "48 h" to "48 h",
        "Ahead" to "Framåt",
        "Today: made %@" to "Idag: producerat %@",
        "Today: charged %@ · discharged %@" to "Idag: laddat %@ · laddat ur %@",
        "Today: used %@" to "Idag: använt %@",
        "Today: bought %@ · sold %@" to "Idag: köpt %@ · sålt %@",
        "Today: charged %@" to "Idag: laddat %@",
        "48 h: made %@" to "48 h: producerat %@",
        "48 h: charged %@ · discharged %@" to "48 h: laddat %@ · laddat ur %@",
        "48 h: used %@" to "48 h: använt %@",
        "48 h: bought %@ · sold %@" to "48 h: köpt %@ · sålt %@",
        "48 h: charged %@" to "48 h: laddat %@",
        "%@ not recorded" to "%@ saknas",
        // History's rows: the same day without "Today:", which the tab says.
        "Made %@" to "Producerat %@",
        "Charged %@ · discharged %@" to "Laddat %@ · laddat ur %@",
        "Used %@" to "Använt %@",
        "Bought %@ · sold %@" to "Köpt %@ · sålt %@",
        "Charged %@" to "Laddat %@",
        "Opens what your home saved." to "Öppnar vad hemmet har sparat.",
        "Opens this day's chart." to "Öppnar dagens diagram.",
        "Opens today's chart." to "Öppnar dagens diagram.",
        "Not read yet" to "Inte läst än",
        // History's Week and Month (HistoryPeriod, PeriodEnergy).
        "so far" to "hittills",
        "Nothing recorded" to "Inget registrerat",
        "1 day" to "1 dag",
        "%@ days" to "%@ dagar",
        "%@ with gaps" to "%@ med luckor",
        "%@ still to read" to "%@ kvar att läsa",
        "Previous month" to "Föregående månad",
        "Next month" to "Nästa månad",
        "Saved in %@" to "Sparat i %@",
        "THE BOX COUNTS THIS MONTH ONLY" to "BOXEN RÄKNAR BARA DEN HÄR MÅNADEN",
        "Update FTW on your box to see weeks and months." to "Uppdatera FTW på boxen för att se veckor och månader.",
        "Update FTW on your box to see months this far back." to "Uppdatera FTW på boxen för att se så gamla månader.",
        "Your box keeps no history." to "Boxen sparar ingen historik.",
        "No history yet. Your box is out of reach." to "Ingen historik än. Boxen går inte att nå.",
        "Not up to date. Your box is out of reach." to "Inte uppdaterat. Boxen går inte att nå.",
        "From FTW Cloud · up to %@" to "Från FTW Cloud · fram till %@",
        "Your box can't send its history right now. Still trying." to "Boxen kan inte skicka sin historik just nu. Försöker igen.",
        "Couldn't get the plan from your box. Still trying." to "Fick ingen plan från boxen. Försöker igen.",
        "Your box couldn't plan ahead just now, so it runs on safe defaults." to "Boxen kunde inte planera framåt just nu, så den kör på säkra standardval.",
        "No plan for the hours ahead yet." to "Ingen plan för de kommande timmarna än.",
        "No forecast for the hours ahead yet." to "Ingen prognos för de kommande timmarna än.",
        "Charges at up to %@ until %@, %@." to "Laddar med upp till %@ till %@, %@.",
        "Gives the home up to %@ until %@, %@." to "Ger hemmet upp till %@ till %@, %@.",
        "Rests until %@, %@." to "Vilar till %@, %@.",
        "Then charges, %@." to "Sedan laddar batteriet, %@.",
        "Then discharges, %@." to "Sedan laddar batteriet ur, %@.",
        "Then rests." to "Sedan vilar batteriet.",
        "Expects to buy %@ and sell %@ over the next 12 hours." to "Räknar med att köpa %@ och sälja %@ de närmaste 12 timmarna.",
        "Expects to buy %@ over the next 12 hours." to "Räknar med att köpa %@ de närmaste 12 timmarna.",
        "Expects the sun to make %@ in the next 12 hours." to "Räknar med att solen ger %@ de närmaste 12 timmarna.",
        "No sun expected in the next 12 hours." to "Ingen sol väntas de närmaste 12 timmarna.",
        "Expects the home to use %@ in the next 12 hours." to "Räknar med att hemmet använder %@ de närmaste 12 timmarna.",
        "power costs less" to "elen kostar mindre",
        "power costs more" to "elen kostar mer",
        "spare solar" to "solen ger överskott",
        "holding the grid limit" to "håller effekttaket",
        "keeping a reserve" to "behåller en reserv",
        "selling pays" to "det lönar sig att sälja",
        "nothing to gain" to "inget att vinna",
        "Charges %@–%@, %@ in all." to "Laddar %@–%@, %@ totalt.",
        "No charging planned in the next 12 hours." to "Ingen laddning planerad de närmaste 12 timmarna.",
        // Price
        "Price now" to "Elpris nu",
        "Prices ahead" to "Priser framåt",
        "Cheapest 2 h: %@–%@ · %@" to "Billigast 2 h: %@–%@ · %@",
        // The plan view
        "Opens the plan." to "Öppnar planen.",
        "Opens the price ahead." to "Öppnar elpriset framåt.",
        "Dial" to "Tavla",
        "battery level" to "batteriets nivå",
        "sun forecast" to "solprognos",
        "%@ with the forecast" to "%@ med prognosen",
        "Lanes" to "Banor",
        "Show the plan as" to "Visa planen som",
        "Swipe up or down to move an hour." to "Svep uppåt eller nedåt för att flytta en timme.",
        "Battery charges" to "Batteriet laddar",
        "Battery discharges" to "Batteriet laddar ur",
        "Cheapest" to "Billigast",
        "Reading the plan from your box…" to "Läser planen från boxen …",
        "Planned %@" to "Planerad %@",
        "%@ more later" to "%@ till senare",
        "up to %@" to "upp till %@",
        "%@ on average" to "%@ i snitt",
        "now" to "nu",
        // The car
        "Charging" to "Laddning",
        "Goal, level and Charge now" to "Mål, nivå och Ladda nu",
        "Let the battery sell to the grid when it pays" to "Låt batteriet sälja till elnätet när det lönar sig",
        "A manual mode runs until you choose another." to "Ett manuellt läge gäller tills du väljer ett annat.",
        "Home" to "Hemmet",
        "dark" to "mörkt",
        "%@ · home" to "%@ · hemmet",
        "not live" to "inte live",
        "live" to "live",
        "Opens live readings, history and the plan." to "Öppnar livevärden, historik och plan.",
        "%@ old" to "%@ gammal",
        "Reading from %@" to "Mätning från %@",
        // Mode
        "Mode" to "Läge",
        // VoiceOver, for a car level FTW assumes.
        "about %@" to "ungefär %@",
        "Mode: %@" to "Läge: %@",
        "Change" to "Byt",
        "Change mode" to "Byt läge",
        "Swipe up or down to change the style." to "Svep uppåt eller nedåt för att byta stil.",
        "No goal" to "Inget mål",
        "How your home is run" to "Så styrs ditt hem",
        "Manual" to "Manuellt",
        "Planning style" to "Planeringsstil",
        "Not confirmed" to "Inte bekräftat",
        "Waiting for your box. You can choose when it answers." to "Väntar på boxen. Du kan välja när den svarar.",
        "Try again" to "Försök igen",
        "This phone is offline" to "Telefonen är offline",
        // What a chart says under the finger.
        "fetching…" to "hämtas …",
        "no data" to "ingen data",
        "%@ so far" to "%@ hittills",
        "↑ %@ ↓ %@ so far" to "↑ %@ ↓ %@ hittills",
        "↑ %@ ↓ %@" to "↑ %@ ↓ %@",
        "average %@" to "i snitt %@",
        "forecast %@" to "prognos %@",
        "nothing planned" to "inget planerat",
        "charged %@" to "laddade %@",
        "Electricity price" to "Elpris",
        "No prices ahead yet." to "Inga priser framåt än.",
        "Reading the prices from your box…" to "Läser priserna från boxen …",
        "Cheapest %@ · %@ on average" to "Billigast %@ · %@ i snitt",
        "avg %@" to "snitt %@",
        "Nothing planned then" to "Inget planerat då",
        "Now · %@" to "Nu · %@",
        "not charging" to "laddar inte",
        "Time" to "Tid",
        "Power" to "Effekt",
        "At home, open your box's FTW dashboard, then Settings → FTW app → Show pairing code." to "Öppna boxens FTW-dashboard hemma och välj Settings → FTW app → ”Show pairing code”.",
        "Can't see Show pairing code? Turn on Let the FTW app connect to this box, save, and restart the box first." to "Ser du inte ”Show pairing code”? Slå först på ”Let the FTW app connect to this box”, spara och starta om boxen.",
        "Status" to "Status",
        "Shows whether FTW is in control, and how it knows." to "Visar om FTW styr, och hur det vet det.",
        // The control sheet
        "Readings" to "Mätvärden",
        "Read from your box at %@." to "Läst från boxen kl. %@.",
        "Your box sends no more detail to this phone." to "Boxen skickar inga fler detaljer till den här telefonen.",
        "Simulated on this phone" to "Simulerade i telefonen",
        "Pair a home" to "Parkoppla ett hem",
        "Homes, settings and about." to "Hem, inställningar och om appen.",
        // Which price the app shows
        "Price shown" to "Priset som visas",
        "With grid fee and tax" to "Med nätavgift och skatt",
        "With VAT" to "Med moms",
        "Your box does not say its VAT rate yet, so FTW shows the price it has and says which." to "Boxen anger inte sin moms än, så FTW visar det pris den har och säger vilket.",
        "The widgets and the watch show it too." to "Widgetarna och klockan visar det också.",
        // History's price row, and the price screen behind now
        "Opens this day's prices." to "Visar dygnets priser.",
        "%@ · average" to "%@ · snitt",
        "No prices for this time." to "Inga priser för den tiden.",
        "Drag to move through time." to "Dra för att flytta i tiden.",
        // The devices on the home's network, set up after pairing
        // (DeviceSetupModel, DeviceSetupView), and Settings' row that
        // opens the look again.
        "Your box can't look for devices yet." to "Boxen kan inte leta efter enheter än.",
        "The box looked on your home network and did not recognise an inverter, a meter or a charger." to "Boxen sökte i hemmets nätverk och kände inte igen en växelriktare, en mätare eller en laddare.",
        "On your home Wi-Fi, the page asks for the code printed on the box, ten letters and digits. A passkey does not set a house password, so use that code." to "På hemmets Wi-Fi frågar sidan efter koden som står på boxen, tio bokstäver och siffror. En passkey sätter inget huslösenord, så använd den koden.",
        "Add a device" to "Lägg till en enhet",
        "Look again" to "Leta igen",
        "Open the box's page" to "Öppna boxens sida",
        "Which device is it?" to "Vilken enhet är det?",
        "Search" to "Sök",
        "Address on the home network" to "Adress i hemmets nätverk",
        "Port" to "Port",
        "Unit ID" to "Unit ID",
        "Usually 1." to "Vanligtvis 1.",
        "Usually 502." to "Vanligtvis 502.",
        "Usually 502. If it does not answer, try 6607." to "Vanligtvis 502. Om den inte svarar, prova 6607.",
        "Use port %@" to "Använd port %@",
        "Inverter and battery" to "Växelriktare och batteri",
        "Not recognised yet" to "Inte igenkänd än",
        "Enter an address on the home network, such as 192.168.1.50." to "Ange en adress i hemmets nätverk, till exempel 192.168.1.50.",
        "Port is a whole number from 1 to 65535. 502 is usual." to "Port är ett heltal från 1 till 65535. 502 är det vanliga.",
        "Unit ID is a whole number from 0 to 247. 1 is usual." to "Unit ID är ett heltal från 0 till 247. 1 är det vanliga.",
        "Your box has no list of devices to add by hand." to "Boxen har ingen lista med enheter att lägga till för hand.",
        "FTW reads this device. It does not steer it yet." to "FTW läser den här enheten. Den styr den inte än.",
        "Huawei SUN2000 and its LUNA2000 battery are read through the Smart Dongle on the home Wi-Fi." to "Huawei SUN2000 och dess LUNA2000-batteri läses via Smart Dongle på hemmets Wi-Fi.",
        "In the FusionSolar app, open the dongle and set Modbus TCP to Enable (unrestricted)." to "Öppna dongeln i FusionSolar-appen och sätt Modbus TCP till Enable (unrestricted).",
        "The address is the dongle's address on the home Wi-Fi." to "Adressen är dongelns adress på hemmets Wi-Fi.",
        "Port 502 is usual. If it does not answer, try 6607. Unit ID is 1." to "Port 502 är det vanliga. Om den inte svarar, prova 6607. Unit ID är 1.",
        "A Solis inverter is read through its Wi-Fi or LAN logger, plugged into the inverter." to "En Solis-växelriktare läses via dess Wi-Fi- eller LAN-logger, som sitter i växelriktaren.",
        "Connect the logger's network cable to the router. It answers on port 502. Unit ID is 1." to "Anslut loggerns nätverkskabel till routern. Den svarar på port 502. Unit ID är 1.",
        "The address is the device on the home network. Port 502 and unit ID 1 are usual. Modbus TCP has to be on at the device." to "Adressen är enheten i hemmets nätverk. Port 502 och unit ID 1 är det vanliga. Modbus TCP måste vara påslaget på enheten.",
        "The Huawei dongle at %@ did not answer. In the FusionSolar app, set Modbus TCP on the dongle to Enable (unrestricted). Try port 502, then 6607. Unit ID is 1." to "Huawei-dongeln på %@ svarade inte. Sätt Modbus TCP på dongeln till Enable (unrestricted) i FusionSolar-appen. Prova port 502, sedan 6607. Unit ID är 1.",
        "The Solis logger at %@ did not answer. Plug its network cable into the router and check that the logger is on. Port 502, unit ID 1." to "Solis-loggern på %@ svarade inte. Sätt dess nätverkskabel i routern och kontrollera att loggern är på. Port 502, unit ID 1.",
        "One moment…" to "Ett ögonblick…",
        "Your box could not look at the network. Try again." to "Boxen kunde inte söka i nätverket. Försök igen.",
        "Your box took too long to look. Try again." to "Boxen tog för lång tid på sig att söka. Försök igen.",
        "A device" to "En enhet",
        "That didn't work. Try again." to "Det gick inte. Försök igen.",
        "%@ at %@ did not answer. Check that it is on and that Modbus TCP is turned on, then try again." to
            "%@ på %@ svarade inte. Kontrollera att den är på och att Modbus TCP är påslaget, och försök sedan igen.",
        "Charger" to "Laddare",
        "Your devices" to "Dina enheter",
        "Looking for devices on your network…" to "Letar efter enheter i ditt nätverk…",
        "This can take up to a minute." to "Det kan ta upp till en minut.",
        "Found on your network" to "Hittad i ditt nätverk",
        "%@ of %@" to "%@ av %@",
        "Add" to "Lägg till",
        "Skip" to "Hoppa över",
        "Trying…" to "Provar…",
        "Adding…" to "Lägger till…",
        "Measures the whole home" to "Mäter hela hemmet",
        "The meter where the home meets the grid." to "Mätaren där hemmet möter elnätet.",
        "Go to my home" to "Till mitt hem",
        "Set up later" to "Gör det senare",
        "Added" to "Tillagd",
        "Skipped" to "Hoppade över",
        "Already set up" to "Redan tillagd",
        "No devices found" to "Inga enheter hittades",
        "%@ more answered that FTW does not know yet." to "%@ till svarade som FTW inte känner till än.",
        "Your home is set up." to "Ditt hem är klart.",
        "Turn on the plan" to "Slå på planen",
        "FTW charges your battery when power is cheap and uses it when power costs more." to
            "FTW laddar batteriet när elen är billig och använder det när elen kostar mer.",
        "Price area" to "Elområde",
        "Main fuse" to "Huvudsäkring",
        "Choose" to "Välj",
        "Not in the list" to "Finns inte i listan",
        "%@ A, 3 phases" to "%@ A, 3 faser",
        "%@ A, 1 phase" to "%@ A, 1 fas",
        "Your network contract says which fuse you have. FTW never sells from the battery unless you allow it." to
            "Säkringen står i ditt elnätsavtal. FTW säljer aldrig från batteriet om du inte tillåter det.",
        "Turning on…" to "Slår på…",
        "The box saves this and restarts. It takes about half a minute." to "Boxen sparar och startar om. Det tar ungefär en halv minut.",
        "Later" to "Senare",
        "The box could not read your meter, so it only measures for now. Try again." to
            "Boxen kunde inte läsa din mätare, så den bara mäter tills vidare. Försök igen.",
        "Your box took too long. Try again." to "Boxen tog för lång tid på sig. Försök igen.",
        "Look for devices" to "Leta efter enheter",
        // The months, as History names them
        "January" to "januari",
        "February" to "februari",
        "March" to "mars",
        "April" to "april",
        "May" to "maj",
        "June" to "juni",
        "July" to "juli",
        "August" to "augusti",
        "September" to "september",
        "October" to "oktober",
        "November" to "november",
        "December" to "december",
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
