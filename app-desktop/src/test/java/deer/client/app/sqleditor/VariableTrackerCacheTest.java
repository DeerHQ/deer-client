package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import java.util.Random;
import org.junit.jupiter.api.Test;

class VariableTrackerCacheTest {
    /** Comandi, riferimenti, parametri, cast, stringhe e blocchi su più righe. */
    private static final String[] STATEMENTS = {
        "@set anno = 2024\n",
        "@set schema = vendite;\n",
        "@set tabella = ${schema}.ordini_${anno}\n",
        "@set anno = ${anno}0\n",
        "  @set Anno = ${manca}\n",
        "@include altro.sql\n",
        "@set vuoto\nSELECT ${anno} FROM ${tabella}\n",
        "SELECT nome FROM clienti WHERE citta = ${anno} AND id = :id;\n",
        "SELECT id::text, ':no', \"a:b\" FROM clienti WHERE a = :a AND b = ? AND c = :a;\n",
        "SELECT * FROM ${tabella}\nWHERE anno = ${anno}\n  AND nota = '${anno} :x';\n",
        "-- ${anno} :commento\nSELECT 1;\n",
        "SELECT a FROM clienti\n\nSELECT ${anno}, :b FROM ordini;\n",
        "DO $$ BEGIN UPDATE ordini SET importo = :p; x := 1; END $$;\n",
        "BEGIN\n  UPDATE ordini SET importo = :nuovo;\n  x := :new.id;\nEND;\n/\n",
        "UPDATE ordini SET importo = 0;\n",
        "\n\n",
    };

    private static final String[] PIECES = {";", "\n", "\n\n", "'", "$$", "/*", "*/", "-- x\n", " x", "@", "@set ",
        "${anno}", "${", "}", ":", ":id", " = ", "\n/\n", "BEGIN", " END", "  ", "anno"};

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

    /**
     * Prova d'oro: dopo modifiche casuali le variabili lette con la cache sono
     * identiche a quelle lette da capo su tutto il testo (definizioni con
     * riga e valore, usi), in quattro dialetti, con una cache grande e con
     * una minuscola da cui le istruzioni escono di continuo.
     */
    @Test
    void dopo_modifiche_casuali_le_variabili_sono_quelle_lette_sul_testo_intero() {
        int texts = 0;
        long definitions = 0;
        long uses = 0;
        long reread = 0;
        long statements = 0;
        for (SqlFlavor flavor : new SqlFlavor[] {SqlFlavor.POSTGRESQL, SqlFlavor.ORACLE, SqlFlavor.SQLITE,
            SqlFlavor.MYSQL}) {
            for (long max : new long[] {8L << 20, 1_000}) {
                VariableTracker.Cache cache = new VariableTracker.Cache(max);
                Random r = new Random(117);
                for (int round = 0; round < 300; round++) {
                    String text = script(r, 1 + r.nextInt(12));
                    ScriptModel model = null;
                    for (int e = 0; e <= 6; e++) {
                        VariableTracker expected = VariableTracker.of(text, flavor);
                        model = ScriptModel.next(model, text, flavor);
                        VariableTracker.Reading actual = VariableTracker.of(model, cache);
                        String where = flavor.name() + " giro " + round + "." + e + " testo «" + text + "»";
                        assertEquals(expected.definitions(), actual.variables().definitions(), where);
                        assertEquals(expected.uses(), actual.variables().uses(), where);
                        texts++;
                        definitions += expected.definitions().size();
                        uses += expected.uses().size();
                        if (max > 1_000) {
                            reread += actual.read();
                            statements += model.statements().size();
                        }
                        text = edit(r, text);
                    }
                }
                assertTrue(cache.stats().weight() <= max, cache.stats().toString());
            }
        }
        // La prova vale solo se i testi hanno davvero variabili e se la cache serve davvero.
        assertEquals(16_800, texts);
        assertTrue(definitions > 20_000, "definizioni: " + definitions);
        assertTrue(uses > 40_000, "usi: " + uses);
        assertTrue(reread < statements / 4, "con la cache grande, istruzioni rilette " + reread + " su " + statements);
    }

    @Test
    void dopo_un_tasto_le_variabili_rileggono_una_sola_istruzione() {
        StringBuilder sb = new StringBuilder("@set soglia = 10\n");
        for (int k = 0; k < 200; k++) {
            sb.append("UPDATE ordini SET importo = ").append(k).append("\nWHERE id > ${soglia};\n");
        }
        sb.append("@set dopo = ${soglia}0\n");
        String text = sb.toString();
        VariableTracker.Cache cache = new VariableTracker.Cache(8L << 20);
        ScriptModel model = ScriptModel.of(text, SqlFlavor.SQLITE);
        VariableTracker.Reading first = VariableTracker.of(model, cache);
        assertEquals(model.statements().size(), first.read());
        assertEquals(200, first.variables().uses().stream().filter(u -> u.name().equals("soglia")).count() - 1);

        // Una riga in più a metà: le righe e le posizioni di ciò che segue si spostano senza rileggere.
        int pos = text.indexOf("WHERE", text.length() / 2);
        String edited = text.substring(0, pos) + "-- nota\n" + text.substring(pos);
        VariableTracker.Reading second = VariableTracker.of(model.update(edited), cache);
        assertEquals(1, second.read());
        VariableTracker expected = VariableTracker.of(edited, SqlFlavor.SQLITE);
        assertEquals(expected.definitions(), second.variables().definitions());
        assertEquals(expected.uses(), second.variables().uses());
        assertEquals(402, second.variables().definitions().getLast().line());
        assertEquals("100", second.variables().definitions().getLast().value());
    }

    /** Il valore di un {@code @set} dipende da quelli di prima: si ricalcola anche se la sua istruzione è tenuta. */
    @Test
    void un_valore_segue_il_set_di_prima_anche_se_la_sua_istruzione_non_si_rilegge() {
        VariableTracker.Cache cache = new VariableTracker.Cache(8L << 20);
        String text = "@set a = 1\n\n@set b = ${a}2\n\nSELECT ${b};\n";
        VariableTracker.Reading first = VariableTracker.of(ScriptModel.of(text, SqlFlavor.POSTGRESQL), cache);
        assertEquals("12", first.variables().valueAt("b", text.length()).orElseThrow());

        String edited = text.replace("a = 1", "a = 7");
        VariableTracker.Reading second = VariableTracker.of(ScriptModel.of(edited, SqlFlavor.POSTGRESQL), cache);
        assertEquals(1, second.read());
        assertEquals("72", second.variables().valueAt("b", edited.length()).orElseThrow());
    }
}
