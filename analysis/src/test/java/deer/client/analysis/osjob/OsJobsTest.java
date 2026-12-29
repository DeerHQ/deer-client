package deer.client.analysis.osjob;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.schedule.Schedule;
import java.io.StringReader;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

class OsJobsTest {
    private static final Path HOME = Path.of("/home/utente");
    private static final Path CONFIG = Path.of("/home/utente/.config/deer-client");
    // Il percorso si scrive come lo scrive la macchina dei test: su Windows ha le barre rovesciate.
    private static final Path LOG = Path.of("/tmp/log.txt");
    private static final List<String> COMMAND = List.of("/opt/Deer Client/bin/deer-client", "--cli", "run", "--task",
            "Notte \"grande\" & 100%");

    private static OsJobs.JobSpec spec(Schedule s) {
        return new OsJobs.JobSpec("a1b2", "Notte & giorno", COMMAND, s, LOG);
    }

    private static Document xml(String text) throws Exception {
        var f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        String body = text.replaceFirst("<\\?xml[^>]*\\?>", "");
        return f.newDocumentBuilder().parse(new InputSource(new StringReader(body)));
    }

    @Test
    void ilPlistDiLaunchdEXmlValidoConGliArgomentiInteri() throws Exception {
        OsJobs.OsJob job = OsJobs.generate(OsJobs.Os.MACOS, spec(Schedule.weekly(List.of(DayOfWeek.MONDAY,
                DayOfWeek.SUNDAY), LocalTime.of(2, 30))), HOME, CONFIG);
        var file = job.files().getFirst();
        assertEquals(HOME.resolve("Library/LaunchAgents/deer.client.job.a1b2.plist"), file.path());
        Document d = xml(file.content());
        var strings = d.getElementsByTagName("string");
        assertEquals("deer.client.job.a1b2", strings.item(0).getTextContent());
        assertEquals("Notte \"grande\" & 100%", strings.item(5).getTextContent());
        assertTrue(file.content().contains("<key>Weekday</key>\n      <integer>1</integer>"), file.content());
        assertTrue(file.content().contains("<key>Weekday</key>\n      <integer>0</integer>"), file.content());
        assertEquals(List.of(List.of("launchctl", "load", "-w", file.path().toString())), job.install());
    }

    @Test
    void ogniNMinutiDiventaUnIntervalloInSecondi() {
        String plist = OsJobs.generate(OsJobs.Os.MACOS, spec(Schedule.everyMinutes(15)), HOME, CONFIG).files()
                .getFirst().content();
        assertTrue(plist.contains("<key>StartInterval</key>\n  <integer>900</integer>"), plist);
    }

    @Test
    void ilCronSiEspandeNegliIntervalliDiCalendario() {
        var entries = OsJobs.calendarEntries(Schedule.cron("0,30 9 * * 1-5"));
        assertEquals(10, entries.size());
        assertThrows(IllegalArgumentException.class, () -> OsJobs.calendarEntries(Schedule.cron("*/2 */2 * * *")));
        // Giorno del mese o della settimana: le due liste si sommano.
        assertEquals(3, OsJobs.calendarEntries(Schedule.cron("0 8 1,15 * SAT")).size());
    }

    /** Con {@code /F} lo stesso nome sostituirebbe la prima registrazione, e toglierne una le toglierebbe tutte e due. */
    @Test
    void duePianificazioniDellaStessaAttivitaHannoNomiWindowsDiversi() {
        OsJobs.OsJob morning = OsJobs.generate(OsJobs.Os.WINDOWS, new OsJobs.JobSpec("a1", "Pausa", COMMAND,
                Schedule.daily(LocalTime.of(8, 0)), null), HOME, CONFIG);
        OsJobs.OsJob evening = OsJobs.generate(OsJobs.Os.WINDOWS, new OsJobs.JobSpec("b2", "Pausa", COMMAND,
                Schedule.daily(LocalTime.of(18, 0)), null), HOME, CONFIG);
        assertEquals("Deer Client\\Pausa a1", morning.install().getFirst().get(3));
        assertEquals("Deer Client\\Pausa b2", evening.install().getFirst().get(3));
        assertEquals(List.of("schtasks", "/Delete", "/TN", "Deer Client\\Pausa a1", "/F"),
                morning.uninstall().getFirst());
    }

