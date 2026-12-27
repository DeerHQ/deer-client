package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.DatabasePlugin.SourceDefinition;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.StatementRun;
import deer.client.db.ExecutionResult;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** «Salva» nella pagina Sorgente, sul motore vero: PostgreSQL, e CockroachDB che ne deriva. */
@Tag(LiveEngine.TAG)
class LiveSourceSaveTest {
    private static final ExecutionOptions CONFIRMED = ExecutionOptions.DEFAULT.confirm();
    private static final MetaNode VIEW = node(MetaKind.MATERIALIZED_VIEW, "listino", "");
    /** Tutto ciò che il salvataggio deve lasciare com'era, da un'altra connessione. */
    private static final String STATE = "SELECT pg_get_userbyid(c.relowner) || ' ' "
            + "|| (SELECT string_agg(x::text, ',' ORDER BY x::text) FROM unnest(c.relacl) x) || ' ' "
            + "|| (SELECT string_agg(a.attacl::text, ',') FROM pg_attribute a WHERE a.attrelid = c.oid) || ' ' "
            + "|| obj_description(c.oid, 'pg_class') || ' ' || col_description(c.oid, 2) || ' ' "
            + "|| (SELECT string_agg(pg_get_indexdef(i.indexrelid) || i.indisclustered "
            + "|| obj_description(i.indexrelid, 'pg_class'), ',') FROM pg_index i WHERE i.indrelid = c.oid) || ' ' "
            + "|| c.reloptions::text || ' ' "
            + "|| (SELECT string_agg(a.attstattarget::text, ',') FROM pg_attribute a "
            + "WHERE a.attrelid = c.oid AND a.attstattarget >= 0) || ' ' "
            + "|| (SELECT string_agg(s.stxname || obj_description(s.oid, 'pg_statistic_ext'), ',') FROM pg_statistic_ext s WHERE s.stxrelid = c.oid) "
            + "FROM pg_class c WHERE c.oid = 'dc_src.listino'::regclass";

    private LiveEngine engine;

    @BeforeEach
    void motore() {
        engine = LiveEngine.require();
    }

    private void soloPostgres() {
        assumeTrue(engine.id().equals("postgresql"), "solo PostgreSQL");
    }

    /** Lì una vista materializzata si toglie e si ricrea senza una transazione che lo annulli. */
    @Test
    void suCockroachLaVistaMaterializzataSalvataTieneTutto() throws Exception {
        assumeTrue(engine.id().equals("cockroachdb"), "solo CockroachDB");
        try (DatabaseSession s = engine.open()) {
            createOnCockroach(s);
            try {
                assertFalse(s.plugin().transactionalDdl());
                String source = source(s, VIEW);
                assertFalse(source.contains("rowid"), source);
                StatementRun run = swap(s, source.replace("prezzo * 2", "prezzo * 3"));
                run.start(CompletableFuture.completedFuture(s)).join();

                assertEquals("30", value(s, "SELECT finale FROM dc_src.listino"));
                // Permessi, indici, commenti e proprietario; e nessun permesso nuovo dai privilegi predefiniti.
                assertEquals(source.replace("prezzo * 2", "prezzo * 3"), source(s, VIEW));
                assertTrue(source.contains("dc_src_lettore\" WITH GRANT OPTION") && source.contains("OWNER TO")
                        && source.contains("CREATE INDEX per_prezzo") && source.contains("elenco dei prezzi"), source);
                assertEquals("0", value(s, "SELECT count(*) FROM [SHOW GRANTS ON TABLE dc_src.listino] "
                        + "WHERE grantee = 'dc_src_estraneo'"));
            } finally {
                dropOnCockroach(s);
            }
        }
    }

