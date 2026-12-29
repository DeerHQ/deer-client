package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.composite.CompositeRunner;
import deer.client.analysis.composite.CompositeStore;
import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.composite.RunHistory;
import deer.client.analysis.composite.RunRecord;
import deer.client.analysis.dashboard.Dashboard;
import deer.client.analysis.dashboard.DashboardStore;
import deer.client.analysis.dashboard.ReadOnlySql;
import deer.client.analysis.dashboard.Tile;
import deer.client.analysis.quality.QualityHistory;
import deer.client.analysis.quality.QualityRule;
import deer.client.analysis.quality.QualityRuleSet;
import deer.client.analysis.quality.QualityRun;
import deer.client.analysis.quality.QualityRunner;
import deer.client.analysis.quality.QualitySettings;
import deer.client.analysis.quality.QualityStore;
import deer.client.analysis.schedule.Schedule;
import deer.client.app.automation.AutomationTexts;
import deer.client.app.automation.TaskEngine;
import deer.client.app.automation.WriteGuard;
import deer.client.app.cli.Cli;
import deer.client.app.cli.CliContext;
import deer.client.app.privacy.Presentation;
import deer.client.app.tools.ImportFromToolDialog;
import deer.client.app.tools.SavedTasks;
import deer.client.app.tools.TransferJobs;
import deer.client.app.widgets.JsonDocument;
import deer.client.app.widgets.JsonFormatter;
import deer.client.connections.ConnectionStore;
import deer.client.connections.importers.ImportFormats;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.ReadOnlyMode;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.engine.TableCopy;
import deer.client.engine.TextRows;
import deer.client.platform.AppDirectories;
import deer.client.platform.common.SessionCredentialStore;
import deer.client.sql.SqlFlavor;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * I testi che erano scritti nel codice: il nome del JDBC generico,
 * i rifiuti e i messaggi delle attività automatiche, gli errori del JSON,
 * pianificatore, qualità dei dati, dashboard e trasferimenti seguono la lingua
 * dell'interfaccia. La riga di comando resta in italiano, e ciò che è salvato
 * su disco si legge come prima.
 */
class TestiSpostatiTest {

    @AfterEach
    void ripristina() {
        ReadOnlyMode.reset();
        I18n.init("it");
    }

