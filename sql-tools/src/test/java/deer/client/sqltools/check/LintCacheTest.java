package deer.client.sqltools.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.check.SqlLinter.Rule;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

class LintCacheTest {
    private static final Set<Rule> ALL = EnumSet.allOf(Rule.class);

    /** Istruzioni con avvisi di ogni regola, commenti che le spengono, blocchi, comandi e barre. */
    private static final String[] STATEMENTS = {
        "SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id;\n",
        "SELECT * FROM clienti;\n",
        "SELECT id FROM clienti, ordini;\n",
        "SELECT id FROM clienti, ordini WHERE clienti.id = ordini.cliente_id ORDER BY 1, 2 DESC;\n",
        "UPDATE ordini SET importo = 0;\n",
        "DELETE FROM ordini WHERE importo = NULL;\n",
        "DELETE FROM ordini;-- lint:ignore missing-where\n",
        "SELECT * FROM ordini o JOIN clienti c;/* lint:ignore select-star */\n",
        "@set anno = 2024\n",
        "SELECT nome FROM clienti WHERE citta = ${anno} AND id = :id;\n",
        "-- lint:ignore select-star\nSELECT * FROM ordini;\n",
        "-- lint:ignore all\n",
        "/* lint:ignore equals-null, missing-where */ ",
        "SELECT a FROM clienti\n\nSELECT * FROM ordini;\n",
        "DO $$ BEGIN UPDATE ordini SET importo = 1; DELETE FROM clienti; END $$;\n",
        "BEGIN\n  UPDATE ordini SET importo = 1;\n  DELETE FROM clienti WHERE nome LIKE '%x';\nEND;\n/\n",
        "SELECT nome FROM clienti WHERE id NOT IN (SELECT cliente_id FROM ordini);\n",
        "SELECT nome FROM clienti WHERE id NOT IN (SELECT o.id FROM ordini o);\n",
        "SELECT citta FROM clienti c WHERE c.nome LIKE '%a' OR citta NOT LIKE '%b';\n",
        "SELECT 1 / 2\n/\n",
        "SELECT q'[a;b]' FROM dual;\n",
    };

    private static final String[] PIECES = {";", "\n", "\n\n", "'", "$$", "/*", "*/", "-- x\n", " x", "(", ")", ",",
        " FROM clienti", "SELECT ", " WHERE id = NULL", "\n/\n", "/", " / ", "BEGIN", " END", "${anno}", "@", "*",
        "-- lint:ignore all\n", "--lint:ignore select-star", ":", "  ", "\t"};