    @Test
    void suCockroachUnErroreRimetteLaVistaDiPrima() throws Exception {
        assumeTrue(engine.id().equals("cockroachdb"), "solo CockroachDB");
        try (DatabaseSession s = engine.open()) {
            createOnCockroach(s);
            try {
                String source = source(s, VIEW);
                for (String wrong : List.of(source.replace("prezzo * 2", "prezzo * prezzo_inesistente"),
                        // Si scopre solo riempiendo la vista.
                        source.replace("prezzo * 2", "(prezzo // (id - 1))::INT8"),
                        // La vista nuova c'è già, ma non è completa.
                        source.replace("\"dc_src_lettore\"", "\"dc_src_nessuno\""))) {
                    assertNotEquals(source, wrong);
                    StatementRun run = swap(s, wrong);
                    assertThrows(CompletionException.class,
                            () -> run.start(CompletableFuture.completedFuture(s)).join(), wrong);
                    assertEquals(StatementRun.Restored.DONE, run.restored(), () -> wrong + run.restoreError());
                    assertEquals(source, source(s, VIEW));
                    assertEquals("20", value(s, "SELECT finale FROM dc_src.listino"));
                }
            } finally {
                dropOnCockroach(s);
            }
        }
    }

    /** Con la vista spariscono indici, vincoli, commenti, permessi, log e gruppo di aggiornamento: tornano tutti. */
    @Test
    void suOracleLaVistaMaterializzataSalvataTieneTuttoIlResto() throws Exception {
        assumeTrue(engine.id().equals("oracle"), "solo Oracle");
        try (DatabaseSession s = engine.open()) {
            createOnOracle(s);
            try {
                // Lo schema della sessione non è quello della vista, che nomina la tabella senza schema.
                run(s, "ALTER SESSION SET CURRENT_SCHEMA = SYSTEM");
                for (MetaNode view : ORACLE_VIEWS) {
                    // Una lettura sola: su Oracle il DDL di una vista materializzata costa anche venti secondi.
                    SourceDefinition before = definition(s, view);
                    String source = before.text();
                    String wanted = source.replace("id > 0", "id > 1");
                    assertNotEquals(source, wanted);
                    swap(s, view, wanted, before).start(CompletableFuture.completedFuture(s)).join();
                    assertEquals(lines(wanted), lines(source(s, view)));
                    // Quella su una tabella già pronta non si riempie da sé.
                    assertEquals(view.name().equals("PRONTA") ? "3" : "2",
                            value(s, "SELECT count(*) FROM dc_src." + view.name()));
                }
                String source = source(s, ORACLE_VIEWS.getFirst());
                for (String part : List.of("\"DC_SRC\".\"PER_NOME\"", "NOME_UNICO", "l''agenda", "il nome",
                        "\"DC_SRC\".\"DC_TOCCA\"", "TO \"DC_SRC_LETTORI\"", "MATERIALIZED VIEW LOG", "DBMS_REFRESH.ADD")) {
                    assertTrue(source.contains(part), part + source);
                }
                assertEquals("SYSTEM", value(s, "SELECT SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') FROM DUAL"));
            } finally {
                dropOnOracle(s);
            }
        }
    }

    @Test
    void suOracleUnErroreRimetteLaVistaDiPrima() throws Exception {
        assumeTrue(engine.id().equals("oracle"), "solo Oracle");
        try (DatabaseSession s = engine.open()) {
            createOnOracle(s);
            try {
                for (MetaNode view : List.of(oracleView("AGENDA"), oracleView("PRONTA"))) {
                    // Quella riletta dopo ogni errore è anche quella da cui parte il tentativo dopo.
                    SourceDefinition before = definition(s, view);
                    String source = before.text();
                    for (String wrong : List.of(source.replace("id > 0", "inesistente > 0"),
                            // La vista nuova c'è già, ma non è completa.
                            source + "\nGRANT SELECT ON dc_src." + view.name() + " TO dc_src_nessuno;")) {
                        assertNotEquals(source, wrong);
                        StatementRun run = swap(s, view, wrong, before);
                        assertThrows(CompletionException.class,
                                () -> run.start(CompletableFuture.completedFuture(s)).join(), wrong);
                        assertEquals(StatementRun.Restored.DONE, run.restored(), () -> wrong + run.restoreError());
                        before = definition(s, view);
                        assertEquals(lines(source), lines(before.text()));
                        assertEquals("3", value(s, "SELECT count(*) FROM dc_src." + view.name()));
                    }
                }
            } finally {
                dropOnOracle(s);
            }
        }
    }

    private static final List<MetaNode> ORACLE_VIEWS = List.of(oracleView("AGENDA"), oracleView("RIGHE"),
            oracleView("PRONTA"), oracleView("CON_CHIAVE"));

    private static MetaNode oracleView(String name) {
        return new MetaNode(MetaKind.MATERIALIZED_VIEW, name, null, "DC_SRC", null, null, "", false);
    }

