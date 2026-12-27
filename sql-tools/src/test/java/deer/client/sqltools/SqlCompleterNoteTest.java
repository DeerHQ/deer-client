package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlCompleterNoteTest {
    private static final TableRef ORDINI = new TableRef(null, "ordini", TableRef.Kind.TABLE);

    /** Un catalogo con una nota sulla tabella e una sulla colonna importo. */
    private static final CatalogView CATALOG = new CatalogView() {
        @Override
        public List<String> schemas() {
            return List.of();
        }

        @Override
        public List<TableRef> tables(String schemaOrNull) {
            return List.of(ORDINI);
        }

        @Override
        public List<ColumnRef> columns(TableRef table) {
            return List.of(new ColumnRef("id", "integer"), new ColumnRef("importo", "real"));
        }

        @Override
        public String note(TableRef table, String column) {
            if (column == null) {
                return "Gli ordini dei clienti, **uno per riga**.";
            }
            return column.equals("importo") ? "## Importo\nIn euro, IVA inclusa; mai negativo, i resi stanno in"
                    + " un'altra tabella." : "";
        }
    };

    private List<Completion> at(String marked) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return new SqlCompleter().complete(text, caret, SqlFlavor.SQLITE, CATALOG);
    }

    private static Completion find(List<Completion> out, String label) {
        return out.stream().filter(c -> c.label().equals(label)).findFirst().orElseThrow();
    }

    @Test
    void laNotaDiUnaColonnaCompareNelDettaglioETuttaNellaProposta() {
        Completion importo = find(at("select imp| from ordini"), "importo");
        assertEquals("real · ordini — Importo", importo.detail());
        assertTrue(importo.note().contains("IVA inclusa"), importo.note());
        Completion id = find(at("select | from ordini"), "id");
        assertEquals("integer · ordini", id.detail());
        assertEquals("", id.note());
    }

    @Test
    void laNotaDiUnaTabellaPerdeIMarcatoriEsiAccorcia() {
        Completion ordini = find(at("select * from ord|"), "ordini");
        assertEquals("tabella — Gli ordini dei clienti, uno per riga.", ordini.detail());
        String lunga = SqlCompleter.withNote("", "x".repeat(100));
        assertEquals(SqlCompleter.NOTE_SUMMARY_CHARS, lunga.length());
        assertTrue(lunga.endsWith("…"));
    }
}
