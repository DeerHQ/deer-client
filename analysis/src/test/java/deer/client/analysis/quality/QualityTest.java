package deer.client.analysis.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.TestDb;
import deer.client.analysis.dashboard.ReadOnlySql;
import deer.client.analysis.schedule.Schedule;
import deer.client.analysis.schedule.ScheduledJob;
import deer.client.analysis.schedule.SchedulerCore;
import deer.client.engine.DatabaseSession;
import deer.client.engine.TextRows;
import deer.client.sql.SqlFlavor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class QualityTest {
    /** Un orologio che si sposta a mano. */
    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-03-10T08:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void plusMinutes(long m) {
            now = now.plusSeconds(m * 60);
        }
    }

    private static void sql(Path dir, String... statements) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("negozio.db"));
                Statement st = c.createStatement()) {
            for (String s : statements) {
                st.execute(s);
            }
        }
    }

    private static long count(Path dir, String table) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("negozio.db"));
                Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    /** Parole di prova, con l'identificatore e i valori: le vere le dà l'applicazione. */
    private static final QualityRunner.Texts TEXTS = new QualityRunner.Texts() {
        @Override
        public String rule(QualityRule rule) {
            return rule.name().isEmpty() ? rule.kind() + " " + rule.target() : rule.name();
        }

        @Override
        public String connection() {
            return "connessione";
        }

        @Override
        public String note(QualityRunner.Note note, String... args) {
            return note + (args.length == 0 ? "" : " " + String.join(" ", args));
        }

        @Override
        public String refusal(ReadOnlySql.Problem problem) {
            return problem.reason().name();
        }
    };

    private static QualityRunner runner(DatabaseSession s, Clock clock) {
        return new QualityRunner((q, max) -> s.metadata().query(q, max).join(), s.plugin(), clock, TEXTS);
    }

    private static QualityRuleSet rules() {
        return QualityRuleSet.of("Negozio", "prova", List.of(
                QualityRule.notNull("citta", "clienti", "citta"),
                QualityRule.unique("nome", "clienti", "nome"),
                QualityRule.range("importo", "ordini", "importo", "0", "1000"),
                QualityRule.regex("formato", "clienti", "nome", "[A-Z][a-z]+"),
                QualityRule.foreignKey("orfani", "ordini", "cliente_id", "clienti", "id"),
                QualityRule.freshness("fresco", "eventi", "quando", 24),
                QualityRule.customSql("senza-importo", "Ordini senza importo",
                        "SELECT id FROM ordini WHERE importo IS NULL")));
    }

    private static Map<String, QualityRun.Result> byId(QualityRun run) {
        Map<String, QualityRun.Result> out = new java.util.LinkedHashMap<>();
        run.results().forEach(r -> out.put(r.ruleId(), r));
        return out;
    }

    @Test
    void ogniTipoDiRegolaPassaSuiDatiBuoniETrovaLaSuaViolazione(@TempDir Path dir) throws Exception {
        TestClock clock = new TestClock();
        try (DatabaseSession s = TestDb.open(dir)) {
            sql(dir, "CREATE TABLE eventi (quando TEXT)", "INSERT INTO eventi VALUES ('2026-03-10 02:00:00')");
            QualityRun clean = runner(s, clock).run(rules(), "manuale");
            assertEquals(QualityRun.Status.OK, clean.status(), clean.summary());
            assertEquals(7, clean.results().size());
            assertEquals("", clean.summary());

            sql(dir, "INSERT INTO clienti (nome, citta) VALUES ('Ada', NULL)",
                    "INSERT INTO clienti (nome, citta) VALUES ('linus99', 'Helsinki')",
                    "INSERT INTO ordini (cliente_id, importo) VALUES (1, 5000)",
                    "INSERT INTO ordini (cliente_id, importo) VALUES (99, 1)",
                    "INSERT INTO ordini (cliente_id, importo) VALUES (2, NULL)",
                    "INSERT INTO ordini (cliente_id, importo) VALUES (2, NULL)");
            clock.plusMinutes(3 * 24 * 60);
            QualityRun dirty = runner(s, clock).run(rules(), "manuale");
            Map<String, QualityRun.Result> r = byId(dirty);
            assertEquals(QualityRun.Status.VIOLATED, dirty.status());
            for (QualityRun.Result one : dirty.results()) {
                assertEquals(QualityRun.Status.VIOLATED, one.status(), one.rule() + ": " + one.message());
            }
            assertEquals(1, r.get("citta").violations());
            assertEquals(1, r.get("nome").violations());
            assertEquals(1, r.get("importo").violations());
            assertEquals(1, r.get("formato").violations());
            assertEquals(1, r.get("orfani").violations());
            assertEquals(1, r.get("fresco").violations());
            assertEquals("STALE 78 0 24", r.get("fresco").message());
            assertEquals("NULL_VALUES 1", r.get("citta").message());
            assertEquals("ROWS 2", r.get("senza-importo").message());
            assertEquals(2, r.get("senza-importo").violations());
            assertEquals("Ordini senza importo", r.get("senza-importo").rule());
            // Nella storia e nelle notifiche vanno conteggi, non i valori letti.
            assertFalse(dirty.summary().contains("linus99"), dirty.summary());
        }
    }

    @Test
    void unaRegolaSospesaNonSiEsegueEUnaTabellaMancanteNonFermaLeAltre(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = TestDb.open(dir)) {
            QualityRuleSet set = QualityRuleSet.of("Negozio", "prova", List.of(
                    QualityRule.notNull("a", "non_esiste", "x"),
                    QualityRule.notNull("b", "clienti", "nome"),
                    QualityRule.notNull("c", "clienti", "citta").withDisabled(true)));
            QualityRun run = runner(s, new TestClock()).run(set, "manuale");
            assertEquals(2, run.results().size());
            assertEquals(QualityRun.Status.ERROR, run.results().get(0).status());
            assertEquals(QualityRun.Status.OK, run.results().get(1).status());
            assertEquals(QualityRun.Status.ERROR, run.status());
        }
    }

    @Test
    void unaQueryCheScriveNonParteENonSiSalva(@TempDir Path dir) throws Exception {
        QualityRule delete = QualityRule.customSql("x", "Cattiva", "DELETE FROM ordini");
        QualityRule two = QualityRule.customSql("y", "Due", "SELECT 1 WHERE 1 = 0; DROP TABLE ordini");
        try (DatabaseSession s = TestDb.open(dir)) {
            List<String> seen = new ArrayList<>();
            QualityRunner runner = new QualityRunner((q, max) -> {
                seen.add(q);
                return s.metadata().query(q, max).join();
            }, s.plugin()::quoteIdentifier, s.plugin().flavor(), new TestClock(), TEXTS);
            for (QualityRule bad : List.of(delete, two)) {
                QualityRun.Result r = runner.check(bad);
                assertEquals(QualityRun.Status.ERROR, r.status());
                assertEquals(bad == delete ? "REJECTED NOT_A_READ" : "REJECTED SEVERAL_STATEMENTS", r.message());
            }
            assertEquals(List.of(), seen, "una regola rifiutata non deve arrivare al database");
            assertEquals(3, count(dir, "ordini"));
        }
        QualityStore store = new QualityStore(dir.resolve("regole"));
        assertThrows(IOException.class, () -> store.save(QualityRuleSet.of("Cattive", "prova", List.of(delete))));
        Path file = dir.resolve("cattive.quality.json");
        Files.writeString(file, "{\"format\":1,\"name\":\"Cattive\",\"connectionId\":\"prova\",\"rules\":[{\"id\":\"x\","
                + "\"kind\":\"CUSTOM_SQL\",\"sql\":\"UPDATE ordini SET importo = 0\"}]}");
        assertTrue(assertThrows(IOException.class, () -> QualityStore.read(file)).getMessage()
                .contains("solo letture"));
    }

    @Test
    void ilRifiutoDiUnaRegolaSiSaPrimaDiSalvare() {
        assertEquals(new ReadOnlySql.Problem(ReadOnlySql.Reason.SEVERAL_STATEMENTS, "2"), QualityStore.refusal(
                QualityRule.customSql("x", "Due", "SELECT id FROM ordini;\nSELECT 34 AS prova;")).orElseThrow());
        assertEquals(new ReadOnlySql.Problem(ReadOnlySql.Reason.LOCKS_ROWS, "UPDATE"), QualityStore.refusal(
                QualityRule.customSql("x", "Blocca", "SELECT id FROM ordini FOR UPDATE")).orElseThrow());
        assertTrue(QualityStore.refusal(QualityRule.customSql("x", "Legge", "SELECT id FROM ordini;")).isEmpty());
        assertTrue(QualityStore.refusal(QualityRule.notNull("x", "ordini", "id")).isEmpty());
    }

    @Test
    void iNomiPassanoDalQuotingEINumeriSiRiscrivono() {
        QualityRule r = new QualityRule("r", "", QualityRule.Kind.RANGE, "s", "t\"x", "c", "1e2", "", "", "", "", "",
                0, "", false);
        assertEquals("SELECT COUNT(*) FROM [s].[t\"x] a WHERE a.[c] < 100", QualitySql.of(r, n -> "[" + n + "]"));
        assertThrows(IllegalArgumentException.class, () -> QualityRule.range("r", "t", "c", "1; DROP TABLE t", ""));
        assertThrows(IllegalArgumentException.class, () -> QualityRule.range("r", "t", "c", "5", "1"));
        assertThrows(IllegalArgumentException.class, () -> QualityRule.regex("r", "t", "c", "("));
        assertThrows(IllegalArgumentException.class, () -> QualityRule.freshness("r", "t", "c", 0));
        assertThrows(IllegalArgumentException.class, () -> QualityRule.notNull("r", "", "c"));
        assertThrows(IllegalArgumentException.class, () -> QualityRuleSet.of("X", "c",
                List.of(QualityRule.notNull("r", "t", "c"), QualityRule.unique("r", "t", "c"))));
    }

    /** Di un testo il {@code MAX} è l'ultimo in ordine alfabetico, non il più recente. */
    @Test
    void laFreschezzaConfrontaGliIstantiENonITesti() {
        List<String> seen = new ArrayList<>();
        List<List<String>> texts = List.of(List.of("2026-03-10T10:00:00+03:00"), List.of("2026-03-10T08:30:00Z"),
                List.of(" "), List.of("?"));
        QualityRunner text = new QualityRunner((q, max) -> {
            seen.add(q);
            return new TextRows(List.of("n"), max == 1 ? texts.subList(0, 1) : texts, List.of(java.sql.Types.VARCHAR));
        }, n -> n, SqlFlavor.STANDARD, java.time.Clock.fixed(Instant.parse("2026-03-10T09:00:00Z"), ZoneOffset.UTC), TEXTS);
        QualityRun.Result r = text.check(QualityRule.freshness("r", "eventi", "quando", 1));
        assertEquals(QualityRun.Status.OK, r.status(), r.message());
        assertEquals(List.of("SELECT MAX(a.quando) FROM eventi a",
                "SELECT DISTINCT a.quando FROM eventi a WHERE a.quando IS NOT NULL ORDER BY a.quando DESC"), seen);
        seen.clear();
        QualityRunner typed = new QualityRunner((q, max) -> {
            seen.add(q);
            return new TextRows(List.of("n"), List.of(List.of("2026-03-10 07:00:00")), List.of(java.sql.Types.TIMESTAMP));
        }, n -> n, SqlFlavor.STANDARD, java.time.Clock.fixed(Instant.parse("2026-03-10T09:00:00Z"), ZoneOffset.UTC), TEXTS);
        assertEquals(QualityRun.Status.VIOLATED, typed.check(QualityRule.freshness("r", "eventi", "quando", 1)).status());
        assertEquals(1, seen.size(), "di una colonna di data basta il massimo");
    }

    /** Il messaggio va nella storia e nelle notifiche, dove i valori letti non vanno. */
    @Test
    void ilValoreCheNonEUnaDataNonFinisceNelMessaggio() {
        QualityRunner runner = new QualityRunner((q, max) -> new TextRows(List.of("n"), List.of(List.of("riservato"))),
                n -> n, SqlFlavor.STANDARD, new TestClock(), TEXTS);
        QualityRun.Result r = runner.check(QualityRule.freshness("r", "eventi", "quando", 1));
        assertEquals(QualityRun.Status.ERROR, r.status());
        assertTrue(r.message().contains("NOT_A_DATE") && !r.message().contains("riservato"), r.message());
    }

    /** Una riga oltre il limite di pochi secondi non può avere «1 ora» quando il limite è 1 ora. */
    @Test
    void lEtaDellaRigaDiceAncheIMinuti() {
        java.util.Map.of("07:30:00", "STALE 1 30 1", "07:59:30", "STALE 1 1 1", "08:00:00", "FRESH 1 0",
                "08:15:30", "FRESH 0 44").forEach((time, expected) -> {
            QualityRunner runner = new QualityRunner((q, max) -> new TextRows(List.of("n"),
                    List.of(List.of("2026-03-10T" + time + "Z"))), n -> n, SqlFlavor.STANDARD,
                    java.time.Clock.fixed(Instant.parse("2026-03-10T09:00:00Z"), ZoneOffset.UTC), TEXTS);
            assertEquals(expected, runner.check(QualityRule.freshness("r", "eventi", "quando", 1)).message(), time);
        });
    }

    @Test
    void unaDataImpossibileNonSiLegge() {
        for (String text : List.of("2026-02-29T12:00:00Z", "2026-02-29 12:00:00+01", "2026-02-29 12:00:00", "2026-02-29",
                "2026-04-31T00:00:00")) {
            assertTrue(QualityRunner.instant(text, ZoneOffset.UTC).isEmpty(), text);
        }
        assertEquals(Instant.parse("2028-02-29T12:00:00Z"), QualityRunner.instant("2028-02-29 12:00:00", ZoneOffset.UTC)
                .orElseThrow());
    }

    @Test
    void leDateDeiDriverSiLegganoInOgniForma() {
        Instant t = Instant.parse("2026-03-10T09:00:00Z");
        for (String text : List.of("2026-03-10T09:00:00Z", "2026-03-10 10:00:00+01", "2026-03-10 09:00:00.0",
                "2026-03-10T09:00:00", "1773133200", "1773133200000")) {
            assertEquals(t, QualityRunner.instant(text, ZoneOffset.UTC).orElseThrow(), text);
        }
        assertEquals(Instant.parse("2026-03-10T09:00:00.123456789Z"), QualityRunner.instant(
                "2026-03-10 10:00:00.123456789123+01:00", ZoneOffset.UTC).orElseThrow());
        assertEquals(Instant.parse("2026-03-10T00:00:00Z"), QualityRunner.instant("2026-03-10", ZoneOffset.UTC)
                .orElseThrow());
        assertTrue(QualityRunner.instant("ieri", ZoneOffset.UTC).isEmpty());
    }

    @Test
    void ilFileDelleRegoleEStabileEAdattoAGit(@TempDir Path dir) throws Exception {
        QualityStore store = new QualityStore(dir.resolve("regole"));
        QualityRuleSet set = rules();
        Path file = store.save(set);
        assertEquals("negozio.quality.json", file.getFileName().toString());
        assertEquals(List.of(set), store.all());
        String first = Files.readString(file);
        assertTrue(first.endsWith("}\n") && !first.contains("\r"), "fine riga Unix e riga finale");
        // Solo i campi usati: una regola «non nullo» non porta campi vuoti di altri tipi.
        assertFalse(first.contains("\"pattern\" : \"\"") || first.contains("\"maxAgeHours\" : 0")
                || first.contains("disabled"), first);
        store.save(QualityStore.read(file));
        assertEquals(first, Files.readString(file), "riscrivere lo stesso insieme non cambia un byte");
        // Cambiare una regola tocca solo le sue righe.
        store.save(set.with(QualityRule.range("importo", "ordini", "importo", "0", "2000")));
        List<String> before = first.lines().toList();
        List<String> after = Files.readString(file).lines().toList();
        assertEquals(before.size(), after.size());
        long changed = 0;
        for (int i = 0; i < before.size(); i++) {
            changed += before.get(i).equals(after.get(i)) ? 0 : 1;
        }
        assertEquals(1, changed);
        assertEquals("r8", set.nextId());
        assertEquals(6, set.without("nome").rules().size());
        // Un file rovinato non nasconde gli altri, e si sa qual è.
        Files.writeString(dir.resolve("regole/rotto.quality.json"), "non è json");
        assertEquals(1, store.all().size());
        assertEquals(1, store.broken().size());
        assertTrue(store.delete("Negozio"));
        assertEquals(List.of(), store.all());
    }

    @Test
    void laCartellaDelleRegoleSiSceglieESiRipristina(@TempDir Path dir) throws Exception {
        QualitySettings settings = new QualitySettings(dir.resolve("config"));
        assertEquals(dir.resolve("config/quality"), settings.folder());
        settings.setFolder(dir.resolve("progetto/qualita"));
        assertEquals(dir.resolve("progetto/qualita").toAbsolutePath().normalize(), settings.folder());
        settings.setFolder(null);
        assertEquals(settings.defaultFolder(), settings.folder());
    }

    /** Nome dell'insieme e id della regola si riusano: l'esito vale solo per connessione e regola controllate. */
    @Test
    void lUltimoEsitoEDellaConnessioneEDellaRegolaControllate(@TempDir Path dir) throws Exception {
        QualityHistory history = new QualityHistory(dir.resolve("dati"));
        QualityRule rule = QualityRule.notNull("r1", "clienti", "citta");
        QualityRule other = QualityRule.unique("r2", "clienti", "id");
        QualityRuleSet set = QualityRuleSet.of("Negozio", "a", List.of(rule, other));
        assertEquals(Optional.empty(), QualityRun.lastOutcome(history.all(), set, rule));
        try (DatabaseSession s = TestDb.open(dir)) {
            history.save(runner(s, new TestClock()).run(set, "manuale"));
        }
        List<QualityRun> runs = new QualityHistory(dir.resolve("dati")).all();
        assertEquals("r1", QualityRun.lastOutcome(runs, set, rule).orElseThrow().ruleId());
        // Ricreato con lo stesso nome su un'altra connessione.
        assertEquals(Optional.empty(), QualityRun.lastOutcome(runs, QualityRuleSet.of("Negozio", "b", set.rules()),
                rule));
        // Una regola nuova con l'id di quella eliminata, o la stessa con un'altra colonna.
        assertEquals("r1", set.without("r2").without("r1").nextId());
        QualityRule changed = QualityRule.notNull("r1", "clienti", "nome");
        QualityRuleSet edited = set.with(changed);
        assertEquals(Optional.empty(), QualityRun.lastOutcome(runs, edited, changed));
        assertTrue(QualityRun.lastOutcome(runs, edited, other).isPresent(), "la regola non toccata tiene l'esito");
        // Nome e sospensione non cambiano ciò che si controlla.
        assertTrue(QualityRun.lastOutcome(runs, set, rule.named("Città").withDisabled(true)).isPresent());
    }

    /** Le esecuzioni salvate prima non dicono quale regola hanno controllato: si leggono, senza attribuirle. */
    @Test
    void unaStoriaSenzaImprontaSiLeggeMaNonDaUnUltimoEsito(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("quality-runs.json"), """
                {"format":1,"runs":[{"id":"x","ruleSet":"Negozio","connectionId":"a","trigger":"manuale",
                "startedMillis":1,"endedMillis":2,"results":[{"ruleId":"r1","rule":"R","status":"OK",
                "violations":0,"message":"ok","millis":3}]}]}""");
        QualityRule rule = QualityRule.notNull("r1", "clienti", "citta");
        List<QualityRun> runs = new QualityHistory(dir).all();
        assertEquals(QualityRun.Status.OK, runs.getFirst().status());
        assertEquals(Optional.empty(), QualityRun.lastOutcome(runs, QualityRuleSet.of("Negozio", "a", List.of(rule)),
                rule));
    }

    @Test
    void ilPianificatoreEsegueLeRegoleEUnaViolazioneIntrodottaComparaNellaStoriaENelleNotifiche(@TempDir Path dir)
            throws Exception {
        TestClock clock = new TestClock();
        QualityStore store = new QualityStore(dir.resolve("regole"));
        QualityHistory history = new QualityHistory(dir.resolve("dati"));
        List<String> notifications = new ArrayList<>();
        store.save(QualityRuleSet.of("Negozio", "prova", List.of(
                QualityRule.foreignKey("orfani", "ordini", "cliente_id", "clienti", "id"),
                QualityRule.notNull("citta", "clienti", "citta"))));
        List<ScheduledJob> jobs = new ArrayList<>(List.of(new ScheduledJob("j1", ScheduledJob.Target.QUALITY,
                "Negozio", Schedule.everyMinutes(5), true, false, clock.millis(), 0)));
        try (DatabaseSession s = TestDb.open(dir)) {
            SchedulerCore scheduler = new SchedulerCore(new SchedulerCore.Jobs() {
                @Override
                public List<ScheduledJob> all() {
                    return List.copyOf(jobs);
                }

                @Override
                public void started(ScheduledJob job, Instant at) {
                    jobs.replaceAll(j -> j.id().equals(job.id()) ? j.withLastRun(at.toEpochMilli()) : j);
                }
            }, (job, done) -> {
                try {
                    assertEquals(ScheduledJob.Target.QUALITY, job.target());
                    QualityRun run = runner(s, clock).run(store.byName(job.targetName()).orElseThrow(), "pianificata");
                    history.save(run);
                    if (run.status() != QualityRun.Status.OK) {
                        notifications.add(run.ruleSet() + "\n" + run.summary());
                    }
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                } finally {
                    done.run();
                }
            }, clock, e -> {
                throw new AssertionError(e);
            });
            assertEquals(0, scheduler.tick().size());
            clock.plusMinutes(5);
            assertEquals(1, scheduler.tick().size());
            assertEquals(QualityRun.Status.OK, history.last("Negozio").orElseThrow().status());
            assertEquals(List.of(), notifications);

            sql(dir, "INSERT INTO ordini (cliente_id, importo) VALUES (404, 12)");
            clock.plusMinutes(5);
            assertEquals(1, scheduler.tick().size());
            assertEquals(2, history.all().size());
            QualityRun last = history.last("Negozio").orElseThrow();
            assertEquals("pianificata", last.trigger());
            assertEquals(QualityRun.Status.VIOLATED, last.status());
            assertEquals(List.of("orfani"), last.problems().stream().map(QualityRun.Result::ruleId).toList());
            assertEquals(1, last.problems().getFirst().violations());
            assertEquals(1, notifications.size());
            assertTrue(notifications.getFirst().contains("ORPHAN_KEYS 1"), notifications.getFirst());
        }
        // La storia si rilegge dal file.
        assertEquals(2, new QualityHistory(dir.resolve("dati")).all().size());
    }

    @Test
    void laLetturaDelleRegoleNonHaBisognoDiUnDatabase() throws Exception {
        QualityRunner runner = new QualityRunner((q, max) -> new TextRows(List.of("n"), List.of(List.of("3"))),
                n -> "\"" + n + "\"", SqlFlavor.STANDARD, new TestClock(), TEXTS);
        QualityRun.Result r = runner.check(QualityRule.notNull("a", "t", "c").named("Città presenti"));
        assertEquals(QualityRun.Status.VIOLATED, r.status());
        assertEquals(3, r.violations());
        assertEquals("Città presenti", r.rule());
        QualityRun failed = QualityRunner.failed(QualityRuleSet.of("X", "c", List.of()), "cli", new TestClock(),
                TEXTS, "Connessione non trovata: c");
        assertEquals(QualityRun.Status.ERROR, failed.status());
        assertEquals("connessione", failed.results().getFirst().rule());
    }
}