    /** Senza ordine: il server elenca i permessi come capita. */
    private static List<String> lines(String text) {
        return text.lines().map(String::strip).filter(l -> !l.isEmpty()).sorted().toList();
    }

    private static void createOnOracle(DatabaseSession s) {
        dropOnOracle(s);
        for (String sql : List.of("CREATE USER dc_src NO AUTHENTICATION QUOTA UNLIMITED ON users",
                "GRANT CREATE TABLE, CREATE MATERIALIZED VIEW TO dc_src",
                "CREATE ROLE dc_src_lettori",
                "CREATE TABLE dc_src.clienti (id NUMBER(9) CONSTRAINT clienti_pk PRIMARY KEY, nome VARCHAR2(80 CHAR) NOT NULL)",
                "INSERT INTO dc_src.clienti SELECT level, 'n' || level FROM dual CONNECT BY level <= 3",
                "ALTER SESSION SET CURRENT_SCHEMA = dc_src",
                // La chiave primaria e il NOT NULL li copia il server; il resto è dell'utente.
                "CREATE MATERIALIZED VIEW agenda REFRESH COMPLETE ON DEMAND AS SELECT id, nome\n\nFROM clienti WHERE id > 0",
                "CREATE INDEX per_nome ON agenda (UPPER(nome) DESC)",
                "ALTER TABLE agenda ADD CONSTRAINT nome_unico UNIQUE (nome)",
                "COMMENT ON MATERIALIZED VIEW agenda IS 'l''agenda'", "COMMENT ON COLUMN agenda.nome IS 'il nome'",
                "CREATE TRIGGER dc_tocca BEFORE INSERT ON agenda FOR EACH ROW BEGIN NULL; END;",
                "GRANT SELECT ON agenda TO dc_src_lettori", "GRANT UPDATE (nome) ON agenda TO dc_src_lettori",
                "CREATE MATERIALIZED VIEW LOG ON agenda WITH PRIMARY KEY INCLUDING NEW VALUES",
                "BEGIN DBMS_REFRESH.MAKE('dc_src.gruppo', 'dc_src.agenda', SYSDATE + 1, 'SYSDATE + 1'); END;",
                // Senza chiave primaria: quella che ha l'ha messa l'utente.
                "CREATE MATERIALIZED VIEW righe REFRESH COMPLETE AS SELECT id, COUNT(*) n FROM clienti WHERE id > 0 GROUP BY id",
                "ALTER TABLE righe ADD PRIMARY KEY (id)", "GRANT SELECT ON righe TO dc_src_lettori",
                // Toglierla lascia la tabella con i suoi indici e permessi.
                "CREATE TABLE pronta AS SELECT id, nome FROM clienti", "CREATE INDEX pronta_nome ON pronta (nome)",
                "CREATE MATERIALIZED VIEW pronta ON PREBUILT TABLE REFRESH COMPLETE AS SELECT id, nome FROM clienti WHERE id > 0",
                "GRANT SELECT ON pronta TO dc_src_lettori",
                "CREATE MATERIALIZED VIEW LOG ON clienti WITH ROWID",
                "CREATE MATERIALIZED VIEW con_chiave REFRESH FAST WITH ROWID AS SELECT id, nome FROM clienti WHERE id > 0",
                "CREATE UNIQUE INDEX con_chiave_id ON con_chiave (id)",
                "ALTER TABLE con_chiave ADD CONSTRAINT con_chiave_id PRIMARY KEY (id)")) {
            run(s, sql);
        }
    }

    private static void dropOnOracle(DatabaseSession s) {
        LiveEngine.attempt(s, "ALTER SESSION SET CURRENT_SCHEMA = " + s.profile().user());
        LiveEngine.attempt(s, "BEGIN DBMS_REFRESH.DESTROY('dc_src.gruppo'); END;");
        LiveEngine.attempt(s, "DROP USER dc_src CASCADE");
        LiveEngine.attempt(s, "DROP ROLE dc_src_lettori");
    }