    @Test
    void ilJdbcGenericoHaIlNomeNellaLinguaEQuelloDelDriverNonCambia() {
        Map<String, String> names = Map.of("it", "JDBC generico", "en", "Generic JDBC", "es", "JDBC genérico",
                "fr", "JDBC générique", "de", "Generic JDBC", "pt", "JDBC genérico");
        PluginRegistry plugins = PluginRegistry.load();
        DatabasePlugin generic = plugins.byId(PluginRegistry.GENERIC_ID).orElseThrow();
        DatabasePlugin sqlite = plugins.byId("sqlite").orElseThrow();
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            assertEquals(names.get(lang), PluginNames.of(generic), lang);
            assertEquals("SQLite", PluginNames.of(sqlite), lang);
            // La nota della finestra di connessione nomina il database con le stesse parole.
            assertTrue(I18n.t("conn.driver.note").contains(names.get(lang)), lang);
        }
        assertEquals("JDBC generico", generic.displayName());
    }

    @Test
    void iRifiutiSeguonoLaLinguaEBloccanoLeStesseCose() {
        ConnectionProfile dev = profile("Negozio", Environment.DEV, false);
        ConnectionProfile prod = profile("Negozio PROD", Environment.PROD, false);
        ConnectionProfile reading = profile("Archivio", Environment.DEV, true);
        List<String> update = List.of("UPDATE t SET a = 1 WHERE id = 2");
        List<String> drop = List.of("DROP TABLE t");
        Map<String, List<String>> texts = new java.util.HashMap<>();
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            List<String> said = new ArrayList<>();
            said.add(WriteGuard.refusal(reading, update, deer.client.sql.SqlFlavor.STANDARD, true).orElseThrow());
            said.add(WriteGuard.refusal(prod, update, deer.client.sql.SqlFlavor.STANDARD, false).orElseThrow());
            said.add(WriteGuard.refusal(dev, drop, deer.client.sql.SqlFlavor.STANDARD, false).orElseThrow());
            assertTrue(WriteGuard.refusal(dev, update, deer.client.sql.SqlFlavor.STANDARD, false).isEmpty(), lang);
            assertTrue(WriteGuard.refusal(prod, update, deer.client.sql.SqlFlavor.STANDARD, true).isEmpty(), lang);
            assertTrue(WriteGuard.refusal(prod, List.of("SELECT 1"), deer.client.sql.SqlFlavor.STANDARD, false).isEmpty(), lang);
            ReadOnlyMode.set(true);
            said.add(WriteGuard.refusal(dev, update, deer.client.sql.SqlFlavor.STANDARD, true).orElseThrow());
            // Il rifiuto nomina l'interruttore come lo chiama la barra di stato.
            assertTrue(said.getLast().contains(I18n.t("readonly.status")), said.getLast());
            assertTrue(WriteGuard.refusal(dev, List.of("SELECT 1"), deer.client.sql.SqlFlavor.STANDARD, true).isEmpty(), lang);
            ReadOnlyMode.reset();
            assertTrue(said.get(0).contains("Archivio"), said.get(0));
            assertTrue(said.get(1).contains("PROD") && said.get(1).contains("--yes-i-know"), said.get(1));
            assertTrue(said.get(2).contains("DROP") && said.get(2).contains("--yes-i-know"), said.get(2));
            texts.put(lang, said);
        }
        assertAllDifferentFromItalian(texts);
    }

    @Test
    void ilRegistroDiUnAttivitaSegueLaLingua(@TempDir Path dir) throws Exception {
        AppDirectories dirs = home(dir);
        SavedTasks saved = new SavedTasks(dirs.config());
        saved.save(new SavedTasks.Task("Clienti", SavedTasks.Kind.EXPORT, "dev",
                List.of(new SavedTasks.TableRef(null, null, "clienti")), "CSV", dir.resolve("export").toString(), "",
                "", "", false, 500));
        Map<String, List<String>> texts = new java.util.HashMap<>();
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            List<String> said = new ArrayList<>();
            try (CliContext ctx = new CliContext(dirs, new SessionCredentialStore(), null)) {
                TaskEngine engine = new TaskEngine(ctx::byId, ctx::open, saved, 100, 100, false);
                ConnectionProfile p = engine.profile("dev");
                engine.runScript(p, "", null, said::add);
                engine.runScript(p, "UPDATE clienti SET nome = nome WHERE id = 1; SELECT * FROM clienti;",
                        dir.resolve("out-" + lang + ".csv"), said::add);
                assertEquals(1, engine.runScript(p, "UPDATE manca SET nome = nome WHERE id = 1;", null, said::add).failed());
                said.add(engine.runSaved(saved.all().getFirst(), said::add));
                said.add(assertThrows(IOException.class, () -> engine.saved("manca")).getMessage());
                said.add(assertThrows(IOException.class, () -> engine.profile("manca")).getMessage());
            }
            assertTrue(said.stream().anyMatch(s -> s.startsWith("[1/1] ")), said.toString());
            texts.put(lang, said.stream().map(s -> s.replaceAll("\\d+ ms", "N ms")
                    .replace("out-" + lang, "out")).toList());
        }
        assertEquals("Lo script è vuoto", texts.get("it").getFirst());
        assertEquals("[1/2] ok, 1 riga in N ms", texts.get("it").get(1));
        assertAllDifferentFromItalian(texts);
    }

    @Test
    void unFileDelleAttivitaTroppoNuovoSiDiceNellaLingua(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("tasks.json"), "{\"format\":99,\"tasks\":[]}");
        Map<String, List<String>> texts = new java.util.HashMap<>();
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            String said = assertThrows(IOException.class, () -> new SavedTasks(dir).all()).getMessage();
            assertTrue(said.contains("tasks.json"), said);
            texts.put(lang, List.of(said));
        }
        assertAllDifferentFromItalian(texts);
    }

    @Test
    void gliErroriDelJsonSeguonoLaLingua() {
        List<String> wrong = List.of("[1] x", "", "?", "{a}", "{\"a\" 1}", "{\"a\":1 2}", "[1 2]", "\"a", "\"\u0001\"",
                "\"\\u12\"", "\"\\q\"", "-", "1.", "1e", "tru", "[".repeat(JsonFormatter.MAX_DEPTH + 1));
        Map<String, List<String>> texts = new java.util.HashMap<>();
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            List<String> said = new ArrayList<>();
            for (String bad : wrong) {
                String message = assertThrows(JsonFormatter.JsonException.class,
                        () -> JsonFormatter.prettyPrint(bad, 2), bad).getMessage();
                assertTrue(!message.contains("json."), "chiave non tradotta: " + message);
                said.add(message);
            }
            texts.put(lang, said);
        }
        assertEquals("Carattere inatteso '?' (posizione 0)", texts.get("it").get(2));
        assertAllDifferentFromItalian(texts);
    }

    @Test
    void laRigaDiComandoRestaInItalianoAncheNeiTestiDivisiConLaFinestra(@TempDir Path dir) throws Exception {
        AppDirectories dirs = home(dir);
        Path script = Files.writeString(dir.resolve("drop.sql"), "DROP TABLE clienti;");
        I18n.init("fr");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = new Cli(() -> new CliContext(dirs, new SessionCredentialStore(), null),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8))
                .run(List.of("run", "--connection", "Negozio", "--script", script.toString()));
        String text = err.toString(StandardCharsets.UTF_8);
        assertEquals(Cli.REFUSED, code, text);
        assertTrue(text.contains("rifiutato: Lo script contiene istruzioni distruttive"), text);
    }

    @Test
    void ilRegistroDiUnAttivitaCompostaSegueLaLingua() {
        CompositeTask task = new CompositeTask("Notte", List.of(CompositeTask.Step.queryExport("c", "SELECT 1",
                "vendite.csv", true), CompositeTask.Step.waitFor(3), CompositeTask.Step.export("Clienti", false),
                CompositeTask.Step.transfer("Archivio", false)));
        Map<String, List<String>> texts = new java.util.HashMap<>();
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            AutomationTexts.RunTexts words = AutomationTexts.run();
            RunRecord run = new CompositeRunner((step, log) -> {
                throw new IllegalStateException("x");
            }, ms -> { }, Clock.systemUTC(), words).run(task, "manuale", () -> false, r -> { });
            // Il secondo passo è un'attesa; il terzo fallisce e ferma l'attività.
            List<String> said = new ArrayList<>(run.steps().get(0).log());
            said.add(run.steps().get(0).label());
            said.addAll(run.steps().get(1).log());
            assertEquals(said.getFirst(), words.firstFailure(), lang);
            assertTrue(run.steps().get(2).log().getFirst().contains("x"), lang);
            assertEquals(List.of(), run.steps().get(3).log(), lang);
            assertEquals("manuale", run.trigger(), "nel file resta l'identificatore");
            said.add(words.interrupted());
            texts.put(lang, said);
            if (lang.equals("it")) {
                // In italiano le righe sono quelle di prima.
                assertEquals(List.of("Errore: x", "Si continua con il passo successivo",
                        "Export della query in vendite.csv", "Attesa di 3 s", "Interrotto"), said);
                assertEquals(List.of("Export «Clienti»", "Copia «Archivio»"),
                        run.steps().subList(2, 4).stream().map(RunRecord.StepRun::label).toList());
                assertEquals("Script a.sql", AutomationTexts.step(CompositeTask.Step.script("c", "a.sql", false)));
            }
        }
        assertAllDifferentFromItalian(texts);
    }

    @Test
    void iFileScrittiPrimaSiLeggonoESiTraduceSoloCioCheSiMostra(@TempDir Path dir) throws Exception {
        // Come li scriveva la versione precedente.
        Files.writeString(dir.resolve("task-runs.json"), """
                {"format":1,"runs":[{"id":"r1","task":"Notte","trigger":"pianificata","startedMillis":1,
                 "endedMillis":2,"status":"FAILED","steps":[{"index":1,"label":"Script a.sql","status":"FAILED",
                 "startedMillis":1,"endedMillis":2,"log":["Errore: cartella mancante"]}]}]}
                """);
        Files.writeString(dir.resolve("quality-runs.json"), """
                {"format":1,"runs":[{"id":"q1","ruleSet":"Negozio","connectionId":"dev","trigger":"manuale",
                 "startedMillis":1,"endedMillis":2,"results":[{"ruleId":"a","rule":"t.c non è mai nullo",
                 "status":"OK","violations":0,"message":"Nessuna violazione","millis":1}]}]}
                """);
        String before = Files.readString(dir.resolve("task-runs.json"));
        Map<String, List<String>> texts = new java.util.HashMap<>();
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            RunRecord run = new RunHistory(dir).all().getFirst();
            QualityRun quality = new QualityHistory(dir).all().getFirst();
            assertEquals("pianificata", run.trigger());
            assertEquals("manuale", quality.trigger());
            // Le righe già registrate restano nella lingua in cui sono state scritte.
            assertEquals(List.of("Errore: cartella mancante"), run.steps().getFirst().log());
            assertEquals("Nessuna violazione", quality.results().getFirst().message());
            texts.put(lang, List.of(AutomationTexts.trigger(run.trigger())));
        }
        assertEquals(before, Files.readString(dir.resolve("task-runs.json")), "leggere non riscrive il file");
        assertEquals(List.of("pianificata"), texts.get("it"));
        assertEquals(List.of("scheduled"), texts.get("en"));
        assertAllDifferentFromItalian(texts);
        I18n.init("de");
        assertEquals("manuell", AutomationTexts.trigger("manuale"));
        assertEquals("cli", AutomationTexts.trigger("cli"));
        // Un'esecuzione registrata in tedesco salva gli stessi identificatori.
        QualityHistory history = new QualityHistory(dir);
        history.save(new QualityRun("q2", "Negozio", "dev", "pianificata", 3, 4, List.of()));
        String file = Files.readString(dir.resolve("quality-runs.json"));
        assertTrue(file.contains("\"pianificata\"") && file.contains("\"manuale\""), file);
    }

    @Test
    void laPianificazioneSiDescriveNellaLingua() {
        LocalTime time = LocalTime.of(9, 30);
        List<Schedule> schedules = List.of(Schedule.daily(time),
                Schedule.weekly(List.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), time), Schedule.everyMinutes(1),
                Schedule.everyMinutes(10080));
        Map<String, List<String>> texts = new java.util.HashMap<>();
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            texts.put(lang, schedules.stream().map(AutomationTexts::schedule).toList());
            assertTrue(AutomationTexts.schedule(Schedule.cron("0 2 * * *")).contains("0 2 * * *"), lang);
        }
        assertEquals(List.of("ogni giorno alle 09:30", "ogni lunedì, venerdì alle 09:30", "ogni minuto",
                "ogni 10080 minuti"), texts.get("it"));
        assertTrue(texts.get("de").get(1).contains("Montag, Freitag"), texts.get("de").get(1));
        assertAllDifferentFromItalian(texts);
    }

    @Test
    void gliEsitiDellaQualitaSeguonoLaLingua() {
        Clock clock = Clock.fixed(Instant.parse("2026-03-10T08:00:00Z"), ZoneOffset.UTC);
        Map<String, List<String>> texts = new java.util.HashMap<>();
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            List<String> said = new ArrayList<>();
            // Ogni risposta finta porta a un esito diverso.
            said.add(check(clock, List.of("0"), QualityRule.notNull("a", "t", "c")));
            said.add(check(clock, List.of("3"), QualityRule.notNull("a", "t", "c")));
            said.add(check(clock, List.of("3"), QualityRule.unique("a", "t", "c")));
            said.add(check(clock, List.of("3"), QualityRule.range("a", "t", "c", "0", "1")));
            said.add(check(clock, List.of("3"), QualityRule.foreignKey("a", "t", "c", "u", "id")));
            said.add(check(clock, List.of("abc"), QualityRule.regex("a", "t", "c", "[a-z]+")));
            said.add(check(clock, List.of("1"), QualityRule.regex("a", "t", "c", "[a-z]+")));
            said.add(check(clock, java.util.Collections.nCopies(QualityRunner.REGEX_LIMIT, "a"),
                    QualityRule.regex("a", "t", "c", "a")));
            said.add(check(clock, List.of(), QualityRule.freshness("a", "t", "c", 1)));
            said.add(check(clock, List.of("ieri"), QualityRule.freshness("a", "t", "c", 1)));
            said.add(check(clock, List.of("2026-03-10T07:00:00Z"), QualityRule.freshness("a", "t", "c", 24)));
            said.add(check(clock, List.of("2026-03-01T07:00:00Z"), QualityRule.freshness("a", "t", "c", 24)));
            said.add(check(clock, List.of(), QualityRule.customSql("a", "", "SELECT 1")));
            said.add(check(clock, List.of("1", "2"), QualityRule.customSql("a", "", "SELECT 1")));
            said.add(check(clock, java.util.Collections.nCopies(QualityRunner.CUSTOM_LIMIT, "1"),
                    QualityRule.customSql("a", "", "SELECT 1")));
            said.add(check(clock, java.util.Collections.singletonList(null), QualityRule.notNull("a", "t", "c")));
            said.add(check(clock, List.of("1"), QualityRule.customSql("a", "", "DELETE FROM t")));
            said.add(QualityRunner.failed(QualityRuleSet.of("X", "c", List.of()), "cli", clock,
                    AutomationTexts.quality(), "x").results().getFirst().rule());
            for (QualityRule rule : List.of(QualityRule.notNull("a", "t", "c"), QualityRule.unique("a", "t", "c"),
                    QualityRule.range("a", "t", "c", "", "5"), QualityRule.range("a", "t", "c", "1", ""),
                    QualityRule.range("a", "t", "c", "1", "5"), QualityRule.regex("a", "t", "c", "x"),
                    QualityRule.foreignKey("a", "t", "c", "u", "id"), QualityRule.freshness("a", "t", "c", 3),
                    QualityRule.customSql("a", "", "SELECT 1"))) {
                said.add(AutomationTexts.rule(rule));
                assertEquals(AutomationTexts.rule(rule), AutomationTexts.ruleName(rule), lang);
                assertEquals("Nome mio", AutomationTexts.ruleName(rule.named("Nome mio")), lang);
            }
            assertTrue(said.stream().noneMatch(s -> s.contains("quality.")), said.toString());
            texts.put(lang, said);
        }
        List<String> italian = texts.get("it");
        assertEquals("Nessuna violazione", italian.get(0));
        assertEquals("3 valori nulli", italian.get(1));
        assertEquals("1 valore fuori formato", italian.get(6));
        assertEquals("Nessun valore fuori formato (controllati i primi 100000 valori diversi)", italian.get(7));
        assertEquals("La riga più recente ha 217 ore, limite 24 ore", italian.get(11));
        assertEquals("Almeno 1000 righe", italian.get(14));
        assertEquals("Errore: la query di conteggio non ha dato un numero", italian.get(15));
        assertEquals("Regola rifiutata: Una regola di qualità esegue solo letture: l'istruzione è DESTRUCTIVE",
                italian.get(16));
        assertTrue(italian.contains("t.c sta tra 1 e 5"), italian.toString());
        assertAllDifferentFromItalian(texts);
    }

    /** L'esito di una regola su una connessione finta che risponde una colonna con questi valori. */
    private static String check(Clock clock, List<String> column, QualityRule rule) {
        List<List<String>> rows = column.stream().map(java.util.Collections::singletonList).toList();
        return new QualityRunner((sql, max) -> new TextRows(List.of("n"), rows), n -> n, SqlFlavor.STANDARD, clock,
                AutomationTexts.quality()).check(rule).message();
    }

    @Test
    void iRifiutiDiSolaLetturaSeguonoLaLinguaEBloccanoLeStesseCose(@TempDir Path dir) throws Exception {
        List<String> refused = List.of(" ", "SELECT 1; SELECT 2", "DELETE FROM clienti", "SELECT * INTO c FROM clienti",
                "SELECT * FROM clienti FOR UPDATE");
        AppDirectories dirs = home(dir);
        Files.writeString(dir.resolve("cattive.quality.json"), """
                {"format":1,"name":"Cattive","connectionId":"dev","rules":[
                 {"id":"x","kind":"CUSTOM_SQL","sql":"UPDATE clienti SET nome = 'x'"}]}
                """);
        Dashboard dashboard = Dashboard.of("Cattiva", 1, List.of(new Tile("t", "Ordini", Tile.Source.SQL, "dev",
                "DELETE FROM clienti", Tile.Viz.NUMBER, 0, 0, 0, 1, 1, 0, 0, false, 0, 100, "")));
        Map<String, List<String>> texts = new java.util.HashMap<>();
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            List<String> said = new ArrayList<>();
            for (String sql : refused) {
                said.add(AutomationTexts.refusal(ReadOnlySql.problem(sql, SqlFlavor.STANDARD).orElseThrow()));
            }
            for (String sql : refused) {
                // La stessa query in una regola di qualità: il motivo non parla di dashboard.
                said.add(AutomationTexts.ruleRefusal(ReadOnlySql.problem(sql, SqlFlavor.STANDARD).orElseThrow()));
            }
            assertTrue(ReadOnlySql.problem("SELECT * FROM clienti", SqlFlavor.STANDARD).isEmpty(), lang);
            said.add(AutomationTexts.fileError(assertThrows(IOException.class,
                    () -> QualityStore.read(dir.resolve("cattive.quality.json")))));
            said.add(AutomationTexts.fileError(assertThrows(IOException.class,
                    () -> DashboardStore.validate(dashboard))));
            // Il passo di un'attività che esporta una query non in lettura si ferma, con il motivo nella lingua.
            try (CliContext ctx = new CliContext(dirs, new SessionCredentialStore(), null)) {
                TaskEngine engine = new TaskEngine(ctx::byId, ctx::open, ctx.savedTasks(), 100, 100, true);
                said.add(assertThrows(IllegalArgumentException.class, () -> engine.execute(
                        CompositeTask.Step.queryExport("dev", "DELETE FROM clienti",
                                dir.resolve("no.csv").toString(), false), line -> { })).getMessage());
            }
            assertTrue(Files.notExists(dir.resolve("no.csv")), lang);
            texts.put(lang, said);
        }
        assertEquals("Una dashboard esegue solo letture: FOR UPDATE blocca le righe", texts.get("it").get(4));
        assertEquals("Una regola di qualità esegue una sola istruzione, non 2", texts.get("it").get(6));
        assertEquals("Una regola di qualità esegue solo letture: FOR UPDATE blocca le righe", texts.get("it").get(9));
        assertEquals("Regola «la query dà zero righe»: Una regola di qualità esegue solo letture: l'istruzione è "
                + "DESTRUCTIVE", texts.get("it").get(10));
        assertEquals("Tessera «Ordini»: Una dashboard esegue solo letture: l'istruzione è DESTRUCTIVE",
                texts.get("it").get(11));
        assertAllDifferentFromItalian(texts);
    }

    @Test
    void gliErroriDeiTrasferimentiSeguonoLaLingua(@TempDir Path dir) throws Exception {
        AppDirectories dirs = home(dir);
        Path other = dir.resolve("altro.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + other); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE ordini (totale INTEGER)");
        }
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(new ConnectionProfile("altro", "Altro", "sqlite", "", 0, other.toString(), "", "", Map.of(),
                Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("negozio.db"));
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE ordini (id INTEGER)");
            st.execute("CREATE TABLE accessi (password TEXT)");
        }
        MetaNode missing = TableCopy.tableNode(null, null, "clienti");
        MetaNode different = TableCopy.tableNode(null, null, "ordini");
        MetaNode secret = TableCopy.tableNode(null, null, "accessi");
        ExecutionOptions exec = new ExecutionOptions(100, 100, true);
        Map<String, List<String>> texts = new java.util.HashMap<>();
        // In presentazione le colonne «password» sono sensibili, senza bisogno di regole.
        Presentation.set(true);
        try (CliContext ctx = new CliContext(dirs, new SessionCredentialStore(), null)) {
            DatabaseSession from = ctx.open(ctx.byId("dev").orElseThrow());
            DatabaseSession to = ctx.open(ctx.byId("altro").orElseThrow());
            for (String lang : I18n.LANGUAGES) {
                I18n.init(lang);
                List<String> said = new ArrayList<>();
                said.add(failure(new TransferJobs().copyTables(from, to, List.of(missing), null, null, false, 100,
                        exec, t -> { })));
                said.add(failure(new TransferJobs().copyTables(from, to, List.of(different), null, null, false, 100,
                        exec, t -> { })));
                said.add(failure(new TransferJobs().copyTables(from, to, List.of(secret), null, null, true, 100,
                        exec, t -> { })));
                TransferJobs cancelled = new TransferJobs();
                cancelled.cancel();
                said.add(failure(cancelled.copyTables(from, to, List.of(missing), null, null, true, 100, exec,
                        t -> { })));
                said.add(failure(cancelled.exportTables(from, List.of(missing), ExportFormat.CSV,
                        dir.resolve("export"), ExportOptions.defaults(), exec, t -> { })));
                texts.put(lang, said);
            }
        } finally {
            Presentation.set(false);
        }
        assertEquals(List.of("La tabella «clienti» non esiste nella destinazione",
                "Nessuna colonna di «ordini» corrisponde a quelle di «ordini»",
                "Tutte le colonne di «accessi» sono mascherate", "Copia annullata", "Export annullato"),
                texts.get("it"));
        assertAllDifferentFromItalian(texts);
    }

    private static String failure(CompletableFuture<?> job) {
        CompletionException e = assertThrows(CompletionException.class, job::join);
        return Fx.message(e);
    }

    @Test
    void gliErroriDellAlberoJsonINomiDeiFormatiEDelDialettoSeguonoLaLingua() {
        PluginRegistry plugins = PluginRegistry.load();
        DatabasePlugin generic = plugins.byId(PluginRegistry.GENERIC_ID).orElseThrow();
        ConnectionFileFormat pgpass = ImportFormats.byId(ImportFormats.all(plugins.all()), "pgpass").orElseThrow();
        ConnectionFileFormat dbeaver = ImportFormats.byId(ImportFormats.all(plugins.all()), "dbeaver").orElseThrow();
        Map<String, List<String>> texts = new java.util.HashMap<>();
        Map<String, String> dialects = Map.of("it", "SQL standard (ANSI)", "en", "Standard SQL (ANSI)", "es",
                "SQL estándar (ANSI)", "fr", "SQL standard (ANSI)", "de", "Standard-SQL (ANSI)", "pt",
                "SQL padrão (ANSI)");
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            List<String> said = new ArrayList<>();
            said.add(jsonError(() -> JsonDocument.parse(" ")));
            said.add(jsonError(() -> JsonDocument.parse("{\"a\":}")));
            said.add(jsonError(() -> document().set(List.of("x"), JsonDocument.literal("1"))));
            said.add(jsonError(() -> document().remove(List.of("x"))));
            said.add(jsonError(() -> document().addKey(List.of("a"), "k", JsonDocument.literal("1"))));
            said.add(jsonError(() -> document().addKey(List.of(), "", JsonDocument.literal("1"))));
            said.add(jsonError(() -> document().addKey(List.of(), "a", JsonDocument.literal("1"))));
            said.add(jsonError(() -> document().addItem(List.of("a"), JsonDocument.literal("1"))));
            said.add(jsonError(() -> document().remove(List.of())));
            said.add(ImportFromToolDialog.formatName(pgpass));
            assertEquals("DBeaver (data-sources.json)", ImportFromToolDialog.formatName(dbeaver), lang);
            assertEquals(dialects.get(lang), PluginNames.dialect(generic), lang);
            texts.put(lang, said);
        }
        assertTrue(texts.get("it").get(1).startsWith("riga 1, colonna "), texts.get("it").get(1));
        assertEquals("SQL standard (ANSI)", generic.sqlDialectName());
        assertAllDifferentFromItalian(texts);
    }

    private static JsonDocument document() throws JsonDocument.JsonEditException {
        return JsonDocument.parse("{\"a\":1}");
    }

    private interface JsonEdit {
        void run() throws JsonDocument.JsonEditException;
    }

    private static String jsonError(JsonEdit edit) {
        return assertThrows(JsonDocument.JsonEditException.class, edit::run).getMessage();
    }

    @Test
    void laRigaDiComandoEseguePianificateEQualitaInItaliano(@TempDir Path dir) throws Exception {
        AppDirectories dirs = home(dir);
        new CompositeStore(dirs.config()).save(new CompositeTask("Notte",
                List.of(CompositeTask.Step.queryExport("dev", "DELETE FROM clienti",
                        dir.resolve("no.csv").toString(), false))));
        new QualityStore(new QualitySettings(dirs.config()).folder()).save(QualityRuleSet.of("Regole", "dev",
                List.of(QualityRule.notNull("a", "clienti", "nome"))));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
        Cli cli = new Cli(() -> new CliContext(dirs, new SessionCredentialStore(), null), out, out);
        I18n.init("fr");
        cli.run(List.of("run", "--task", "Notte"));
        I18n.init("fr");
        cli.run(List.of("run", "--quality", "Regole"));
        String text = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("Export della query in "), text);
        assertTrue(text.contains("Errore: Una dashboard esegue solo letture"), text);
        assertTrue(text.contains("OK\tclienti.nome non è mai nullo\tNessuna violazione"), text);
    }

    /** Ogni lingua dice ogni messaggio con parole sue: nessuno è rimasto quello italiano. */
    private static void assertAllDifferentFromItalian(Map<String, List<String>> texts) {
        List<String> italian = texts.get("it");
        for (String lang : I18n.LANGUAGES) {
            if (lang.equals("it")) {
                continue;
            }
            List<String> other = texts.get(lang);
            assertEquals(italian.size(), other.size(), lang);
            for (int i = 0; i < italian.size(); i++) {
                Optional<String> same = italian.get(i).equals(other.get(i)) ? Optional.of(other.get(i))
                        : Optional.empty();
                assertEquals(Optional.empty(), same, lang);
            }
        }
    }

    private static ConnectionProfile profile(String name, Environment environment, boolean readOnly) {
        return new ConnectionProfile("id-" + name, name, "sqlite", "", 0, ":memory:", "", "", Map.of(), environment,
                "", readOnly, true, false, ConnectionOptions.DEFAULTS);
    }

    /** Una cartella dell'applicazione con un database SQLite e la sua connessione «Negozio». */
    private static AppDirectories home(Path dir) throws Exception {
        AppDirectories dirs = new AppDirectories(dir.resolve("config"), dir.resolve("data"), dir.resolve("cache"),
                dir.resolve("logs"), false);
        Path db = dir.resolve("negozio.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT)");
            st.execute("INSERT INTO clienti (nome) VALUES ('Ada')");
        }
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(new ConnectionProfile("dev", "Negozio", "sqlite", "", 0, db.toString(), "", "", Map.of(),
                Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS));
        return dirs;
    }
}
