package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** La struttura di una tabella di CockroachDB tace la colonna nascosta {@code rowid} e la sua chiave, senza server. */
class CockroachColonneNascosteTest {
    private static final MetaNode NOTE = new MetaNode(MetaKind.TABLE, "note", null, "public", null, null, "", false);

    private static ColumnDef col(String name, int ordinal) {
        return new ColumnDef(name, "INT8", Types.BIGINT, 0, 0, false, null, false, "", ordinal);
    }

    @Test
    void unaTabellaSenzaChiaveNonMostraRowidNéLaChiaveCheIlServerLeDà() {
        TableInfo raw = new TableInfo(NOTE, List.of(col("id", 1), col("rowid", 2)), List.of("rowid"), List.of(),
                List.of(new IndexDef("note_pkey", true, List.of("rowid")), new IndexDef("note_id", false,
                        List.of("id"))), "");
        TableInfo shown = CockroachPlugin.withoutHidden(raw, Set.of("rowid"));
        assertEquals(List.of("id"), shown.columns().stream().map(ColumnDef::name).toList());
        assertTrue(shown.primaryKey().isEmpty(), "la chiave su rowid non è dell'utente");
        assertEquals(List.of("note_id"), shown.indexes().stream().map(IndexDef::name).toList());
    }

    @Test
    void unaChiaveDellUtenteRestaAncheSeSiChiamaRowid() {
        TableInfo raw = new TableInfo(NOTE, List.of(col("rowid", 1)), List.of("rowid"), List.of(), List.of(), "");
        assertSame(raw, CockroachPlugin.withoutHidden(raw, Set.of()), "nessuna colonna nascosta: nulla cambia");
    }
}