    private static void createOnCockroach(DatabaseSession s) {
        dropOnCockroach(s);
        for (String sql : List.of("CREATE SCHEMA dc_src", "CREATE USER dc_src_lettore", "CREATE USER dc_src_padrone",
                "CREATE USER dc_src_estraneo", "GRANT ALL ON SCHEMA dc_src TO dc_src_padrone",
                "CREATE TABLE dc_src.stato(id int PRIMARY KEY, prezzo int)", "INSERT INTO dc_src.stato VALUES (1, 10)",
                "GRANT SELECT ON dc_src.stato TO dc_src_padrone",
                "CREATE MATERIALIZED VIEW dc_src.listino AS SELECT id, prezzo * 2 AS finale FROM dc_src.stato",
                "CREATE INDEX per_prezzo ON dc_src.listino (finale DESC) STORING (id)",
                "COMMENT ON INDEX dc_src.listino@per_prezzo IS 'dal più caro'",
                "COMMENT ON VIEW dc_src.listino IS 'l''elenco dei prezzi'",
                "GRANT SELECT ON dc_src.listino TO dc_src_lettore WITH GRANT OPTION",
                "ALTER MATERIALIZED VIEW dc_src.listino OWNER TO dc_src_padrone",
                "ALTER DEFAULT PRIVILEGES IN SCHEMA dc_src GRANT SELECT ON TABLES TO dc_src_estraneo")) {
            run(s, sql);
        }
    }

    private static void dropOnCockroach(DatabaseSession s) {
        LiveEngine.attempt(s, "DROP SCHEMA dc_src CASCADE");
        for (String user : List.of("dc_src_lettore", "dc_src_padrone", "dc_src_estraneo")) {
            LiveEngine.attempt(s, "DROP USER " + user);
        }
    }

    /** Come «Salva» dove l'oggetto si toglie e si ricrea. */
    private static StatementRun swap(DatabaseSession s, String text) throws Exception {
        return swap(s, VIEW, text);
    }

    private static StatementRun swap(DatabaseSession s, MetaNode view, String text) throws Exception {
        return swap(s, view, text, definition(s, view));
    }

    private static StatementRun swap(DatabaseSession s, MetaNode view, String text, SourceDefinition before)
            throws Exception {
        var swap = s.plugin().sourceSwap(view, text, before).orElseThrow();
        return new StatementRun(swap.statements(), CONFIRMED, swap.restore());
    }

    @Test
    void laVistaMaterializzataSalvataTieneProprietarioPermessiEIlResto() throws Exception {
        soloPostgres();
        try (DatabaseSession s = engine.open(); DatabaseSession other = engine.open()) {
            create(s);
            try {
                String before = value(other, STATE);
                String source = source(s, VIEW);
                save(s, VIEW, source.replace("prezzo * 2", "prezzo * 3"));

                assertEquals(before, value(other, STATE));
                assertEquals("30", value(other, "SELECT finale FROM dc_src.listino"));
                // Da un privilegio predefinito nato dopo la vista: ricrearla non deve aprirla a nessuno.
                assertEquals("f", bool(other, "has_table_privilege('dc_src_estraneo', 'dc_src.listino', 'SELECT')"));
                run(s, "REFRESH MATERIALIZED VIEW CONCURRENTLY dc_src.listino");
                assertEquals(source.replace("prezzo * 2", "prezzo * 3"), source(s, VIEW));
            } finally {
                drop(s);
            }
        }
    }

    @Test
    void unaDefinizioneSbagliataLasciaLaVistaDiPrima() throws Exception {
        soloPostgres();
        for (boolean autoCommit : List.of(true, false)) {
            try (DatabaseSession s = engine.open(); DatabaseSession other = engine.open()) {
                create(s);
                try {
                    String before = value(other, STATE);
                    String wrong = source(s, VIEW).replace("prezzo * 2", "prezzo * prezzo_inesistente");
                    s.setAutoCommit(autoCommit).join();
                    if (!autoCommit) {
                        run(s, "INSERT INTO dc_src.stato VALUES (2, 20)");
                    }
                    assertTrue(assertThrows(CompletionException.class, () -> save(s, VIEW, wrong)).getMessage()
                            .contains("prezzo_inesistente"));
                    // Con il commit manuale resta in sospeso il lavoro di prima, e si può confermare.
                    assertEquals(!autoCommit, s.transactionPending());
                    s.commit().join();
                    assertEquals(before, value(other, STATE));
                    assertEquals("20", value(other, "SELECT finale FROM dc_src.listino"));
                    assertEquals(autoCommit ? "1" : "2", value(other, "SELECT count(*) FROM dc_src.stato"));
                } finally {
                    s.setAutoCommit(true).join();
                    drop(s);
                }
            }
        }
    }

