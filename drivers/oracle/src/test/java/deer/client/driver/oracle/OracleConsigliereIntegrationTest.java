package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ExecutionResult;
import deer.client.db.advisor.AdvisorReport;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryAdvice;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.InvisibleIndexTrial;
import deer.client.engine.QueryCheck;
import java.net.URI;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Il consigliere su un Oracle vero: per una query lenta propone l'indice
 * giusto, e con l'indice il piano migliora. Si accende con le stesse
 * variabili di {@link OracleIntegrationTest}.
 */
@org.junit.jupiter.api.Tag("servizio")
class OracleConsigliereIntegrationTest {
    private static final String SLOW = "SELECT * FROM dc_mov WHERE cliente_id = 42";
    private static final String[] TABLES = {"DROP TABLE dc_mov PURGE", "DROP TABLE dc_cli PURGE",
        "DROP SEQUENCE dc_conta"};

    private final OraclePlugin plugin = new OraclePlugin();

    @BeforeAll
    static void scaricaIlDriver() throws Exception {
        OracleIntegrationTest.scaricaIlDriver();
    }

    @AfterAll
    static void chiudi() {
        OracleIntegrationTest.chiudi();
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static long count(DatabaseSession s, String sql) {
        var rows = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return Long.parseLong(String.valueOf(rows.rows().getFirst().getFirst()));
    }

    private static DatabaseSession prepared() throws Exception {
        DatabaseSession s = OracleIntegrationTest.open(
                OracleIntegrationTest.profile(URI.create(System.getenv("DEER_CLIENT_TEST_ORA")), false));
        OracleIntegrationTest.drop(s, TABLES);
        run(s, "CREATE SEQUENCE dc_conta");
        run(s, "CREATE TABLE dc_mov (id NUMBER PRIMARY KEY, cliente_id NUMBER NOT NULL, stato VARCHAR2(10), "
                + "codice VARCHAR2(20), nota VARCHAR2(80))");
        run(s, "INSERT INTO dc_mov SELECT LEVEL, MOD(LEVEL, 20000), CASE MOD(LEVEL, 2) WHEN 0 THEN 'A' ELSE 'B' END, "
                + "TO_CHAR(LEVEL), RPAD('x', 60, 'x') FROM DUAL CONNECT BY LEVEL <= 100000");
        run(s, "CREATE TABLE dc_cli (id NUMBER PRIMARY KEY, nome VARCHAR2(50))");
        run(s, "INSERT INTO dc_cli SELECT LEVEL - 1, 'cliente ' || LEVEL FROM DUAL CONNECT BY LEVEL <= 20000");
        run(s, "BEGIN DBMS_STATS.GATHER_TABLE_STATS(USER, 'DC_MOV'); DBMS_STATS.GATHER_TABLE_STATS(USER, 'DC_CLI'); "
                + "END;");
        return s;
    }

    private AdvisorReport advise(DatabaseSession s, String sql) throws Exception {
        return s.metadata().read(conn -> AdvisorReport.of(conn, plugin, sql, false)).join();
    }

    private static boolean uses(PlanStep step, String index) {
        return step.index().equals(index) || step.children().stream().anyMatch(c -> uses(c, index));
    }

    private static long number(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Test
    void perLaQueryLentaProponeLIndiceGiustoEConLIndiceIlPianoMigliora() throws Exception {
        try (DatabaseSession s = prepared()) {
            try {
                AdvisorReport before = advise(s, SLOW);
                assertEquals(1, before.findings().size(), before.toString());
                QueryAdvice a = before.findings().getFirst().advice();
                assertEquals(QueryAdvice.Kind.FULL_SCAN, a.kind(), before.toString());
                assertEquals(100_000, a.tableRows());
                assertEquals(List.of("CLIENTE_ID"), a.columns());
                assertTrue(a.script().matches("CREATE INDEX \"\\w+\"\\.\"DC_MOV_CLIENTE_ID_IDX\" ON .*"), a.script());

                run(s, a.script().replaceAll(";$", ""));
                AdvisorReport after = advise(s, SLOW);
                assertTrue(after.findings().isEmpty(), after.toString());
                assertTrue(uses(after.plan(), "DC_MOV_CLIENTE_ID_IDX"), after.toString());
                assertTrue(after.plan().cost() < before.plan().cost() / 10,
                        before.plan().cost() + " -> " + after.plan().cost());
            } finally {
                OracleIntegrationTest.drop(s, TABLES);
            }
        }
    }

    @Test
    void leCondizioniVereSiLeggonoELeAltreNonFannoProporreIndici() throws Exception {
        try (DatabaseSession s = prepared()) {
            try {
                for (String sql : List.of("SELECT * FROM dc_mov WHERE cliente_id = :1",
                        "SELECT * FROM dc_mov m WHERE m.cliente_id IN (1, 2, 3)",
                        "SELECT * FROM dc_mov m WHERE m.cliente_id BETWEEN 1 AND 3 AND m.nota <> '{fn x}'")) {
                    AdvisorReport r = advise(s, sql);
                    assertEquals(1, r.findings().size(), sql + "\n" + r);
                    assertEquals(List.of("CLIENTE_ID"), r.findings().getFirst().advice().columns(), sql + "\n" + r);
                }
                // La colonna è un testo e il valore un numero: Oracle converte la colonna, e l'indice non servirebbe.
                for (String sql : List.of("SELECT * FROM dc_mov WHERE codice = 42",
                        "SELECT * FROM dc_mov WHERE UPPER(codice) = 'X'",
                        "SELECT * FROM dc_mov WHERE cliente_id = 1 OR codice = 'X'")) {
                    AdvisorReport r = advise(s, sql);
                    assertTrue(r.findings().stream().noneMatch(f -> f.advice().createsIndex()), sql + "\n" + r);
                }
                // Metà della tabella: le prime dieci righe si trovano subito anche senza indice.
                AdvisorReport first = advise(s, "SELECT * FROM dc_mov WHERE stato = 'A' AND ROWNUM <= 10");
                assertTrue(first.findings().isEmpty(), first.toString());
                AdvisorReport join = advise(s, "SELECT /*+ USE_NL(m) LEADING(c) FULL(m) */ c.nome, m.id FROM dc_cli c "
                        + "JOIN dc_mov m ON m.cliente_id = c.id WHERE c.id < 5000");
                assertTrue(join.findings().stream().map(AdvisorReport.Finding::advice)
                        .anyMatch(a -> a.kind() == QueryAdvice.Kind.NESTED_LOOP
                                && a.columns().equals(List.of("CLIENTE_ID"))), join.toString());
            } finally {
                OracleIntegrationTest.drop(s, TABLES);
            }
        }
    }

    @Test
    void nonEsegueLaQueryNonLasciaIlPianoENonChiedeRuoli() throws Exception {
        try (DatabaseSession s = prepared()) {
            try {
                // Senza i ruoli resta un utente normale, che possiede solo le sue tabelle.
                s.metadata().read(conn -> {
                    try (Statement st = conn.createStatement()) {
                        st.execute("SET ROLE NONE");
                    }
                    boolean auto = conn.getAutoCommit();
                    AdvisorReport r = AdvisorReport.of(conn, plugin, SLOW, false);
                    assertEquals(1, r.findings().size(), r.toString());
                    AdvisorReport.of(conn, plugin, "DELETE FROM dc_mov WHERE cliente_id = 42", false);
                    AdvisorReport.of(conn, plugin, "SELECT dc_conta.NEXTVAL FROM DUAL", false);
                    assertEquals(auto, conn.getAutoCommit());
                    assertEquals(0, number(conn, "SELECT COUNT(*) FROM plan_table"));
                    return null;
                }).join();
                assertEquals(100_000, count(s, "SELECT COUNT(*) FROM dc_mov"));
                assertEquals(1, count(s, "SELECT dc_conta.NEXTVAL FROM DUAL"), "la sequenza non è andata avanti");
            } finally {
                OracleIntegrationTest.drop(s, TABLES);
            }
        }
    }

    @Test
    void siMisuraEUnaQuerySbagliataDaLErroreDiOracle() throws Exception {
        try (DatabaseSession s = prepared()) {
            try {
                AdvisorReport measured = s.metadata().read(conn -> AdvisorReport.of(conn, plugin, SLOW, true)).join();
                assertTrue(measured.plan() != null, "il piano misurato c'è");
                CompletionException e = assertThrows(CompletionException.class,
                        () -> s.metadata().read(conn -> AdvisorReport.of(conn, plugin, "SELECT * FROM dc_manca",
                                false)).join());
                assertTrue(String.valueOf(e.getCause()).contains("ORA-00942"), String.valueOf(e.getCause()));
            } finally {
                OracleIntegrationTest.drop(s, TABLES);
            }
        }
    }

    /** Le versioni proposte dall'assistente si provano senza eseguirle: piano, colonne e sequenza ferma. */
    @Test
    void unaVersioneSiProvaSenzaEseguirla() throws Exception {
        try (DatabaseSession s = prepared()) {
            try {
                var original = QueryCheck.run(s, SLOW, null).join();
                var same = QueryCheck.run(s, "SELECT id, cliente_id, stato, codice, nota FROM dc_mov "
                        + "WHERE cliente_id = 42;", null).join();
                assertEquals(original.columns().orElseThrow().stream().map(c -> c.label() + c.typeName()).toList(),
                        same.columns().orElseThrow().stream().map(c -> c.label() + c.typeName()).toList());
                assertTrue(String.valueOf(same.plan()).contains("Cost (%CPU)"), same.plan().toString());
                assertEquals(List.of("NEXTVAL"), QueryCheck.run(s, "SELECT dc_conta.NEXTVAL FROM DUAL", null).join()
                        .columns().orElseThrow().stream().map(c -> c.label()).toList());
                assertThrows(CompletionException.class, QueryCheck.run(s, "SELECT manca FROM dc_mov", null)::join);
                assertEquals(1, count(s, "SELECT dc_conta.NEXTVAL FROM DUAL"), "la sequenza non è andata avanti");
            } finally {
                OracleIntegrationTest.drop(s, TABLES);
            }
        }
    }

    @Test
    void iTempiDelleVersioniSiMisuranoEseguendole() throws Exception {
        try (DatabaseSession s = prepared()) {
            try {
                var all = new deer.client.engine.QueryTrial(List.of("SELECT id, nota FROM dc_mov WHERE cliente_id = 42",
                        "SELECT m.id, m.nota FROM dc_mov m WHERE m.cliente_id = 42 ORDER BY m.id DESC",
                        "SELECT id, nota FROM dc_mov WHERE cliente_id = 43",
                        "SELECT id, nota FROM dc_mov WHERE cliente_id = 42 FOR UPDATE",
                        "SELECT COUNT(*) AS id, 'x' AS nota FROM dc_mov a, dc_mov b, dc_mov c, dc_mov d"), null, 2,
                        java.time.Duration.ofSeconds(5), m -> {}).run(s).join();
                assertEquals("[MEASURED, MEASURED, MEASURED, FAILED, TIMED_OUT]",
                        all.stream().map(m -> m.state()).toList().toString(), all.toString());
                assertEquals(deer.client.engine.QueryTrial.Result.EQUAL, all.get(1).result());
                assertEquals(deer.client.engine.QueryTrial.Result.DIFFERENT, all.get(2).result());
                // Senza il permesso su V$MYSTAT CPU e letture mancano, e la prova va avanti lo stesso.
                System.out.println("lavoro della sessione: " + all.getFirst().work());
                all.getFirst().work().ifPresent(w -> assertTrue(w.reads() > 0, w.toString()));
            } finally {
                OracleIntegrationTest.drop(s, TABLES);
            }
        }
    }

    @Test
    void perPiuQueryLenteLIndiceComuneSiProponeUnaVoltaSola() throws Exception {
        try (DatabaseSession s = prepared()) {
            try {
                String schema = s.metadata().read(c -> c.getSchema()).join();
                var slow = deer.client.engine.SlowQueryAnalysis.read(new deer.client.engine.TextRows(
                        List.of("q", "n", "t", "m", "r", "s"), List.of(
                        List.of("SELECT * FROM dc_mov WHERE cliente_id = :1", "10", "900", "90", "50", schema),
                        List.of("SELECT nota FROM dc_mov WHERE cliente_id = 7", "1", "300", "300", "1", schema),
                        List.of("SELECT nota FROM dc_mov WHERE cliente_id = 7", "1", "250", "250", "1", schema),
                        List.of("DELETE FROM dc_mov WHERE cliente_id = 7", "1", "200", "200", "5", schema),
                        List.of("BEGIN NULL; END;", "5", "100", "1", "0", schema),
                        List.of("SELECT * FROM dc_mov WHERE cliente_id = 8", "1", "50", "50", "0", "SYS"))));
                assertEquals(5, slow.size(), "la stessa query con due piani è una sola");
                var all = new deer.client.engine.SlowQueryAnalysis(slow, r -> {}).run(s).join();
                // Nello schema SYS la tabella non c'è: la query resta, con il motivo.
                assertEquals("[DONE, DONE, DONE, NO_PLAN, FAILED]",
                        all.stream().map(a -> a.state()).toList().toString(), all.toString());
                var indexes = deer.client.engine.SlowQueryAnalysis.indexes(all, plugin);
                assertEquals(1, indexes.size(), indexes.toString());
                assertEquals(List.of("CLIENTE_ID"), indexes.getFirst().columns());
                assertEquals(List.of(0, 1, 2), indexes.getFirst().queries());
                assertEquals(100_000, count(s, "SELECT COUNT(*) FROM dc_mov"), "una query è stata eseguita");
            } finally {
                OracleIntegrationTest.drop(s, TABLES);
            }
        }
    }

    /** ADR 0047: l'indice di prova si usa solo nella prova, e alla fine non resta. */
    @Test
    void lIndiceInvisibileSiUsaSoloNellaProvaEAllaFineNonResta() throws Exception {
        String left = "SELECT COUNT(*) FROM user_indexes WHERE index_name LIKE 'DC\\_PROVA\\_%' ESCAPE '\\'";
        try (DatabaseSession s = prepared()) {
            try {
                String create = advise(s, SLOW).findings().getFirst().advice().script();
                InvisibleIndexTrial trial = new InvisibleIndexTrial(s);
                var t = trial.prepare(create).join();
                assertTrue(t.index().startsWith("DC_PROVA_") && t.create().contains("INVISIBLE"), t.create());
                assertEquals(0, count(s, left));

                var result = trial.run(t, List.of(new InvisibleIndexTrial.Query(null, SLOW))).join();
                assertNull(result.failure(), String.valueOf(result.failure()));
                assertNull(result.dropFailure(), String.valueOf(result.dropFailure()));
                var cost = result.costs().getFirst();
                assertTrue(cost.used() && cost.after() < cost.before(), cost.toString());
                assertEquals(0, count(s, left));
                assertTrue(trial.leftovers().join().isEmpty());

                // Un indice rimasto: le altre sessioni non lo usano, si trova e si toglie.
                run(s, t.create());
                assertTrue(!uses(advise(s, SLOW).plan(), t.index()), "una seconda sessione usa l'indice invisibile");
                var found = trial.leftovers().join();
                assertEquals(List.of(t.index()), found.stream().map(l -> l.index()).toList());
                trial.drop(found).join();
                assertEquals(0, count(s, left));
            } finally {
                for (var l : new InvisibleIndexTrial(s).leftovers().join()) {
                    run(s, l.drop());
                }
                OracleIntegrationTest.drop(s, TABLES);
            }
        }
    }

    @Test
    void inProduzioneLaProvaERifiutata() throws Exception {
        var dev = OracleIntegrationTest.profile(URI.create(System.getenv("DEER_CLIENT_TEST_ORA")), false);
        var prod = new ConnectionProfile(dev.id(), dev.name(), dev.driverId(), dev.host(), dev.port(), dev.database(),
                dev.user(), "", dev.properties(), Environment.PROD, "", false, true, false);
        assertEquals(InvisibleIndexTrial.Refusal.PRODUCTION, InvisibleIndexTrial.refusal(prod, false));
        try (DatabaseSession s = OracleIntegrationTest.open(prod)) {
            var trial = new InvisibleIndexTrial(s);
            var t = trial.prepare("CREATE INDEX i ON dual (dummy)").join();
            assertThrows(IllegalStateException.class, () -> trial.run(t, List.of()));
        }
    }
}
