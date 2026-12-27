package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.features.SchemaComparison.Change;
import deer.client.app.features.SchemaComparison.Options;
import deer.client.app.features.SchemaComparison.Result;
import deer.client.app.features.SchemaComparison.TableDifference;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DataCompare;
import deer.client.engine.DataCompareScript;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le colonne calcolate su un server vero: il confronto di schemi le
 * rifà calcolate, e l'allineamento dei dati non le scrive. Gira solo con
 * {@code DEER_CLIENT_TEST_PG}; crea due schemi e li toglie.
 */
@Tag("servizio")
class ColonneCalcolateIntegrationTest {
    private static final String A = "dccalcolate_fatture";
    private static final String B = "Dccalcolate Portale";
    private static final String QB = "\"" + B + "\"";

    @TempDir
    private Path dir;
    private DatabaseSession s;

    @BeforeEach
    void apri() throws Exception {
        String url = System.getenv("DEER_CLIENT_TEST_PG");
        assumeTrue(url != null && !url.isBlank(), "DEER_CLIENT_TEST_PG non impostato");
        URI u = URI.create(url);
        ConnectionProfile profile = new ConnectionProfile("pg", "prova", "postgresql", u.getHost(), u.getPort(),
                u.getPath().substring(1), u.getUserInfo(), "", Map.of(), Environment.DEV, "", false, true, false);
        try (Secret pw = Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_PG_PASSWORD", ""))) {
            s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir)).open(profile, pw);
        }
        clean();
        run("CREATE SCHEMA " + A, "CREATE SCHEMA " + QB);
    }

    @AfterEach
    void chiudi() {
        if (s != null) {
            try {
                clean();
            } finally {
                s.close();
            }
        }
    }

    private void clean() {
        run("DROP SCHEMA IF EXISTS " + QB + " CASCADE", "DROP SCHEMA IF EXISTS " + A + " CASCADE");
    }

    /** Tabelle nuove, una colonna normale già lì, formule e tipi diversi, e il contrario. */
    @Test
    void dopoLoScriptLeDueCopieAccettanoGliStessiValori() throws Exception {
        String key = " (id int PRIMARY KEY, prezzo int, pezzi int, ";
        run("CREATE FUNCTION " + A + ".doppio(n int) RETURNS int IMMUTABLE LANGUAGE sql AS 'SELECT n * 2'",
                "CREATE FUNCTION " + QB + ".doppio(n int) RETURNS int IMMUTABLE LANGUAGE sql AS 'SELECT n * 2'",
                "CREATE TABLE " + A + ".fissa (id int PRIMARY KEY, tipo int GENERATED ALWAYS AS (10) STORED)",
                "CREATE TABLE " + A + ".movimenti" + key + "totale int GENERATED ALWAYS AS (prezzo * pezzi) STORED)",
                "COMMENT ON COLUMN " + A + ".movimenti.totale IS 'prezzo per pezzi'",
                // «Era»: una colonna normale con lo stesso valore, e indici, condizioni e chiavi che la usano.
                "CREATE TABLE " + A + ".era (id int, tipo int GENERATED ALWAYS AS (10) STORED NOT NULL, nota text,"
                        + " PRIMARY KEY (id, tipo))",
                "CREATE INDEX era_nota ON " + A + ".era (nota) WHERE tipo > 5",
                "CREATE UNIQUE INDEX era_tipo ON " + A + ".era (tipo, nota)",
                "CREATE TABLE " + QB + ".era (id int, tipo int DEFAULT 10 NOT NULL, nota text,"
                        + " PRIMARY KEY (id, tipo))",
                "CREATE INDEX era_nota ON " + QB + ".era (nota) WHERE tipo > 5",
                "CREATE UNIQUE INDEX era_tipo ON " + QB + ".era (tipo, nota)",
                "INSERT INTO " + QB + ".era VALUES (1, 99, 'a')",
                // La formula nomina una colonna nuova, e quella vecchia una che sparisce.
                "CREATE TABLE " + A + ".formula (totale int GENERATED ALWAYS AS (importo * 2) STORED, importo int)",
                "CREATE TABLE " + QB + ".formula (prezzo int, totale int GENERATED ALWAYS AS (prezzo * 3) STORED)",
                // Una funzione dello schema, e il tipo di una colonna che la formula usa.
                "CREATE TABLE " + A + ".funzione (n int, m bigint, d int GENERATED ALWAYS AS (" + A
                        + ".doppio(n)) STORED, p bigint GENERATED ALWAYS AS (m + 1) STORED)",
                "CREATE TABLE " + QB + ".funzione (n int, m int, d int GENERATED ALWAYS AS (" + QB
                        + ".doppio(n)) STORED, p bigint GENERATED ALWAYS AS (m + 1) STORED)",
                // Calcolata solo nella destinazione: i valori restano.
                "CREATE TABLE " + A + ".normale (id int, tipo int DEFAULT 3 NOT NULL)",
                "CREATE TABLE " + QB + ".normale (id int, tipo int GENERATED ALWAYS AS (id + 1) STORED)",
                "INSERT INTO " + QB + ".normale (id) VALUES (4)");

        Result before = compare();
        assertEquals(List.of("era CHANGED", "fissa ADDED", "formula CHANGED", "funzione CHANGED", "movimenti ADDED",
                "normale CHANGED"), before.tables().stream().map(t -> t.name() + " " + t.change()).toList());
        TableDifference funzione = before.tables().get(3);
        assertEquals(List.of("m"), funzione.items().stream().map(SchemaComparison.ItemDifference::name).toList(),
                "la funzione dell'altro schema è la stessa cosa");
        String script = migrate(before);

        Result after = compare();
        assertEquals(List.of(), after.differences(), script);
        assertEquals("5", one("SELECT count(*) FROM information_schema.columns WHERE table_schema = '" + B
                + "' AND table_name <> 'normale' AND is_generated = 'ALWAYS' AND column_name IN ('tipo', 'totale',"
                + " 'd', 'p') AND NOT (table_name = 'funzione' AND column_name = 'd')"), script);
        assertEquals("prezzo per pezzi", one("SELECT col_description('" + QB + ".movimenti'::regclass, 4)"), script);
        assertEquals("[1, 10, a]", row("SELECT id, tipo, nota FROM " + QB + ".era"), script);
        assertEquals("[4, 5]", row("SELECT * FROM " + QB + ".normale"), "una colonna normale tiene i suoi valori");
        assertEquals("428C9", state("INSERT INTO " + QB + ".fissa VALUES (1, 99)"));
        run("INSERT INTO " + QB + ".movimenti (id, prezzo, pezzi) VALUES (1, 6, 7)",
                "INSERT INTO " + QB + ".funzione (n, m) VALUES (21, 5000000000)");
        assertEquals("42", one("SELECT totale FROM " + QB + ".movimenti"));
        assertEquals("[42, 5000000001]", row("SELECT d, p FROM " + QB + ".funzione"));
    }

    /** Dalla 18 una colonna calcolata può essere virtuale, e non si converte. */
    @Test
    void unaColonnaVirtualeRestaVirtuale() throws Exception {
        assumeTrue(virtual(), "colonne virtuali solo dalla 18");
        run("CREATE TABLE " + A + ".nuova (id int, v int GENERATED ALWAYS AS (id + 1) VIRTUAL)",
                "CREATE TABLE " + A + ".salvata (id int, v int GENERATED ALWAYS AS (id + 1) STORED)",
                "CREATE TABLE " + QB + ".salvata (id int, v int GENERATED ALWAYS AS (id + 1) VIRTUAL)",
                "CREATE TABLE " + A + ".tolta (id int, v int)",
                "CREATE TABLE " + QB + ".tolta (id int, v int GENERATED ALWAYS AS (id + 1) VIRTUAL)");
        Result before = compare();
        assertEquals(3, before.differences().size());
        String script = migrate(before);
        assertEquals(List.of(), compare().differences(), script);
        assertEquals("[v, s, ]", row("SELECT " + String.join(", ", List.of("nuova", "salvata", "tolta").stream()
                .map(t -> "(SELECT attgenerated FROM pg_attribute WHERE attrelid = '" + QB + "." + t
                        + "'::regclass AND attname = 'v')").toList())), script);
    }

    /** Insieme spariscono o cambiano tipo le colonne che la formula usava: prima si smette di calcolare. */
    @Test
    void unaColonnaCheDiventaNormaleTieneISuoiValori() throws Exception {
        List<String> kinds = virtual() ? List.of("STORED", "VIRTUAL") : List.of("STORED");
        for (String kind : kinds) {
            run("CREATE TABLE " + A + "." + kind + " (id bigint, v bigint DEFAULT 3 NOT NULL)",
                    "COMMENT ON COLUMN " + A + "." + kind + ".v IS 'il totale'",
                    "CREATE TABLE " + QB + "." + kind + " (id int, base int, v int GENERATED ALWAYS AS (id + base) "
                            + kind + ")",
                    "COMMENT ON COLUMN " + QB + "." + kind + ".v IS 'il totale'",
                    "INSERT INTO " + QB + "." + kind + " (id, base) VALUES (4, 38)");
        }
        String script = migrate(compare());
        assertEquals(List.of(), compare().differences(), script);
        for (String kind : kinds) {
            assertEquals("[4, 42]", row("SELECT id, v FROM " + QB + "." + kind), script);
        }
    }

    /** Il progettista di tabelle cambia la formula, e poi la toglie. */
    @Test
    void nelProgettistaCambiareLaFormulaNonCambiaIlResto() throws Exception {
        for (String kind : virtual() ? List.of("STORED", "VIRTUAL") : List.of("STORED")) {
            run("CREATE TABLE " + QB + "." + kind + " (id serial, base int, v int GENERATED ALWAYS AS (base * 2) "
                    + kind + ")", "INSERT INTO " + QB + "." + kind + " (base) VALUES (4)");
            MetaNode table = new MetaNode(MetaKind.TABLE, kind.toLowerCase(java.util.Locale.ROOT), null, B, null, null,
                    "", false);
            design(table, "(base * 2)", "(base * 2)");
            design(table, "(base * 2)", "base * 3");
            assertEquals(kind.substring(0, 1).toLowerCase(java.util.Locale.ROOT), one("SELECT attgenerated FROM"
                    + " pg_attribute WHERE attrelid = '" + QB + "." + kind + "'::regclass AND attname = 'v'"));
            assertEquals("[1, 4, 12]", row("SELECT id, base, v FROM " + QB + "." + kind));
            assertEquals("GENERATED ALWAYS AS ((base * 3)) " + kind, reread(table));
            // Dopo «Applica» con il commit manuale la rilegge questa connessione, l'unica che vede la modifica.
            s.setAutoCommit(false).join();
            design(table, "(base * 3)", "base * 4");
            assertEquals("GENERATED ALWAYS AS ((base * 4)) " + kind, reread(table));
            s.rollback().join();
            s.setAutoCommit(true).join();
            design(table, "(base * 3)", "");
            run("UPDATE " + QB + "." + kind + " SET base = 5");
            assertEquals("[1, 5, 12]", row("SELECT id, base, v FROM " + QB + "." + kind));
        }
    }

    /** Come nel progettista: legge la tabella, scrive un'altra formula ed esegue lo script. */
    private void design(MetaNode table, String shown, String formula) throws Exception {
        TableSpec before = TableSpec.fromTableInfo(s.metadata().tableToEdit(table).join());
        TableSpec after = before.withColumns(before.columns().stream().map(TableDesigner.ColumnRow::new).map(r -> {
            if (r.name.get().equals("v")) {
                assertEquals(shown, r.defaultValue.get());
                r.defaultValue.set(formula);
            }
            return r.toSpec();
        }).toList());
        List<String> script = TableDiff.alterStatements(before, after, new PluginDdlDialect(s.plugin()));
        assertEquals(shown.equals(formula), script.isEmpty(), script.toString());
        run(script.stream().filter(st -> !st.startsWith("--")).toArray(String[]::new));
    }

    private String reread(MetaNode table) {
        return s.tableInfo(table).join().orElseThrow().columns().getLast().generation();
    }

    private boolean virtual() {
        return Integer.parseInt(one("SELECT current_setting('server_version_num')")) >= 180_000;
    }

    @Test
    void lAllineamentoDeiDatiArrivaInFondo() throws Exception {
        String columns = " (id int GENERATED ALWAYS AS IDENTITY PRIMARY KEY, prezzo int, pezzi int,"
                + " totale int GENERATED ALWAYS AS (prezzo * pezzi) STORED)";
        run("CREATE TABLE " + A + ".righe" + columns, "CREATE TABLE " + QB + ".righe" + columns,
                "INSERT INTO " + A + ".righe (id, prezzo, pezzi) OVERRIDING SYSTEM VALUE VALUES (1, 10, 3), (2, 2, 7)",
                "INSERT INTO " + QB + ".righe (id, prezzo, pezzi) OVERRIDING SYSTEM VALUE"
                        + " VALUES (1, 5, 3), (9, 40, 4)");
        MetaNode right = new MetaNode(MetaKind.TABLE, "righe", null, B, null, null, "", false);
        TableInfo info = s.metadata().tableInfo(right).thenCompose(t -> {
            try {
                return s.metadata().comparableTables(List.of(t));
            } catch (DatabaseException e) {
                throw new CompletionException(e);
            }
        }).join().getFirst();
        var left = new DataCompare.Source(s, "SELECT * FROM " + A + ".righe ORDER BY id");
        var target = new DataCompare.Source(s, "SELECT * FROM " + QB + ".righe ORDER BY id");
        var r = new DataCompare().run(left, target, List.of("id")).join();
        List<String> script = DataCompareScript.statements(r, s.plugin(), info);
        assertEquals(3, script.size(), script.toString());
        assertTrue(script.stream().skip(1).noneMatch(st -> st.contains("totale")), script.toString());
        run(script.toArray(String[]::new));
        assertTrue(new DataCompare().run(left, target, List.of("id")).join().same(), script.toString());
        assertEquals("[2, 14]", row("SELECT count(*), max(totale) FILTER (WHERE id = 2) FROM " + QB + ".righe"));
    }

    private Result compare() throws Exception {
        return SchemaComparison.compare(SchemaCompareView.tables(s.metadata(), new SchemaRef(null, A), true).join(),
                SchemaCompareView.tables(s.metadata(), new SchemaRef(null, B), true).join(), Options.DEFAULT);
    }

    private String migrate(Result r) {
        assertTrue(r.count(Change.REMOVED) == 0);
        List<String> statements = SchemaComparison.migration(r, new PluginDdlDialect(s.plugin()), A, null, B, false);
        String script = DdlScript.join(statements);
        try {
            run(statements.stream().filter(st -> !st.startsWith("--")).toArray(String[]::new));
        } catch (CompletionException e) {
            throw new AssertionError(script, e);
        }
        return script;
    }

    private void run(String... statements) {
        for (String sql : statements) {
            s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
        }
    }

    private String state(String sql) {
        var e = assertThrows(CompletionException.class, () -> run(sql));
        return ((DatabaseException) e.getCause()).sqlState();
    }

    private String one(String sql) {
        String row = row(sql);
        return row.substring(1, row.length() - 1);
    }

    private String row(String sql) {
        var rows = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        assertEquals(1, rows.rows().size(), sql);
        return rows.rows().getFirst().toString();
    }
}
