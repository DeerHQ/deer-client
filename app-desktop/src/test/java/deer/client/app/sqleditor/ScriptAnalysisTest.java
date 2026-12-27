package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.ColumnRef;
import deer.client.sqltools.TableRef;
import deer.client.sqltools.check.Diagnostic;
import deer.client.sqltools.check.SqlLinter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ScriptAnalysisTest {
    private static final Set<SqlLinter.Rule> ALL = EnumSet.allOf(SqlLinter.Rule.class);

    /** Istruzioni con errori di sintassi, nomi sconosciuti e ambigui, avvisi del linter, comandi e variabili. */
    private static final String[] STATEMENTS = {
        "SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id;\n",
        "SELECT * FROM clianti;\n",
        "SELECT id FROM clienti, ordini;\n",
        "SELECT c.nomee, citta, prezzo FROM clienti c;\n",
        "UPDATE ordini SET importo = 0;\n",
        "DELETE FROM ordini WHERE importo = NULL;\n",
        "SELECT FROM WHERE;\n",
        "SELEC nome FROM clienti;\n",
        "@set anno = 2024\n",
        "SELECT nome FROM clienti WHERE citta = ${anno} AND id = :id;\n",
        "SELECT nome FROM WHERE ${anno};\n",
        "-- lint:ignore select-star\nSELECT * FROM ordini;\n",
        "-- lint:ignore all\n",
        "SELECT f.numero, f.totale FROM vendite.fatture f;\n",
        "SELECT x FROM altro.tabella;\n",
        "WITH r AS (SELECT id, nome FROM clienti) SELECT r.nome, r.eta FROM r ORDER BY 1;\n",
        "SELECT a FROM clienti\n\nSELECT importo FROM ordini;\n",
        "CREATE FUNCTION f(p int) RETURNS int AS $$ SELECT importo FROM ordini WHERE id = p; SELECT zz FROM clienti $$"
                + " LANGUAGE sql;\n",
        "DO $$ BEGIN UPDATE ordini SET importo = 1; DELETE FROM clianti; END $$;\n",
        "BEGIN\n  UPDATE ordini SET importo = 1;\n  DELETE FROM clienti WHERE nome LIKE '%x';\nEND;\n/\n",
        "SELECT nome FROM clienti WHERE id NOT IN (SELECT cliente_id FROM ordini);\n",
    };

    private static final String[] PIECES = {";", "\n", "\n\n", "'", "$$", "/*", "*/", "-- x\n", " x", "(", ")", ",",
        " FROM clienti", "SELECT ", " WHERE id = nome", "\n/\n", "BEGIN", " END", "${anno}", "@", "*"};

    /** Un catalogo in memoria: ciò che contiene è caricato. */
    private static final class Catalog implements CatalogView {
        private final Map<String, List<TableRef>> tables = new HashMap<>();
        private final Map<String, List<ColumnRef>> columns = new HashMap<>();
        private long revision;

        Catalog table(String schema, String name, String... cols) {
            tables.computeIfAbsent(schema == null ? "" : schema, k -> new ArrayList<>())
                    .add(new TableRef(schema, name, TableRef.Kind.TABLE));
            List<ColumnRef> list = new ArrayList<>();
            for (String c : cols) {
                list.add(new ColumnRef(c, "text"));
            }
            columns.put(key(schema, name), list);
            revision++;
            return this;
        }

        private static String key(String schema, String name) {
            return (schema == null ? "" : schema.toLowerCase(Locale.ROOT)) + "." + name.toLowerCase(Locale.ROOT);
        }

        @Override
        public List<String> schemas() {
            return List.copyOf(tables.keySet());
        }

        @Override
        public List<TableRef> tables(String schemaOrNull) {
            return loadedTables(schemaOrNull).orElse(List.of());
        }

        @Override
        public List<ColumnRef> columns(TableRef table) {
            return loadedColumns(table).orElse(List.of());
        }

        @Override
        public Optional<List<TableRef>> loadedTables(String schemaOrNull) {
            return Optional.ofNullable(tables.get(schemaOrNull == null ? "" : schemaOrNull));
        }

        @Override
        public List<String> loadedSchemas() {
            return List.copyOf(tables.keySet());
        }

        @Override
        public Optional<List<ColumnRef>> loadedColumns(TableRef table) {
            return Optional.ofNullable(columns.get(key(table.schema(), table.name())));
        }

        /** Cresce a ogni tabella aggiunta: l'analisi tiene i problemi delle istruzioni finché non cambia. */
        @Override
        public long revision() {
            return revision;
        }

        @Override
        public Optional<Boolean> indexed(TableRef table, String column) {
            return Optional.of(column.equalsIgnoreCase("nome"));
        }

        @Override
        public Optional<Boolean> nullable(TableRef table, String column) {
            return Optional.of(!column.equalsIgnoreCase("id"));
        }
    }

    private static Catalog shop() {
        return new Catalog().table(null, "clienti", "id", "nome", "citta")
                .table(null, "ordini", "id", "cliente_id", "importo")
                .table("vendite", "fatture", "id", "numero");
    }

    private static ScriptAnalysis.Request request(String text, SqlFlavor flavor, CatalogView catalog) {
        return new ScriptAnalysis.Request(text, flavor, catalog, n -> n.equalsIgnoreCase("dual"), true, ALL);
    }

    private static String script(Random r, int statements) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < statements; k++) {
            sb.append(STATEMENTS[r.nextInt(STATEMENTS.length)]);
        }
        return sb.toString();
    }

    private static String edit(Random r, String text) {
        int pos = r.nextInt(text.length() + 1);
        int removed = r.nextInt(Math.min(6, text.length() - pos) + 1);
        String inserted = switch (r.nextInt(4)) {
            case 0 -> "";
            case 1 -> STATEMENTS[r.nextInt(STATEMENTS.length)];
            default -> PIECES[r.nextInt(PIECES.length)];
        };
        if (removed == 0 && inserted.isEmpty()) {
            inserted = "x";
        }
        return text.substring(0, pos) + inserted + text.substring(pos + removed);
    }

    private static void assertSame(ScriptAnalysis.Result expected, ScriptAnalysis.Result actual, String where) {
        assertEquals(expected.diagnostics(), actual.diagnostics(), where);
        assertEquals(expected.schemas(), actual.schemas(), where);
        assertEquals(expected.statements(), actual.statements(), where);
        assertEquals(expected.variables() == null, actual.variables() == null, where);
        if (expected.variables() != null) {
            assertEquals(expected.variables().definitions(), actual.variables().definitions(), where);
            assertEquals(expected.variables().uses(), actual.variables().uses(), where);
        }
    }

    /**
     * Prova d'oro: dopo modifiche casuali, i problemi dell'analisi con la cache
     * sono identici a quelli dell'analisi completa, in ogni dialetto con una
     * grammatica e in uno senza. L'analisi tiene le istruzioni del documento
     * da una modifica all'altra, come nell'editor: non divide mai lo script da
     * capo, e a giri alterni riceve il modello che l'editor ha già.
     */
    @Test
    void dopo_modifiche_casuali_i_problemi_sono_quelli_dell_analisi_completa() {
        Catalog catalog = shop();
        int withProblems = 0;
        for (SqlFlavor flavor : new SqlFlavor[] {SqlFlavor.POSTGRESQL, SqlFlavor.ORACLE, SqlFlavor.SQLITE,
            SqlFlavor.MYSQL}) {
            for (long max : new long[] {64L << 20, 8_000}) {
                ScriptAnalysis analysis = new ScriptAnalysis(max);
                Random r = new Random(117);
                for (int round = 0; round < 150; round++) {
                    String text = script(r, 1 + r.nextInt(12));
                    ScriptAnalysis.Models models = new ScriptAnalysis.Models();
                    ScriptModel editor = null;
                    for (int e = 0; e <= 4; e++) {
                        ScriptAnalysis.Result expected = ScriptAnalysis.full(request(text, flavor, catalog));
                        if (round % 2 == 0) {
                            editor = ScriptModel.next(editor, text, flavor);
                            models.offer(editor);
                        }
                        ScriptAnalysis.Result actual = analysis.run(request(text, flavor, catalog), models,
                                () -> false);
                        assertSame(expected, actual, flavor.name() + " giro " + round + "." + e + " testo «" + text + "»");
                        withProblems += actual.diagnostics().isEmpty() ? 0 : 1;
                        text = edit(r, text);
                    }
                }
            }
        }
        // La prova vale solo se i testi hanno davvero dei problemi da confrontare.
        assertTrue(withProblems > 4000, "testi con problemi: " + withProblems);
    }

    @Test
    void dopo_un_tasto_grammatica_linter_e_variabili_rileggono_una_sola_istruzione() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 200; k++) {
            sb.append("UPDATE ordini SET importo = ").append(k).append(" WHERE id = ").append(k).append(";\n");
        }
        String text = sb.toString();
        ScriptAnalysis analysis = new ScriptAnalysis(64L << 20);
        Catalog catalog = shop();
        ScriptAnalysis.Result first = analysis.run(request(text, SqlFlavor.SQLITE, catalog), () -> false);
        assertEquals(200, first.parsed());
        assertEquals(200, first.linted());
        assertEquals(200, first.tracked());
        int pos = text.indexOf("importo", text.length() / 2);
        String edited = text.substring(0, pos) + "x" + text.substring(pos);
        ScriptAnalysis.Result result = analysis.run(request(edited, SqlFlavor.SQLITE, catalog), () -> false);
        assertEquals(200, result.statements());
        assertEquals(1, result.parsed());
        assertEquals(1, result.linted());
        assertEquals(1, result.tracked());
        assertEquals(List.of(Diagnostic.UNKNOWN_COLUMN), result.diagnostics().stream().map(Diagnostic::rule).toList());
        assertEquals(pos, result.diagnostics().getFirst().start());
    }

    /**
     * Dopo un tasto l'analisi non rilegge il documento: le istruzioni
     * prima e dopo la modifica si ritrovano senza cercarle in cache, e tabelle
     * e colonne si ricontrollano con il catalogo solo nel tratto riletto.
     */
    @Test
    void dopo_un_tasto_il_documento_ricontrolla_solo_il_tratto_cambiato() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 500; k++) {
            sb.append("-- passo ").append(k).append('\n');
            sb.append("UPDATE ordini SET importo = ").append(k).append(" WHERE id = ").append(k).append(";\n");
        }
        String text = sb.toString();
        ScriptAnalysis analysis = new ScriptAnalysis(64L << 20);
        Catalog catalog = shop();
        ScriptAnalysis.Models models = new ScriptAnalysis.Models();
        ScriptModel model = ScriptModel.of(text, SqlFlavor.SQLITE);
        models.offer(model);
        ScriptAnalysis.Result first = analysis.run(request(text, SqlFlavor.SQLITE, catalog), models, () -> false);
        assertEquals(500, first.checked());
        assertEquals(0, first.reused());

        int pos = text.indexOf("importo", text.length() / 2) + "importo".length();
        String edited = text.substring(0, pos) + "x" + text.substring(pos);
        models.offer(ScriptModel.next(model, edited, SqlFlavor.SQLITE, pos, text.length() - pos));
        ScriptAnalysis.Result result = analysis.run(request(edited, SqlFlavor.SQLITE, catalog), models, () -> false);
        assertEquals(500, result.statements());
        assertEquals(1, result.parsed());
        // Il modello rilegge l'istruzione toccata e le due prima: tutte le altre restano quelle del documento.
        assertTrue(result.reused() >= 497, "ritrovate " + result.reused());
        assertTrue(result.checked() <= 3, "controllate " + result.checked());
        assertEquals(List.of(Diagnostic.UNKNOWN_COLUMN), result.diagnostics().stream().map(Diagnostic::rule).toList());
        assertEquals(pos - "importo".length(), result.diagnostics().getFirst().start());
        assertSame(ScriptAnalysis.full(request(edited, SqlFlavor.SQLITE, catalog)), result, "dopo un tasto");

        // Il catalogo carica la colonna: cambia la revisione e si ricontrolla tutto, senza rileggere.
        catalog.table(null, "ordini", "id", "cliente_id", "importo", "importox");
        ScriptAnalysis.Result after = analysis.run(request(edited, SqlFlavor.SQLITE, catalog), models, () -> false);
        assertEquals(0, after.parsed());
        assertEquals(500, after.checked());
        assertSame(ScriptAnalysis.full(request(edited, SqlFlavor.SQLITE, catalog)), after, "catalogo cambiato");
    }

    /**
     * La cache tiene ciò che dipende dal testo e dal dialetto; il catalogo
     * entra dopo. Quando il catalogo cambia i problemi lo seguono subito, e la
     * grammatica non rilegge nulla.
     */
    @Test
    void quando_il_catalogo_cambia_i_problemi_lo_seguono_senza_rileggere() {
        String text = "SELECT nome, eta FROM clienti;\nSELECT numero FROM vendite.fatture;\n";
        ScriptAnalysis analysis = new ScriptAnalysis(64L << 20);
        ScriptAnalysis.Result before = analysis.run(request(text, SqlFlavor.POSTGRESQL, shop()), () -> false);
        assertEquals(2, before.parsed());
        assertEquals(List.of("unknown-column"), before.diagnostics().stream().map(Diagnostic::rule).toList());

        // Il catalogo ha caricato la colonna che mancava e non ha più la tabella delle fatture.
        Catalog changed = new Catalog().table(null, "clienti", "id", "nome", "citta", "eta").table("vendite", "note");
        ScriptAnalysis.Result after = analysis.run(request(text, SqlFlavor.POSTGRESQL, changed), () -> false);
        assertEquals(0, after.parsed());
        assertEquals(List.of("unknown-table"), after.diagnostics().stream().map(Diagnostic::rule).toList());
        assertSame(ScriptAnalysis.full(request(text, SqlFlavor.POSTGRESQL, changed)), after, "catalogo cambiato");

        // Senza catalogo non si giudica nulla; con quello di prima tornano i problemi di prima.
        assertTrue(analysis.run(request(text, SqlFlavor.POSTGRESQL, CatalogView.EMPTY), () -> false).diagnostics()
                .isEmpty());
        ScriptAnalysis.Result again = analysis.run(request(text, SqlFlavor.POSTGRESQL, shop()), () -> false);
        assertEquals(0, again.parsed());
        assertEquals(before.diagnostics(), again.diagnostics());
    }

    @Test
    void quando_il_dialetto_cambia_si_rilegge_con_la_grammatica_nuova() {
        // «::» è un cast per PostgreSQL e un errore di sintassi per SQLite.
        String text = "SELECT id::text FROM clienti;\n";
        ScriptAnalysis analysis = new ScriptAnalysis(64L << 20);
        Catalog catalog = shop();
        ScriptAnalysis.Result postgres = analysis.run(request(text, SqlFlavor.POSTGRESQL, catalog), () -> false);
        assertTrue(postgres.diagnostics().isEmpty(), postgres.diagnostics().toString());
        ScriptAnalysis.Result sqlite = analysis.run(request(text, SqlFlavor.SQLITE, catalog), () -> false);
        assertEquals(1, sqlite.parsed());
        assertTrue(sqlite.diagnostics().stream().anyMatch(d -> d.rule().equals(Diagnostic.SYNTAX)),
                sqlite.diagnostics().toString());
        assertSame(ScriptAnalysis.full(request(text, SqlFlavor.SQLITE, catalog)), sqlite, "sqlite");
        // Un dialetto senza grammatica non passa dalla cache.
        ScriptAnalysis.Result mysql = analysis.run(request(text, SqlFlavor.MYSQL, catalog), () -> false);
        assertSame(ScriptAnalysis.full(request(text, SqlFlavor.MYSQL, catalog)), mysql, "mysql");
        assertEquals(2, analysis.cacheStats().entries());
    }

    @Test
    void quando_le_regole_del_linter_cambiano_gli_avvisi_le_seguono() {
        String text = "SELECT * FROM ordini;\n";
        ScriptAnalysis analysis = new ScriptAnalysis(64L << 20);
        assertEquals(List.of("select-star"), analysis.run(request(text, SqlFlavor.SQLITE, shop()), () -> false)
                .diagnostics().stream().map(Diagnostic::rule).toList());
        ScriptAnalysis.Result off = analysis.run(new ScriptAnalysis.Request(text, SqlFlavor.SQLITE, shop(), n -> false,
                true, EnumSet.noneOf(SqlLinter.Rule.class)), () -> false);
        assertTrue(off.diagnostics().isEmpty());
        assertEquals(0, off.parsed());
    }

    @Test
    void la_cache_non_supera_il_peso_massimo() {
        long max = 20_000;
        ScriptAnalysis analysis = new ScriptAnalysis(max);
        Catalog catalog = shop();
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 500; k++) {
            sb.append("SELECT nome FROM clienti WHERE id = ").append(k).append(";\n");
        }
        String text = sb.toString();
        ScriptAnalysis.Result first = analysis.run(request(text, SqlFlavor.ORACLE, catalog), () -> false);
        assertEquals(500, first.parsed());
        assertTrue(analysis.cacheStats().weight() <= max, analysis.cacheStats().toString());
        assertTrue(analysis.cacheStats().entries() < 500, analysis.cacheStats().toString());
        // Sono rimaste le ultime: le prime sono uscite, e rileggerle dà comunque il risultato completo.
        String tail = text.substring(text.indexOf("SELECT nome FROM clienti WHERE id = 495;"));
        assertEquals(0, analysis.run(request(tail, SqlFlavor.ORACLE, catalog), () -> false).parsed());
        ScriptAnalysis.Result second = analysis.run(request(text, SqlFlavor.ORACLE, catalog), () -> false);
        assertTrue(second.parsed() > 0, "rilette " + second.parsed());
        assertTrue(analysis.cacheStats().weight() <= max, analysis.cacheStats().toString());
        assertSame(ScriptAnalysis.full(request(text, SqlFlavor.ORACLE, catalog)), second, "cache piccola");
    }

    @Test
    void una_modifica_ferma_l_analisi_in_corso() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 300; k++) {
            sb.append("SELECT nome FROM clienti WHERE id = ").append(k).append(";\n");
        }
        String text = sb.toString();
        ScriptAnalysis analysis = new ScriptAnalysis(64L << 20);
        AtomicInteger asked = new AtomicInteger();
        assertThrows(CancellationException.class,
                () -> analysis.run(request(text, SqlFlavor.POSTGRESQL, shop()), () -> asked.incrementAndGet() > 100));
        // Ciò che la grammatica ha letto prima di fermarsi serve all'analisi successiva.
        ScriptAnalysis.Result next = analysis.run(request(text, SqlFlavor.POSTGRESQL, shop()), () -> false);
        assertFalse(next.parsed() == 0 || next.parsed() == 300, "rilette " + next.parsed());
        assertSame(ScriptAnalysis.full(request(text, SqlFlavor.POSTGRESQL, shop())), next, "dopo l'annullamento");
    }

    @Test
    void il_testo_da_analizzare_toglie_comandi_e_variabili_senza_spostare_le_posizioni() {
        String text = "@set anno = 2024\nSELECT * FROM t WHERE y = ${anno};";
        String masked = ScriptAnalysis.maskScript(text);
        assertEquals(text.length(), masked.length());
        assertEquals(" ".repeat(16) + "\nSELECT * FROM t WHERE y = 'vvvv' ;", masked);
        assertEquals("SELECT 'v' ", ScriptAnalysis.maskScript("SELECT ${a}"));
    }
}
