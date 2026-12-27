package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.ColumnRef;
import deer.client.sqltools.TableRef;
import deer.client.sqltools.check.SqlLinter;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * La misura a caldo dell'analisi dopo un tasto, fuori dall'interfaccia:
 * gira solo con {@code DEER_BENCH=1}. Lo script è quello della prova
 * {@code budget}; i tasti si scrivono a metà, uno alla volta, e il modello
 * si aggiorna dicendo il tratto cambiato, come nell'editor.
 */
class ScriptAnalysisBench {
    private static final int KEYS = 200;
    private static final int MEASURED = 50;
    /** -1 con {@code DEER_BENCH_NOREV}: il catalogo non dice la revisione, e ogni analisi lo rilegge. */
    private static final long REVISION = System.getenv("DEER_BENCH_NOREV") != null ? -1 : 0;

    /** Un catalogo con la tabella dello script: il controllo dei nomi lavora davvero. */
    private static final CatalogView CATALOG = new CatalogView() {
        private final List<TableRef> tables = List.of(new TableRef(null, "righe", TableRef.Kind.TABLE));
        private final List<ColumnRef> columns = List.of(new ColumnRef("id", "int"), new ColumnRef("importo", "real"),
                new ColumnRef("nome", "text"), new ColumnRef("creato", "text"));

        @Override
        public List<String> schemas() {
            return List.of();
        }

        @Override
        public List<TableRef> tables(String schemaOrNull) {
            return tables;
        }

        @Override
        public List<ColumnRef> columns(TableRef table) {
            return columns;
        }

        @Override
        public Optional<List<TableRef>> loadedTables(String schemaOrNull) {
            return schemaOrNull == null ? Optional.of(tables) : Optional.empty();
        }

        @Override
        public List<String> loadedSchemas() {
            return List.of("");
        }

        @Override
        public long revision() {
            return REVISION;
        }

        @Override
        public Optional<List<ColumnRef>> loadedColumns(TableRef table) {
            return table.name().equalsIgnoreCase("righe") ? Optional.of(columns) : Optional.empty();
        }
    };

    static String script(int bytes) {
        StringBuilder sb = new StringBuilder(bytes + 100);
        int i = 0;
        while (sb.length() < bytes) {
            sb.append("-- passo ").append(i).append('\n');
            sb.append("UPDATE righe SET importo = importo * 1.01, nome = 'cliente ").append(i)
                    .append("' WHERE id = ").append(i).append(" AND creato >= '2026-01-01';\n");
            i++;
        }
        return sb.toString();
    }

    @Test
    void misura() {
        assumeTrue(System.getenv("DEER_BENCH") != null, "solo con DEER_BENCH=1");
        String base = script(1 << 20);
        Set<SqlLinter.Rule> all = EnumSet.allOf(SqlLinter.Rule.class);
        Set<SqlLinter.Rule> none = EnumSet.noneOf(SqlLinter.Rule.class);
        print("variabili", base, false, none);
        print("variabili+linter", base, false, all);
        print("variabili+grammatica", base, true, none);
        print("tutto", base, true, all);
        print("tutto, con @set", "@set anno = 2026\n" + base, true, all);
    }

    private static void print(String what, String base, boolean semantic, Set<SqlLinter.Rule> rules) {
        SqlFlavor flavor = SqlFlavor.SQLITE;
        ScriptAnalysis analysis = new ScriptAnalysis(256L << 20);
        ScriptAnalysis.Models models = new ScriptAnalysis.Models();
        String text = base;
        ScriptModel model = ScriptModel.of(text, flavor);
        models.offer(model);
        ScriptAnalysis.Result result = analysis.run(new ScriptAnalysis.Request(text, flavor, CATALOG, n -> false,
                semantic, rules), models, () -> false);
        double[] times = new double[MEASURED];
        // Dentro un'istruzione: «importo» diventa «importox», «importoxx»...
        int at = text.indexOf("importo ", text.length() / 2) + "importo".length();
        for (int k = 0; k < KEYS; k++) {
            String next = text.substring(0, at) + "x" + text.substring(at);
            model = ScriptModel.next(model, next, flavor, at, text.length() - at);
            text = next;
            at++;
            long t0 = System.nanoTime();
            models.offer(model);
            result = analysis.run(new ScriptAnalysis.Request(text, flavor, CATALOG, n -> false, semantic, rules),
                    models, () -> false);
            long t1 = System.nanoTime();
            if (k >= KEYS - MEASURED) {
                times[k - (KEYS - MEASURED)] = (t1 - t0) / 1e6;
            }
        }
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "BENCH %-22s caratteri=%d istruzioni=%d problemi=%d mediana_ms=%.2f"
                + " minimo_ms=%.2f massimo_ms=%.2f rilette=%d/%d/%d ritrovate=%d controllate=%d%n", what, text.length(), result.statements(),
                result.diagnostics().size(), times[MEASURED / 2], times[0], times[MEASURED - 1], result.parsed(),
                result.linted(), result.tracked(), result.reused(), result.checked());
    }
}