    @Test
    void lXmlDiWindowsHaIlTriggerEGliArgomentiQuotati() throws Exception {
        OsJobs.OsJob job = OsJobs.generate(OsJobs.Os.WINDOWS, spec(Schedule.daily(LocalTime.of(3, 5))), HOME, CONFIG);
        var file = job.files().getFirst();
        assertEquals(CONFIG.resolve("jobs/a1b2.xml"), file.path());
        assertEquals("UTF-16", file.charset().name());
        Document d = xml(file.content());
        assertEquals("2026-01-01T03:05:00", d.getElementsByTagName("StartBoundary").item(0).getTextContent());
        assertEquals(1, d.getElementsByTagName("ScheduleByDay").getLength());
        assertEquals("/opt/Deer Client/bin/deer-client", d.getElementsByTagName("Command").item(0).getTextContent());
        assertEquals("--cli run --task \"Notte \\\"grande\\\" & 100%\"",
                d.getElementsByTagName("Arguments").item(0).getTextContent());
        assertEquals(List.of("schtasks", "/Create", "/TN", "Deer Client\\Notte & giorno a1b2", "/XML",
                file.path().toString(), "/F"), job.install().getFirst());
        Document weekly = xml(OsJobs.generate(OsJobs.Os.WINDOWS, spec(Schedule.cron("15 6,18 * * MON,FRI")), HOME,
                CONFIG).files().getFirst().content());
        assertEquals(2, weekly.getElementsByTagName("CalendarTrigger").getLength());
        assertEquals(2, weekly.getElementsByTagName("Monday").getLength());
        Document every = xml(OsJobs.generate(OsJobs.Os.WINDOWS, spec(Schedule.everyMinutes(10)), HOME, CONFIG)
                .files().getFirst().content());
        assertEquals("PT10M", every.getElementsByTagName("Interval").item(0).getTextContent());
        assertThrows(IllegalArgumentException.class, () -> OsJobs.generate(OsJobs.Os.WINDOWS,
                spec(Schedule.cron("0 0 1 * MON")), HOME, CONFIG));
    }

    @Test
    void gliArgomentiDiWindowsSeguonoLeRegoleDiCommandLineToArgv() {
        assertEquals("semplice", OsJobs.windowsArgument("semplice"));
        assertEquals("\"\"", OsJobs.windowsArgument(""));
        assertEquals("\"C:\\cartella con spazi\\\\\"", OsJobs.windowsArgument("C:\\cartella con spazi\\"));
        assertEquals("\"a\\\\\\\"b\"", OsJobs.windowsArgument("a\\\"b"));
    }

    @Test
    void ilTimerSystemdEIlServizioConLaRigaDiCrontab() {
        OsJobs.OsJob job = OsJobs.generate(OsJobs.Os.LINUX, spec(Schedule.weekly(List.of(DayOfWeek.MONDAY,
                DayOfWeek.FRIDAY), LocalTime.of(7, 0))), HOME, CONFIG);
        assertEquals(2, job.files().size());
        String service = job.files().get(0).content();
        String timer = job.files().get(1).content();
        assertEquals(HOME.resolve(".config/systemd/user/deer-client-a1b2.timer"), job.files().get(1).path());
        assertTrue(service.contains("ExecStart=\"/opt/Deer Client/bin/deer-client\" \"--cli\" \"run\" \"--task\" "
                + "\"Notte \\\"grande\\\" & 100%%\""), service);
        assertTrue(timer.contains("OnCalendar=Mon,Fri *-*-* 07:00:00"), timer);
        assertTrue(timer.contains("Unit=deer-client-a1b2.service"), timer);
        assertEquals("0 7 * * 1,5 '/opt/Deer Client/bin/deer-client' '--cli' 'run' '--task' "
                + "'Notte \"grande\" & 100\\%' >> '" + LOG + "' 2>&1", job.crontabLine());
        assertEquals(List.of("systemctl", "--user", "enable", "--now", "deer-client-a1b2.timer"),
                job.install().get(1));
    }