    /** Un {@code CREATE OR REPLACE VIEW} senza le opzioni le toglie: {@code security_invoker} protegge le righe. */
    @Test
    void laVistaOrdinariaTieneLeOpzioni() throws Exception {
        soloPostgres();
        try (DatabaseSession s = engine.open()) {
            create(s);
            try {
                run(s, "CREATE VIEW dc_src.v WITH (security_barrier=true, check_option=local) AS "
                        + "SELECT id FROM dc_src.stato WHERE id > 0");
                MetaNode v = node(MetaKind.VIEW, "v", "");
                save(s, v, source(s, v).replace("id > 0", "id > 1"));
                assertEquals("{security_barrier=true,check_option=local}",
                        value(s, "SELECT reloptions::text FROM pg_class WHERE oid = 'dc_src.v'::regclass"));
            } finally {
                drop(s);
            }
        }
    }

    @Test
    void dueTriggerOmonimiSiLeggonoESiSalvanoUnoPerUno() throws Exception {
        soloPostgres();
        try (DatabaseSession s = engine.open()) {
            assumeTrue(Integer.parseInt(value(s, "SELECT current_setting('server_version_num')")) >= 140000,
                    "CREATE OR REPLACE TRIGGER c'è da PostgreSQL 14");
            create(s);
            try {
                run(s, "CREATE TABLE dc_src.archivio(id int PRIMARY KEY, prezzo int)");
                for (String f : List.of("aggiunta 11", "nuova 12")) {
                    run(s, "CREATE FUNCTION dc_src." + f.split(" ")[0] + "() RETURNS trigger LANGUAGE plpgsql AS "
                            + "$$BEGIN NEW.prezzo := NEW.prezzo + " + f.split(" ")[1] + "; RETURN NEW; END$$");
                }
                for (String t : List.of("stato", "archivio")) {
                    run(s, "CREATE TRIGGER scorte BEFORE INSERT ON dc_src." + t
                            + " FOR EACH ROW EXECUTE FUNCTION dc_src.aggiunta()");
                }
                MetaNode trigger = node(MetaKind.TRIGGER, "scorte", "archivio");
                String source = source(s, trigger);
                assertFalse(source.contains("stato"), source);
                save(s, trigger, source.replace("aggiunta()", "nuova()"));
                run(s, "INSERT INTO dc_src.stato VALUES (9, 3)");
                run(s, "INSERT INTO dc_src.archivio VALUES (9, 3)");
                assertEquals("14", value(s, "SELECT prezzo FROM dc_src.stato WHERE id = 9"));
                assertEquals("15", value(s, "SELECT prezzo FROM dc_src.archivio WHERE id = 9"));
            } finally {
                drop(s);
            }
        }
    }

    @Test
    void leFirmeDiUnaRoutineSiSalvanoInsieme() throws Exception {
        soloPostgres();
        try (DatabaseSession s = engine.open()) {
            create(s);
            try {
                run(s, "CREATE FUNCTION dc_src.scala(i int) RETURNS int LANGUAGE sql IMMUTABLE AS $$SELECT i*10$$");
                run(s, "CREATE FUNCTION dc_src.scala(i text) RETURNS text LANGUAGE sql IMMUTABLE AS $$SELECT i||'ABC'$$");
                MetaNode scala = node(MetaKind.FUNCTION, "scala", "");
                save(s, scala, source(s, scala).replace("i*10", "i*12"));
                assertEquals("48 ciaoABC", value(s, "SELECT dc_src.scala(4) || ' ' || dc_src.scala('ciao'::text)"));

                run(s, "CREATE PROCEDURE dc_src.aumenta(p int) LANGUAGE sql AS "
                        + "$$UPDATE dc_src.stato SET prezzo = prezzo + p$$");
                run(s, "CREATE PROCEDURE dc_src.aumenta(p text) LANGUAGE sql AS "
                        + "$$UPDATE dc_src.stato SET prezzo = prezzo + p::int$$");
                MetaNode aumenta = node(MetaKind.PROCEDURE, "aumenta", "");
                save(s, aumenta, source(s, aumenta).replace("prezzo + p$", "prezzo + p * 2$"));
                run(s, "CALL dc_src.aumenta(5)");
                run(s, "CALL dc_src.aumenta('5'::text)");
                assertEquals("25", value(s, "SELECT prezzo FROM dc_src.stato"));
            } finally {
                drop(s);
            }
        }
    }

