package deer.client.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Explanation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** I commenti del SQL generato: italiano se nessuno dà le parole, e sempre commenti. */
class SqlCommentTest {

    @AfterEach
    void ripristina() {
        SqlComment.setWords(Explanation::message);
    }

    private static MetaNode nodo(String name) {
        return new MetaNode(MetaKind.MATERIALIZED_VIEW, name, null, null, null, null, "", false);
    }

    @Test
    void senzaParoleIlCommentoRestaInItaliano() {
        assertEquals("-- Il DDL di materialized view «vendite» non è disponibile per questo database.\n",
                DdlWriter.unavailable(nodo("vendite")));
    }

    @Test
    void leParoleSiChiedonoAOgniCommento() {
        String[] lingua = {"uno"};
        SqlComment.setWords(e -> lingua[0] + " " + e.key());
        assertEquals("-- uno ddl.NO_DROP", DdlWriter.unsupported(DdlNote.NO_DROP, "x"));
        lingua[0] = "due";
        assertEquals("-- due ddl.NO_DROP", DdlWriter.unsupported(DdlNote.NO_DROP, "x"));
    }

    @Test
    void unNomeConUnACapoNonEsceDalCommento() {
        for (String end : new String[] {"\n", "\r", "\r\n", "\u000B", "\f", "\u0085", "\u2028", "\u2029"}) {
            String name = "x" + end + "DROP TABLE clienti;" + end;
            for (String sql : new String[] {DdlWriter.unavailable(nodo(name)).stripTrailing(),
                    DdlWriter.unsupported(DdlNote.NO_DROP, name), SqlComment.text(name)}) {
                String[] lines = sql.split("\\R", -1);
                assertTrue(lines.length > 1, sql);
                for (String line : lines) {
                    assertTrue(line.startsWith("-- "), "fuori dal commento: " + line);
                }
                assertTrue(sql.chars().noneMatch(c -> "\r\u000B\f\u0085\u2028\u2029".indexOf(c) >= 0), sql);
            }
        }
    }
}
