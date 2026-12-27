package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ScriptFactsCacheTest {
    /** Istruzioni intere: con sottoquery, CTE, corpi tra dollari, blocchi, errori di sintassi e righe vuote. */
    private static final String[] STATEMENTS = {
        "SELECT a, b FROM t WHERE id = 1;\n",
        "SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id;\n",
        "WITH r AS (SELECT id, nome FROM clienti) SELECT r.nome, x FROM r;\n",
        "SELECT d.n FROM (SELECT count(*) AS n FROM ordini) d;\n",
        "UPDATE righe SET importo = importo * 2 WHERE id IN (SELECT id FROM vecchie);\n",
        "INSERT INTO log (quando, testo) VALUES (1, 'x;y');\n",
        "DELETE FROM vendite.fatture f WHERE f.numero = 7;\n",
        "SELECT FROM WHERE;\n",
        "SELEC a FROM t;\n",
        "SELECT a FROM t\n\nSELECT b FROM u;\n",
        "-- nota; con punto e virgola\n",
        "/* blocco */ SELECT 'it''s' AS s FROM dual;\n",
        "CREATE FUNCTION f(p int) RETURNS int AS $$ SELECT q FROM t WHERE q = p; SELECT zz FROM u $$ LANGUAGE sql;\n",
        "CREATE FUNCTION g(p int) RETURNS int AS $f$\nDECLARE v int;\nBEGIN\n  SELECT a INTO v FROM t WHERE b = p;\n"
                + "  PERFORM h(v);\n  FOR r IN SELECT id FROM u LOOP\n    UPDATE t SET a = r.id;\n  END LOOP;\n"
                + "  RETURN v;\nEND\n$f$ LANGUAGE plpgsql;\n",
        "DO $$ BEGIN UPDATE t SET a = 1 WHERE b = 2; END $$;\n",
        "BEGIN\n  UPDATE t SET a = 1;\n  DELETE FROM u;\nEND;\n/\n",
        "CREATE TABLE nuova (id int, nome text);\n",
        "SELECT a FROM t ORDER BY 1;\n",
    };

    /** Pezzi che rompono o spostano i confini delle istruzioni. */
    private static final String[] PIECES = {";", "\n", "\n\n", "'", "$$", "/*", "*/", "-- x\n", " x", "(", ")", ",",
        " FROM t", "SELECT ", " WHERE a = b", "\n/\n", "BEGIN", " END", "\"", "$f$"};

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
     * Prova d'oro: dopo modifiche casuali le informazioni lette con la cache
     * sono uguali, posizioni comprese, a quelle dell'analisi dello script intero.
     */
    @Test
    void dopo_modifiche_casuali_le_informazioni_sono_quelle_dell_analisi_completa() {
        for (SqlFlavor flavor : new SqlFlavor[] {SqlFlavor.POSTGRESQL, SqlFlavor.ORACLE, SqlFlavor.SQLITE,
            SqlFlavor.MYSQL}) {
            // Una cache grande e una piccola, da cui le istruzioni escono di continuo.
            for (long max : new long[] {64L << 20, 6_000}) {
                ScriptFactsCache cache = new ScriptFactsCache(max);
                Random r = new Random(117);
                for (int round = 0; round < 120; round++) {
                    String text = script(r, 1 + r.nextInt(12));
                    for (int e = 0; e <= 4; e++) {
                        ScriptFacts expected = SqlAnalyzer.forFlavor(flavor).facts(text);
                        ScriptFacts cached = cache.facts(text, flavor, () -> false);
                        assertEquals(expected, cached, flavor.name() + " giro " + round + "." + e + " testo «" + text + "»");
                        text = edit(r, text);
                    }
                }
                assertTrue(cache.stats().weight() <= max, "peso " + cache.stats());
            }
        }
    }

    @Test
    void un_tasto_fa_rileggere_alla_grammatica_una_sola_istruzione() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 300; k++) {
            sb.append("SELECT a, b FROM t WHERE id = ").append(k).append(";\n");
        }
        String text = sb.toString();
        ScriptFactsCache cache = new ScriptFactsCache(64L << 20);
        assertEquals(300, cache.read(text, SqlFlavor.POSTGRESQL, () -> false).parsed());
        assertEquals(0, cache.read(text, SqlFlavor.POSTGRESQL, () -> false).parsed());
        int pos = text.indexOf("FROM", text.length() / 2);
        String edited = text.substring(0, pos) + "x " + text.substring(pos);
        ScriptFactsCache.Reading reading = cache.read(edited, SqlFlavor.POSTGRESQL, () -> false);
        assertEquals(1, reading.parsed());
        assertEquals(SqlAnalyzer.forFlavor(SqlFlavor.POSTGRESQL).facts(edited), reading.facts());
        assertEquals(300, reading.facts().statements().size());
    }

    @Test
    void istruzioni_uguali_si_leggono_una_volta_sola() {
        String text = "SELECT a FROM t;\n".repeat(50);
        ScriptFactsCache cache = new ScriptFactsCache(64L << 20);
        ScriptFactsCache.Reading reading = cache.read(text, SqlFlavor.SQLITE, () -> false);
        assertEquals(1, reading.parsed());
        assertEquals(SqlAnalyzer.forFlavor(SqlFlavor.SQLITE).facts(text), reading.facts());
        assertEquals(1, cache.stats().entries());
    }

    @Test
    void cambiare_dialetto_non_riusa_le_istruzioni_lette_con_un_altro() {
        // «::» è un cast per PostgreSQL e un errore di sintassi per SQLite.
        String text = "SELECT a::int FROM t;\nSELECT b FROM u;\n";
        ScriptFactsCache cache = new ScriptFactsCache(64L << 20);
        ScriptFactsCache.Reading postgres = cache.read(text, SqlFlavor.POSTGRESQL, () -> false);
        ScriptFactsCache.Reading sqlite = cache.read(text, SqlFlavor.SQLITE, () -> false);
        assertEquals(2, postgres.parsed());
        assertEquals(2, sqlite.parsed());
        assertTrue(postgres.facts().errors().isEmpty());
        assertFalse(sqlite.facts().errors().isEmpty());
        assertEquals(SqlAnalyzer.forFlavor(SqlFlavor.SQLITE).facts(text), sqlite.facts());
        // Tornando al primo dialetto le sue istruzioni ci sono ancora.
        assertEquals(0, cache.read(text, SqlFlavor.POSTGRESQL, () -> false).parsed());
        assertEquals(4, cache.stats().entries());
    }

    @Test
    void oltre_il_peso_massimo_escono_le_istruzioni_usate_meno_di_recente() {
        ScriptFactsCache one = new ScriptFactsCache(64L << 20);
        one.read("SELECT a, b FROM t WHERE id = 1000;", SqlFlavor.POSTGRESQL, () -> false);
        long each = one.stats().weight();
        assertTrue(each > 0);
        // Posto per dieci istruzioni come quella, non per undici.
        long max = each * 10 + each / 2;
        ScriptFactsCache cache = new ScriptFactsCache(max);
        for (int k = 1000; k < 1040; k++) {
            cache.read("SELECT a, b FROM t WHERE id = " + k + ";", SqlFlavor.POSTGRESQL, () -> false);
            assertTrue(cache.stats().weight() <= max, "peso " + cache.stats());
        }
        assertEquals(10, cache.stats().entries());
        // Le ultime dieci ci sono; rileggerne una la rende la più recente.
        assertEquals(0, cache.read("SELECT a, b FROM t WHERE id = 1030;", SqlFlavor.POSTGRESQL, () -> false).parsed());
        assertEquals(1, cache.read("SELECT a, b FROM t WHERE id = 1000;", SqlFlavor.POSTGRESQL, () -> false).parsed());
        // È uscita la 1031, la meno recente; la 1030 è rimasta perché appena riletta.
        assertEquals(0, cache.read("SELECT a, b FROM t WHERE id = 1030;", SqlFlavor.POSTGRESQL, () -> false).parsed());
        assertEquals(1, cache.read("SELECT a, b FROM t WHERE id = 1031;", SqlFlavor.POSTGRESQL, () -> false).parsed());
    }

    @Test
    void con_peso_zero_non_tiene_nulla_e_il_risultato_non_cambia() {
        String text = "SELECT a FROM t;\nSELECT b FROM u;\n";
        ScriptFactsCache cache = new ScriptFactsCache(0);
        assertEquals(2, cache.read(text, SqlFlavor.ORACLE, () -> false).parsed());
        ScriptFactsCache.Reading again = cache.read(text, SqlFlavor.ORACLE, () -> false);
        assertEquals(2, again.parsed());
        assertEquals(SqlAnalyzer.forFlavor(SqlFlavor.ORACLE).facts(text), again.facts());
        assertEquals(0, cache.stats().entries());
        assertEquals(0, cache.stats().weight());
    }

    @Test
    void svuotata_rilegge_tutto() {
        String text = "SELECT a FROM t;\nSELECT b FROM u;\n";
        ScriptFactsCache cache = new ScriptFactsCache(64L << 20);
        cache.read(text, SqlFlavor.SQLITE, () -> false);
        cache.clear();
        assertEquals(0, cache.stats().weight());
        assertEquals(2, cache.read(text, SqlFlavor.SQLITE, () -> false).parsed());
    }

    @Test
    void l_annullamento_ferma_la_lettura_e_tiene_le_istruzioni_gia_lette() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 100; k++) {
            sb.append("SELECT a FROM t WHERE id = ").append(k).append(";\n");
        }
        String text = sb.toString();
        ScriptFactsCache cache = new ScriptFactsCache(64L << 20);
        AtomicInteger asked = new AtomicInteger();
        assertThrows(CancellationException.class,
                () -> cache.read(text, SqlFlavor.POSTGRESQL, () -> asked.incrementAndGet() > 40));
        int kept = cache.stats().entries();
        assertTrue(kept > 0 && kept < 100, "tenute " + kept);
        ScriptFactsCache.Reading rest = cache.read(text, SqlFlavor.POSTGRESQL, () -> false);
        assertEquals(100 - kept, rest.parsed());
        assertEquals(SqlAnalyzer.forFlavor(SqlFlavor.POSTGRESQL).facts(text), rest.facts());
    }

    @Test
    void l_annullamento_ferma_anche_a_meta_di_una_istruzione_lunghissima() {
        StringBuilder sb = new StringBuilder("SELECT 0");
        for (int k = 1; k < 20_000; k++) {
            sb.append(" + ").append(k);
        }
        String text = sb.append(" FROM t").toString();
        ScriptFactsCache cache = new ScriptFactsCache(64L << 20);
        AtomicInteger asked = new AtomicInteger();
        // La prima domanda è quella prima dell'istruzione: le altre arrivano mentre la grammatica la legge.
        assertThrows(CancellationException.class,
                () -> cache.read(text, SqlFlavor.POSTGRESQL, () -> asked.incrementAndGet() > 3));
        assertEquals(4, asked.get());
        assertEquals(0, cache.stats().entries());
    }
}