    private static FakeCatalog shop() {
        return new FakeCatalog()
                .table(null, "clienti", "id", "nome", "citta")
                .table(null, "ordini", "id", "cliente_id", "importo")
                .notNull("clienti", "id", "nome")
                .notNull("ordini", "id")
                .indexed("clienti", "id", "nome");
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

    private static Set<Rule> someRules(Random r) {
        Set<Rule> rules = EnumSet.noneOf(Rule.class);
        for (Rule rule : Rule.values()) {
            if (r.nextInt(3) > 0) {
                rules.add(rule);
            }
        }
        return rules;
    }

    private static SqlLinter.Reading cached(SqlLinter linter, String text, SqlFlavor flavor, LintCache cache) {
        return linter.lintMasked(ScriptModel.of(SqlLinter.maskCommands(text), flavor), cache, () -> false);
    }

    /**
     * Prova d'oro: dopo modifiche casuali gli avvisi del linter con la cache
     * sono identici a quelli del linter che legge i token di tutto il testo,
     * in quattro dialetti, con una cache grande e con una minuscola da cui le
     * istruzioni escono di continuo. Le istruzioni restano da una modifica
     * all'altra come nell'editor. A giri alterni cambiano le regole accese e
     * il catalogo, che non stanno nella cache.
     */
    @Test
    void dopo_modifiche_casuali_gli_avvisi_sono_quelli_del_linter_sul_testo_intero() {
        CatalogView[] catalogs = {shop(), CatalogView.EMPTY, new FakeCatalog().table(null, "clienti", "id", "nome")
                .indexed("clienti", "citta")};
        int texts = 0;
        int withWarnings = 0;
        long warnings = 0;
        long reread = 0;
        long statements = 0;
        for (SqlFlavor flavor : new SqlFlavor[] {SqlFlavor.POSTGRESQL, SqlFlavor.ORACLE, SqlFlavor.SQLITE,
            SqlFlavor.MYSQL}) {
            for (long max : new long[] {16L << 20, 2_000}) {
                LintCache cache = new LintCache(max);
                Random r = new Random(117);
                for (int round = 0; round < 300; round++) {
                    String text = script(r, 1 + r.nextInt(12));
                    ScriptModel model = null;
                    for (int e = 0; e <= 6; e++) {
                        Set<Rule> rules = round % 3 == 0 ? someRules(r) : ALL;
                        CatalogView catalog = catalogs[round % 2 == 0 ? 0 : r.nextInt(catalogs.length)];
                        SqlLinter linter = new SqlLinter(rules, catalog);
                        List<Diagnostic> expected = linter.lint(text, flavor);
                        model = ScriptModel.next(model, SqlLinter.maskCommands(text), flavor);
                        SqlLinter.Reading actual = linter.lintMasked(model, cache, () -> false);
                        assertEquals(expected, actual.diagnostics(),
                                flavor.name() + " giro " + round + "." + e + " testo «" + text + "»");
                        texts++;
                        withWarnings += expected.isEmpty() ? 0 : 1;
                        warnings += expected.size();
                        if (max > 2_000) {
                            reread += actual.read();
                            statements += model.statements().size();
                        }
                        text = edit(r, text);
                    }
                }
                assertTrue(cache.stats().weight() <= max, cache.stats().toString());
            }
        }
        // La prova vale solo se i testi hanno davvero avvisi e se la cache serve davvero.
        assertEquals(16_800, texts);
        assertTrue(withWarnings > 12_000, "testi con avvisi: " + withWarnings);
        assertTrue(warnings > 50_000, "avvisi: " + warnings);
        assertTrue(reread < statements / 4, "con la cache grande, istruzioni rilette " + reread + " su " + statements);
    }

    @Test
    void dopo_un_tasto_il_linter_rilegge_una_sola_istruzione() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 200; k++) {
            sb.append("-- riga ").append(k).append("\nUPDATE ordini SET importo = ").append(k).append(";\n");
        }
        String text = sb.toString();
        LintCache cache = new LintCache(16L << 20);
        SqlLinter linter = new SqlLinter(ALL, shop());
        SqlLinter.Reading first = cached(linter, text, SqlFlavor.SQLITE, cache);
        assertEquals(200, first.read());
        assertEquals(200, first.diagnostics().size());
        assertEquals(0, cached(linter, text, SqlFlavor.SQLITE, cache).read());

