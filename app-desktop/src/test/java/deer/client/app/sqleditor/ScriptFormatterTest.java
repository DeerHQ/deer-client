package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import deer.client.sqltools.SqlFormatter;
import org.junit.jupiter.api.Test;

class ScriptFormatterTest {
    private static final SqlFormatter FORMATTER = new SqlFormatter();

    private static String format(String script) {
        return ScriptFormatter.format(script, 0, script.length(), SqlFlavor.SQLITE, FORMATTER);
    }

    private static String sql(String sql) {
        return FORMATTER.format(sql, SqlFlavor.SQLITE);
    }

    @Test
    void leRigheDeiComandiRestanoComeSonoScritte() {
        String query = "select ${cliente} as cliente, ${ordine} as ordine;";
        String head = "@set cliente = 2\n-- ordine da leggere\n\n@set ordine = 7; -- fisso\n"
                + "@include anagrafiche/clienti.sql\n@export rr-2025.csv\n";
        String formatted = format(head + query + "\n");
        assertEquals(head + sql(query) + "\n", formatted);
        assertEquals(formatted, format(formatted));
    }

    @Test
    void ilComandoDopoUnaRigaVuotaNonSiUnisceAllIstruzione() {
        assertEquals(sql("select 1") + "\n\n@export  a-b.csv\n" + sql("select 2"),
                format("select 1\n\n@export  a-b.csv\nselect 2"));
    }

    @Test
    void ilCommentoFraLaRigaVuotaEIlComandoNonLiUnisce() {
        String tail = "\n\n-- estrazione\n@export a-b.csv\n";
        String formatted = format("select 1 -- uno" + tail + "select 2");
        assertEquals(sql("select 1 -- uno") + tail + sql("select 2"), formatted);
        assertEquals(formatted, format(formatted));
    }

    @Test
    void doveIlClienteNonRiconosceUnComandoSiFormattaComeSempre() {
        for (String script : new String[] {"select 'a\n@set x=1-2' from t", "/*\n@set x=1-2\n*/\nselect 1-2",
                "select 1,\n@x from t"}) {
            assertEquals(sql(script), format(script), script);
        }
    }

    @Test
    void conUnaSelezioneContaIlTestoIntero() {
        String script = "@export rr-2025.csv\nselect 1;";
        assertEquals("rr-2025.csv\n" + sql("select 1;"), ScriptFormatter.format(script, script.indexOf("rr-"),
                script.length(), SqlFlavor.SQLITE, FORMATTER));
    }
}
