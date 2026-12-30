package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.fxmisc.richtext.model.StyleSpan;
import org.junit.jupiter.api.Test;

/** Che cosa colora l'editor SQL. */
class SqlHighlighterTest {
    /** Le parti del testo con uno stile, come {@code stile:testo}, senza i segni. */
    private static List<String> styled(String text, SqlFlavor flavor) {
        List<String> out = new ArrayList<>();
        int at = 0;
        for (StyleSpan<Collection<String>> s : SqlHighlighter.highlight(text, flavor)) {
            String part = text.substring(at, at + s.getLength());
            for (String style : s.getStyle()) {
                if (!style.equals("sql-operator") && !style.equals("sql-terminator")) {
                    out.add(style.substring("sql-".length()) + ":" + part);
                }
            }
            at += s.getLength();
        }
        assertEquals(text.length(), at);
        return out;
    }

    private static List<String> styled(String text) {
        return styled(text, SqlFlavor.POSTGRESQL);
    }

    @Test
    void una_query_distingue_parole_chiave_funzioni_valori_e_nomi() {
        assertEquals(List.of("keyword:SELECT", "function:round", "function:sum", "number:2", "keyword:FROM",
                "keyword:WHERE", "keyword:IS", "constant:NULL", "keyword:AND", "string:'Roma'", "comment:-- fine"),
                styled("SELECT c.nome, round(sum(o.importo), 2) FROM t WHERE a IS NULL AND citta = 'Roma' -- fine"));
        assertEquals(List.of("keyword:select", "constant:current_date", "function:left", "parameter::n"),
                styled("select current_date, left(nome, :n)"));
    }

    @Test
    void i_tipi_si_riconoscono_dove_puo_stare_un_tipo() {
        assertEquals(List.of("keyword:CREATE", "keyword:TABLE", "type:INTEGER", "keyword:PRIMARY", "keyword:KEY",
                "type:VARCHAR", "number:80", "type:DATE", "type:timestamp", "number:3"),
                styled("CREATE TABLE t (id INTEGER PRIMARY KEY, nome VARCHAR(80), date DATE, a timestamp(3))"));
        assertEquals(List.of("keyword:SELECT", "keyword:FROM"), styled("SELECT date, text FROM t"));
        assertEquals(List.of("keyword:SELECT", "type:date", "function:CAST", "keyword:AS", "type:text", "type:DATE",
                "string:'2026-01-31'"), styled("SELECT a::date, CAST(b AS text), DATE '2026-01-31'"));
    }

    @Test
    void una_tabella_con_le_sue_colonne_non_e_una_funzione() {
        assertEquals(List.of("keyword:INSERT", "keyword:INTO", "keyword:VALUES", "number:1"),
                styled("INSERT INTO public.clienti (id) VALUES (1)"));
        assertEquals(List.of("keyword:WITH", "keyword:AS", "keyword:SELECT", "number:1"),
                styled("WITH x (n) AS (SELECT 1)"));
        assertEquals(List.of("keyword:SELECT", "function:conta"), styled("SELECT vendite.conta(id)"));
    }

    @Test
    void una_colonna_che_si_chiama_come_una_parola_chiave_resta_un_nome() {
        assertEquals(List.of("keyword:SELECT", "keyword:FROM"), styled("SELECT o.type, o.comment, o.date FROM o"));
    }

    @Test
    void il_corpo_di_una_funzione_postgresql_si_colora_come_codice() {
        assertEquals(List.of("keyword:AS", "string:$f$", "keyword:BEGIN", "keyword:RETURN", "number:1", "keyword:END",
                "string:$f$", "keyword:LANGUAGE"), styled("AS $f$ BEGIN RETURN 1; END $f$ LANGUAGE plpgsql"));
        assertEquals(List.of("keyword:DO", "string:$$", "keyword:BEGIN"), styled("DO $$ BEGIN"));
        assertEquals(List.of("keyword:DO", "string:$$", "keyword:END", "string:$$"), styled("DO $$END$$"));
        assertEquals(List.of("keyword:SELECT", "string:$$ BEGIN $$"), styled("SELECT $$ BEGIN $$"));
    }

    @Test
    void un_testo_vuoto_ha_uno_stile_vuoto() {
        assertEquals(List.of(), styled(""));
    }
}