    @Test
    void ilPassoDopoLAsteriscoLimitaIGiorniInTuttiIFile() {
        for (OsJobs.Os os : OsJobs.Os.values()) {
            assertEquals(OsJobs.generate(os, spec(Schedule.cron("0 8 1-31/2 * *")), HOME, CONFIG).files(),
                    OsJobs.generate(os, spec(Schedule.cron("0 8 */2 * *")), HOME, CONFIG).files(), os.name());
            assertEquals(OsJobs.generate(os, spec(Schedule.cron("0 8 * * 0,2,4,6")), HOME, CONFIG).files(),
                    OsJobs.generate(os, spec(Schedule.cron("0 8 * * */2")), HOME, CONFIG).files(), os.name());
        }
    }

    @Test
    void soloILunediDeiGiorniDispariRichiedeEntrambiIVincoli() {
        Schedule s = Schedule.cron("0 8 */2 * MON");
        assertEquals(List.of("Mon *-*-01,03,05,07,09,11,13,15,17,19,21,23,25,27,29,31 08:00:00"),
                OsJobs.onCalendar(s));
        assertThrows(IllegalArgumentException.class, () -> OsJobs.calendarEntries(s));
        assertThrows(IllegalArgumentException.class, () -> OsJobs.windowsTriggers(s));
    }

    /** Lo schema di Windows ammette 48 trigger: oltre si dice subito, non quando si registra. */
    @Test
    void suWindowsOltreQuarantottoOrariAlGiornoIlJobSiRifiuta() {
        assertEquals(48, OsJobs.windowsTriggers(Schedule.cron("*/30 * * * *")).size());
        var e = assertThrows(IllegalArgumentException.class,
                () -> OsJobs.windowsTriggers(Schedule.cron("*/15 * * * *")));
        assertTrue(e.getMessage().contains("96") && e.getMessage().contains("48"), e.getMessage());
        assertEquals(1, OsJobs.windowsTriggers(Schedule.everyMinutes(15)).size());
    }

    @Test
    void ilCronDiventaOnCalendarEUnaDoppiaRigaQuandoServe() {
        assertEquals(List.of("*-*-* 03,15:00,30:00"), OsJobs.onCalendar(Schedule.cron("0,30 3,15 * * *")));
        assertEquals(List.of("*-01-01,15 08:00:00", "Sat *-01-* 08:00:00"),
                OsJobs.onCalendar(Schedule.cron("0 8 1,15 1 6")));
        String timer = OsJobs.generate(OsJobs.Os.LINUX, spec(Schedule.everyMinutes(7)), HOME, CONFIG).files().get(1)
                .content();
        assertTrue(timer.contains("OnActiveSec=7min\nOnUnitActiveSec=7min"), timer);
        assertEquals("", OsJobs.generate(OsJobs.Os.LINUX, spec(Schedule.everyMinutes(7)), HOME, CONFIG)
                .crontabLine());
    }

    @Test
    void nessunFileContieneSegreti() {
        for (OsJobs.Os os : OsJobs.Os.values()) {
            for (var f : OsJobs.generate(os, spec(Schedule.daily(LocalTime.NOON)), HOME, CONFIG).files()) {
                String lower = f.content().toLowerCase(java.util.Locale.ROOT);
                assertFalse(lower.contains("password") || lower.contains("secret") || lower.contains("token"), f.path()
                        .toString());
            }
        }
        assertThrows(IllegalArgumentException.class, () -> new OsJobs.JobSpec("con spazi", "x", COMMAND,
                Schedule.daily(LocalTime.NOON), null));
    }
}