    private static void create(DatabaseSession s) {
        drop(s);
        for (String sql : List.of("CREATE ROLE dc_src_lettore NOLOGIN", "CREATE ROLE dc_src_padrone NOLOGIN",
                "CREATE ROLE \"dc_src Estraneo\" NOLOGIN", "CREATE ROLE dc_src_estraneo NOLOGIN",
                "CREATE SCHEMA dc_src", "GRANT ALL ON SCHEMA dc_src TO dc_src_padrone",
                "CREATE TABLE dc_src.stato(id int PRIMARY KEY, prezzo int)", "INSERT INTO dc_src.stato VALUES (1,10)",
                "GRANT SELECT ON dc_src.stato TO dc_src_padrone",
                "CREATE MATERIALIZED VIEW dc_src.listino WITH (fillfactor=70) AS "
                        + "SELECT id, prezzo*2 AS finale FROM dc_src.stato",
                "CREATE UNIQUE INDEX chiave_listino ON dc_src.listino(id)",
                "COMMENT ON INDEX dc_src.chiave_listino IS 'chiave'",
                "ALTER MATERIALIZED VIEW dc_src.listino CLUSTER ON chiave_listino",
                "CREATE STATISTICS dc_src.st_listino ON id, finale FROM dc_src.listino",
                "COMMENT ON STATISTICS dc_src.st_listino IS 'insieme'",
                "ALTER MATERIALIZED VIEW dc_src.listino ALTER COLUMN finale SET STATISTICS 200",
                "COMMENT ON MATERIALIZED VIEW dc_src.listino IS 'elenco prezzi'",
                "COMMENT ON COLUMN dc_src.listino.finale IS 'l''ultimo prezzo'",
                "ALTER MATERIALIZED VIEW dc_src.listino OWNER TO dc_src_padrone",
                "GRANT SELECT ON dc_src.listino TO dc_src_lettore WITH GRANT OPTION",
                "GRANT SELECT (id) ON dc_src.listino TO \"dc_src Estraneo\"",
                "REVOKE TRUNCATE ON dc_src.listino FROM dc_src_padrone",
                "ALTER DEFAULT PRIVILEGES IN SCHEMA dc_src GRANT SELECT ON TABLES TO dc_src_estraneo")) {
            run(s, sql);
        }
    }

    private static void drop(DatabaseSession s) {
        LiveEngine.attempt(s, "DROP SCHEMA dc_src CASCADE");
        for (String role : List.of("dc_src_lettore", "dc_src_padrone", "\"dc_src Estraneo\"", "dc_src_estraneo")) {
            LiveEngine.attempt(s, "DROP OWNED BY " + role);
            LiveEngine.attempt(s, "DROP ROLE " + role);
        }
    }

    /** Come «Salva»: le istruzioni del plugin, divise come nella finestra, tutte o nessuna. */
    private static void save(DatabaseSession s, MetaNode node, String text) {
        List<String> statements = new SqlScriptSplitter(s.plugin().flavor())
                .split(s.plugin().replaceSourceSql(node, text)).stream().map(SqlStatement::text).toList();
        s.executeWhole(statements, CONFIRMED, n -> {}).join();
    }

    private static SourceDefinition definition(DatabaseSession s, MetaNode node) throws Exception {
        return s.metadata().definition(node).join();
    }

    private static String source(DatabaseSession s, MetaNode node) throws Exception {
        return s.metadata().source(node).join();
    }

    private static MetaNode node(MetaKind kind, String name, String detail) {
        return new MetaNode(kind, name, null, "dc_src", null, null, detail, true);
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, CONFIRMED).join();
    }

    private static String bool(DatabaseSession s, String expression) {
        return value(s, "SELECT CASE WHEN " + expression + " THEN 't' ELSE 'f' END");
    }

    private static String value(DatabaseSession s, String sql) {
        return String.valueOf(((ExecutionResult.Rows) s.execute(sql, CONFIRMED).join()).rows().getFirst().getFirst());
    }
}
