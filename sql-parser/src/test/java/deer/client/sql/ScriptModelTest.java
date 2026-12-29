package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ScriptModelTest {
    private static final SqlFlavor[] FLAVORS = {SqlFlavor.STANDARD, SqlFlavor.POSTGRESQL, SqlFlavor.ORACLE,
        SqlFlavor.SQLITE, SqlFlavor.MYSQL, SqlFlavor.SQLSERVER};

    /** Istruzioni intere: blocchi, transazioni, corpi tra dollari, stringhe di Oracle, righe vuote, terminatori. */
    private static final String[] STATEMENTS = {
        "SELECT a, b FROM t WHERE id = 1;\n",
        "UPDATE righe SET importo = importo * 2 WHERE id IN (SELECT id FROM vecchie);\n",
        "INSERT INTO log (quando, testo) VALUES (1, 'x;y');\n",
        "SELECT a FROM t\n\nSELECT b FROM u;\n",
        "SELECT a FROM t\n \t\n",
        "DELETE FROM t\n\nWHERE id = 1\n\n",
        "UPDATE t\n\nSET a = 1\n\n-- nota\n\nWHERE id = 2\n\n",
        "INSERT INTO t\n\nWITH x AS (SELECT 1)\n\nSELECT * FROM x\n\n",
        "EXPLAIN\n\n",
        "@export f.csv\n",
        "-- nota; con punto e virgola\n",
        "/* blocco; /* annidato */ ancora */ SELECT 'it''s' AS s FROM dual;\n",
        "CREATE FUNCTION f(p int) RETURNS int AS $$ SELECT q FROM t WHERE q = p; SELECT zz FROM u $$ LANGUAGE sql;\n",
        "CREATE FUNCTION g(p int) RETURNS int AS $f$\nDECLARE v int;\nBEGIN\n  SELECT a INTO v FROM t;\n\n"
                + "  RETURN v;\nEND\n$f$ LANGUAGE plpgsql;\n",
        "DO $$ BEGIN UPDATE t SET a = 1 WHERE b = 2; END $$;\n",
        "BEGIN\n  UPDATE t SET a = 1;\n\n  DELETE FROM u;\nEND;\n/\n",
        "CREATE OR REPLACE PROCEDURE p AS\nBEGIN\n  IF a THEN b := CASE WHEN c THEN 1 ELSE 2 END; END IF;\nEND;\n/\n",
        "CREATE TRIGGER tr AFTER INSERT ON t BEGIN UPDATE u SET n = n + 1; DELETE FROM v; END;\n",
        "DECLARE\n  n int;\nBEGIN\n  n := 1;\nEND;\n",
        "BEGIN;\n",
        "BEGIN TRANSACTION;\n",
        "BEGIN\n\n-- commento\n\nWORK;\n",
        "BEGIN -- e poi\n",
        "COMMIT;\n",
        "SELECT q'[a;b]' || q'(c)' FROM dual;\n",
        "SELECT `a;b`, [c;d], \"e;f\" FROM t;\n",
        "SELECT :nome, a::int, $1, ? FROM t;\n",
        "@set x = 1;\n",
        "SELECT ${x} FROM t;\n",
        "SELECT 1 / 2\n/ 3;\n",
        "/\n",
        "  /  \n",
        ";;\n",
        "DECLARE @a int = 1; SELECT @a; SELECT 2;\n",
        "SELECT @a;\n",
        "GO\n",
    };

    /** Pezzi che rompono o spostano i confini delle istruzioni. */
    private static final String[] PIECES = {";", "\n", "\n\n", "'", "$$", "/*", "*/", "-- x\n", " x", "(", ")", ",",
        " FROM t", "SELECT ", "\n/\n", "/", " / ", "BEGIN", "BEGIN ", " END", "END;", "CASE ", "\"", "$f$", "$", "`",
        "[", "]", "q'[", "]'", ":", "TRANSACTION", " WORK", "DECLARE ", "CREATE FUNCTION ", "CREATE ", " ", "\t",
        "\r\n", "--", "-", "*", "E'", "x$", "\n\nWITH ",
        "\n\nSET ", " AS ", "\n\nDELETE ", "\n\n@set ", " UNION"};

    private static String script(Random r, int statements) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < statements; k++) {
            sb.append(STATEMENTS[r.nextInt(STATEMENTS.length)]);
        }
        return sb.toString();
    }

    private static String edit(Random r, String text) {
        int pos = r.nextInt(text.length() + 1);
        int removed = switch (r.nextInt(8)) {
            case 0 -> r.nextInt(text.length() - pos + 1);
            case 1, 2 -> 0;
            default -> r.nextInt(Math.min(6, text.length() - pos) + 1);
        };
        String inserted = switch (r.nextInt(5)) {
            case 0 -> "";
            case 1 -> STATEMENTS[r.nextInt(STATEMENTS.length)];
            case 2 -> PIECES[r.nextInt(PIECES.length)] + PIECES[r.nextInt(PIECES.length)];
            default -> PIECES[r.nextInt(PIECES.length)];
        };
        if (removed == 0 && inserted.isEmpty()) {
            inserted = "x";
        }
        return text.substring(0, pos) + inserted + text.substring(pos + removed);
    }

    /**
     * L'aggiornamento di chi sa dove il testo è cambiato, come l'editor: dichiara un inizio e una
     * fine uguali, a caso tra zero e quelli veri.
     */
    private static ScriptModel hinted(Random r, ScriptModel previous, String before, String after) {
        int limit = Math.min(before.length(), after.length());
        int prefix = 0;
        while (prefix < limit && before.charAt(prefix) == after.charAt(prefix)) {
            prefix++;
        }
        prefix = r.nextBoolean() ? prefix : r.nextInt(prefix + 1);
        int suffix = 0;
        while (suffix < limit - prefix
                && before.charAt(before.length() - 1 - suffix) == after.charAt(after.length() - 1 - suffix)) {
            suffix++;
        }
        suffix = r.nextBoolean() ? suffix : r.nextInt(suffix + 1);
        return previous.update(after, prefix, suffix);
    }

    /**
     * Prova d'oro: dopo modifiche casuali il modello aggiornato dà le stesse
     * istruzioni dello splitter sul testo intero, in tutti i dialetti.
     */
    @Test
    void dopo_modifiche_casuali_le_istruzioni_sono_quelle_dello_splitter_da_capo() {
        int checked = 0;
        int partial = 0;
        for (SqlFlavor flavor : FLAVORS) {
            SqlScriptSplitter splitter = new SqlScriptSplitter(flavor);
            Random r = new Random(117);
            for (int round = 0; round < 1500; round++) {
                String text = script(r, r.nextInt(14));
                ScriptModel model = ScriptModel.of(text, flavor);
                assertEquals(splitter.split(text), model.statements());
                for (int e = 0; e < 8; e++) {
                    String before = text;
                    text = edit(r, text);
                    ScriptModel previous = model;
                    model = model.update(text);
                    List<SqlStatement> expected = splitter.split(text);
                    assertEquals(expected, model.statements(),
                            flavor.name() + " giro " + round + "." + e + "\nprima «" + before + "»\ndopo «" + text + "»");
                    assertEquals(text, model.text());
                    assertEquals(expected, hinted(r, previous, before, text).statements(),
                            flavor.name() + " giro " + round + "." + e + " con i tratti uguali dichiarati");
                    if (flavor.batches()) {
                        // Con i lotti di SQL Server si rilegge sempre tutto: la quota è degli altri dialetti.
                        continue;
                    }
                    checked++;
                    if (model.reread() < expected.size()) {
                        partial++;
                    }
                }
            }
        }
        // La prova vale se il più delle volte il modello non ha riletto tutto.
        assertTrue(partial > checked / 2, partial + " aggiornamenti parziali su " + checked);
    }

    /** Un carattere alla volta, come chi scrive: è la modifica più comune e la più vicina ai confini. */
    @Test
    void scrivendo_un_carattere_alla_volta_le_istruzioni_sono_quelle_dello_splitter_da_capo() {
        String typed = "\nBEGIN\n\n  UPDATE t SET a = '$$;' WHERE b = q'[;]';\n\nEND;\n/\n-- fine; /* \nSELECT $f$ ; $f$ ;\n";
        for (SqlFlavor flavor : FLAVORS) {
            SqlScriptSplitter splitter = new SqlScriptSplitter(flavor);
            Random r = new Random(7);
            for (int round = 0; round < 40; round++) {
                String text = script(r, 6);
                int at = r.nextInt(text.length() + 1);
                ScriptModel model = ScriptModel.of(text, flavor);
                for (int k = 0; k < typed.length(); k++) {
                    text = text.substring(0, at + k) + typed.charAt(k) + text.substring(at + k);
                    model = model.update(text);
                    assertEquals(splitter.split(text), model.statements(), flavor.name() + " «" + text + "»");
                }
                // E cancellando all'indietro.
                for (int k = typed.length() - 1; k >= 0; k--) {
                    text = text.substring(0, at + k) + text.substring(at + k + 1);
                    model = model.update(text);
                    assertEquals(splitter.split(text), model.statements(), flavor.name() + " «" + text + "»");
                }
            }
        }
    }

    @Test
    void un_tasto_in_uno_script_lungo_fa_rileggere_poche_istruzioni() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 5000; k++) {
            sb.append("-- passo ").append(k).append('\n');
            sb.append("UPDATE righe SET importo = importo * 1.01 WHERE id = ").append(k).append(";\n");
        }
        String text = sb.toString();
        ScriptModel model = ScriptModel.of(text, SqlFlavor.POSTGRESQL);
        assertEquals(5000, model.reread());
        int at = text.indexOf("SET", text.length() / 2);
        String edited = text.substring(0, at) + "x" + text.substring(at);
        ScriptModel next = model.update(edited);
        assertEquals(new SqlScriptSplitter(SqlFlavor.POSTGRESQL).split(edited), next.statements());
        assertTrue(next.reread() <= ScriptModel.BACK + 2, "rilette " + next.reread());
        // Le istruzioni prima della modifica sono gli stessi oggetti: nessuna copia.
        assertSame(model.statements().get(10), next.statements().get(10));
        assertSame(model, model.update(text));
    }

    @Test
    void il_cursore_dove_comincia_la_seconda_istruzione_attaccata_sceglie_la_seconda() {
        for (SqlFlavor flavor : FLAVORS) {
            String text = "SELECT 1;SELECT 2;";
            ScriptModel model = ScriptModel.of(text, flavor);
            assertEquals("SELECT 1", model.statementAt(8).orElseThrow().text());
            assertEquals("SELECT 2", model.statementAt(9).orElseThrow().text());
            assertEquals("SELECT 2", model.statementAt(text.length()).orElseThrow().text());
            // Con uno spazio in mezzo, subito dopo il punto e virgola si è ancora sulla prima.
            assertEquals("SELECT 1", ScriptModel.of("SELECT 1; SELECT 2;", flavor).statementAt(9).orElseThrow().text());
        }
    }

    @Test
    void il_cursore_nel_commento_sopra_un_istruzione_sceglie_quella() {
        for (SqlFlavor flavor : FLAVORS) {
            String text = "INSERT INTO t VALUES (1);\n-- @name Seconda\n-- nota\nSELECT 222;";
            assertEquals("SELECT 222", at(text, "-- @name", flavor));
            assertEquals("SELECT 222", at(text, "Seconda", flavor));
            assertEquals("SELECT 222", at(text, "nota", flavor));
            assertEquals("INSERT INTO t VALUES (1)", at(text, ";\n", flavor));
            assertEquals("SELECT 1", at("-- @name Prima\nSELECT 1", "Prima", flavor));
            assertEquals("SELECT 2", at("SELECT 1;\n/* due\n righe */\nSELECT 2;", "righe", flavor));
        }
    }

    @Test
    void un_commento_staccato_o_sulla_riga_dell_istruzione_prima_resta_di_quella_prima() {
        for (SqlFlavor flavor : FLAVORS) {
            assertEquals("SELECT 1", at("SELECT 1; -- nota\nSELECT 2;", "nota", flavor));
            assertEquals("SELECT 1", at("SELECT 1;\n-- nota\n\nSELECT 2;", "nota", flavor));
            assertEquals("SELECT 1", at("SELECT 1;\n\n-- nota", "nota", flavor));
        }
    }

    @Test
    void dalla_posizione_alla_fine_non_riparte_un_istruzione_gia_finita() {
        String text = "INSERT INTO t VALUES (1);\n\nINSERT INTO t VALUES (2);\nSELECT 3";
        for (SqlFlavor flavor : FLAVORS) {
            ScriptModel model = ScriptModel.of(text, flavor);
            int blank = text.indexOf("\n\n") + 1;
            assertEquals(3, model.from(0).size());
            assertEquals(3, model.from(10).size());
            assertEquals(3, model.from(blank - 1).size());
            assertEquals(2, model.from(blank).size());
            assertEquals(2, model.from(blank + 1).size());
            assertEquals(1, model.from(text.length()).size());
            assertEquals(1, ScriptModel.of("SELECT 1;SELECT 2", flavor).from(9).size());
            assertEquals(1, ScriptModel.of("SELECT 1\n\nSELECT 2", flavor).from(9).size());
            assertEquals(1, ScriptModel.of("SELECT 1;\n-- nota\nSELECT 2", flavor).from(13).size());
            assertTrue(ScriptModel.of("SELECT 1;\n", flavor).from(10).isEmpty());
            assertTrue(ScriptModel.of("", flavor).from(0).isEmpty());
        }
    }

    private static String at(String text, String where, SqlFlavor flavor) {
        return ScriptModel.of(text, flavor).statementAt(text.indexOf(where)).orElseThrow().text();
    }

    @Test
    void l_istruzione_al_cursore_e_quella_dello_splitter() {
        for (SqlFlavor flavor : FLAVORS) {
            SqlScriptSplitter splitter = new SqlScriptSplitter(flavor);
            Random r = new Random(3);
            for (int round = 0; round < 60; round++) {
                String text = edit(r, script(r, r.nextInt(8)));
                ScriptModel model = ScriptModel.of(text, flavor);
                for (int caret = -1; caret <= text.length() + 1; caret++) {
                    assertEquals(splitter.statementAt(text, caret), model.statementAt(caret),
                            flavor.name() + " cursore " + caret + " «" + text + "»");
                    int at = caret;
                    assertEquals(model.statements().stream().filter(s -> s.start() <= at && at < s.end()).findFirst(),
                            model.covering(caret));
                }
            }
        }
    }

    @Test
    void un_dialetto_diverso_rilegge_da_capo() {
        String text = "BEGIN\n  UPDATE t SET a = 1;\nEND;\n/\nSELECT 1;\n";
        ScriptModel oracle = ScriptModel.of(text, SqlFlavor.ORACLE);
        ScriptModel sqlite = ScriptModel.next(oracle, text, SqlFlavor.SQLITE);
        assertEquals(new SqlScriptSplitter(SqlFlavor.SQLITE).split(text), sqlite.statements());
        assertSame(oracle, ScriptModel.next(oracle, text, SqlFlavor.ORACLE));
        assertEquals(oracle.statements(), ScriptModel.next(null, text, SqlFlavor.ORACLE).statements());
    }
}