        int pos = text.indexOf(";", text.length() / 2);
        String edited = text.substring(0, pos) + " WHERE id = 1" + text.substring(pos);
        SqlLinter.Reading second = cached(linter, edited, SqlFlavor.SQLITE, cache);
        assertEquals(1, second.read());
        assertEquals(199, second.diagnostics().size());
        assertEquals(linter.lint(edited, SqlFlavor.SQLITE), second.diagnostics());
    }

    /** Un commento attaccato alla fine di un'istruzione vale per lei e per quella dopo, anche se la cache le ha già. */
    @Test
    void un_commento_che_spegne_una_regola_vale_anche_per_le_istruzioni_tenute() {
        LintCache cache = new LintCache(16L << 20);
        SqlLinter linter = new SqlLinter(ALL, shop());
        String plain = "DELETE FROM ordini;\nDELETE FROM clienti;\n";
        assertEquals(2, cached(linter, plain, SqlFlavor.POSTGRESQL, cache).diagnostics().size());
        for (String text : new String[] {
            "DELETE FROM ordini;-- lint:ignore missing-where\nDELETE FROM clienti;\n",
            "DELETE FROM ordini; -- lint:ignore missing-where\nDELETE FROM clienti;\n",
            "DELETE FROM ordini;\nDELETE FROM clienti;-- lint:ignore all",
            "DELETE FROM ordini;\nDELETE FROM clienti; /* lint:ignore all */",
        }) {
            assertEquals(linter.lint(text, SqlFlavor.POSTGRESQL),
                    cached(linter, text, SqlFlavor.POSTGRESQL, cache).diagnostics(), text);
        }
        // Il commento sulla riga della prima istruzione spegne la regola per la seconda, che la cache aveva già.
        List<Diagnostic> left = cached(linter, "DELETE FROM ordini;-- lint:ignore missing-where\nDELETE FROM clienti;\n",
                SqlFlavor.POSTGRESQL, cache).diagnostics();
        assertEquals(1, left.size());
        assertEquals(0, left.getFirst().start());
    }

    /** Le regole accese e il catalogo non stanno nella cache: quando cambiano gli avvisi li seguono, senza rileggere. */
    @Test
    void quando_regole_e_catalogo_cambiano_gli_avvisi_li_seguono_senza_rileggere() {
        String text = "SELECT * FROM clienti WHERE nome LIKE '%a';\n"
                + "SELECT nome FROM clienti WHERE id NOT IN (SELECT id FROM ordini);\n";
        LintCache cache = new LintCache(16L << 20);
        SqlLinter.Reading before = cached(new SqlLinter(ALL, shop()), text, SqlFlavor.POSTGRESQL, cache);
        assertEquals(2, before.read());
        assertEquals(List.of("select-star", "leading-wildcard"),
                before.diagnostics().stream().map(Diagnostic::rule).toList());

        // Senza catalogo non si sa dell'indice, né che ordini.id non accetta NULL.
        SqlLinter.Reading empty = cached(new SqlLinter(ALL, CatalogView.EMPTY), text, SqlFlavor.POSTGRESQL, cache);
        assertEquals(0, empty.read());
        assertEquals(List.of("select-star", "not-in-nullable"),
                empty.diagnostics().stream().map(Diagnostic::rule).toList());

        SqlLinter.Reading one = cached(new SqlLinter(EnumSet.of(Rule.LEADING_WILDCARD), shop()), text,
                SqlFlavor.POSTGRESQL, cache);
        assertEquals(0, one.read());
        assertEquals(List.of("leading-wildcard"), one.diagnostics().stream().map(Diagnostic::rule).toList());
        assertEquals(0, cached(new SqlLinter(EnumSet.noneOf(Rule.class), shop()), text, SqlFlavor.POSTGRESQL, cache)
                .diagnostics().size());
    }

    @Test
    void un_dialetto_diverso_e_un_altra_voce() {
        // Per Oracle la barra da sola chiude il blocco; per PostgreSQL è una divisione.
        String text = "UPDATE ordini SET importo = 1\n/\nDELETE FROM ordini;\n";
        LintCache cache = new LintCache(16L << 20);
        SqlLinter linter = new SqlLinter(ALL, shop());
        for (SqlFlavor flavor : new SqlFlavor[] {SqlFlavor.ORACLE, SqlFlavor.POSTGRESQL, SqlFlavor.ORACLE}) {
            assertEquals(linter.lint(text, flavor), cached(linter, text, flavor, cache).diagnostics(), flavor.name());
        }
        assertEquals(2, cached(linter, text, SqlFlavor.ORACLE, cache).diagnostics().size());
    }

    @Test
    void una_cache_piena_lascia_uscire_le_istruzioni_usate_meno_di_recente() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 300; k++) {
            sb.append("DELETE FROM ordini WHERE id = ").append(1000 + k).append(";\n");
        }
        long max = 20_000;
        LintCache cache = new LintCache(max);
        SqlLinter linter = new SqlLinter(ALL, shop());
        assertEquals(300, cached(linter, sb.toString(), SqlFlavor.MYSQL, cache).read());
        assertTrue(cache.stats().weight() <= max, cache.stats().toString());
        assertTrue(cache.stats().entries() < 300 && cache.stats().entries() > 0, cache.stats().toString());
        SqlLinter.Reading again = cached(linter, sb.toString(), SqlFlavor.MYSQL, cache);
        assertTrue(again.read() > 0, "rilette " + again.read());
        assertEquals(0, new LintCache(0).stats().entries());
    }

    @Test
    void un_analisi_annullata_si_ferma_e_tiene_cio_che_ha_letto() {
        String text = "DELETE FROM ordini;\n".repeat(3) + "UPDATE ordini SET importo = 2;\n";
        LintCache cache = new LintCache(16L << 20);
        SqlLinter linter = new SqlLinter(ALL, shop());
        int[] asked = {0};
        assertThrows(CancellationException.class, () -> linter.lintMasked(ScriptModel.of(text, SqlFlavor.SQLITE),
                cache, () -> ++asked[0] > 2));
        assertTrue(cache.stats().entries() > 0, cache.stats().toString());
        assertEquals(linter.lint(text, SqlFlavor.SQLITE), cached(linter, text, SqlFlavor.SQLITE, cache).diagnostics());
    }
}
