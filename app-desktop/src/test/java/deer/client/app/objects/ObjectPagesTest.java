package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class ObjectPagesTest {

    @Test
    void iByteSiLeggonoConLUnitaGiusta() {
        assertEquals("512 B", ObjectPages.formatBytes(512));
        assertTrue(ObjectPages.formatBytes(1536).matches("1[.,]5 KB"));
        assertTrue(ObjectPages.formatBytes(5L * 1024 * 1024 * 1024).matches("5[.,]0 GB"));
    }

    @Test
    void leRigheDiSoloCommentoNonSiEseguono() {
        assertEquals(List.of(), SqlActionDialog.statements("-- SQLite non ha schemi\n-- seconda riga",
                SqlFlavor.STANDARD));
        assertEquals(2, SqlActionDialog.statements("DROP TABLE a;\n-- nota\nDROP TABLE b;", SqlFlavor.STANDARD)
                .size());
    }

    @Test
    void visteProcedureEFunzioniHannoLaPaginaSorgente() {
        assertTrue(ObjectEditorTab.hasSource(MetaKind.VIEW));
        assertTrue(ObjectEditorTab.hasSource(MetaKind.FUNCTION));
        assertFalse(ObjectEditorTab.hasSource(MetaKind.TABLE));
        assertTrue(ObjectActions.droppable(MetaKind.SEQUENCE));
        assertFalse(ObjectActions.droppable(MetaKind.COLUMN));
        assertTrue(ObjectActions.renamable(MetaKind.COLUMN));
    }

    @Test
    void unaColonnaSiEliminaDallaSuaTabellaMaNonDaUnaVista() {
        MetaNode column = new MetaNode(MetaKind.COLUMN, "citta", null, "s", "clienti", null, "text", true);
        MetaNode table = new MetaNode(MetaKind.TABLE, "clienti", null, "s", null, null, "", false);
        MetaNode view = new MetaNode(MetaKind.VIEW, "clienti", null, "s", null, null, "", false);
        assertTrue(ObjectActions.droppable(column, table));
        assertFalse(ObjectActions.droppable(column, view));
        assertEquals("ALTER TABLE \"s\".\"clienti\" DROP COLUMN \"citta\";",
                ObjectActions.dropSql(new StandardPlugin(), column, true));
    }
}
