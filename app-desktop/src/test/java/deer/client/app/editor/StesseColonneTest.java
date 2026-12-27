package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Quando una rilettura può tenere larghezze, ordine e colonne nascoste della griglia. */
class StesseColonneTest {
    private static final ColumnInfo KNOWN = new ColumnInfo("id", "integer", Types.INTEGER, "clienti");

    @Test
    void leColonneConLoStessoNomeTipoETabellaSonoLeStesse() {
        assertTrue(ResultsView.alike(List.of(KNOWN), List.of(new ColumnInfo("id", "integer", Types.INTEGER,
                "clienti"))));
        assertFalse(ResultsView.alike(List.of(KNOWN), List.of(new ColumnInfo("id", "integer", Types.INTEGER,
                "ordini"))));
        assertFalse(ResultsView.alike(List.of(KNOWN), List.of(new ColumnInfo("id", "bigint", Types.BIGINT,
                "clienti"))));
        assertFalse(ResultsView.alike(List.of(KNOWN), List.of(KNOWN, KNOWN)));
    }

    @Test
    void ilNomeDelTipoELaTabellaCheArrivanoDopoNonContano() {
        ColumnInfo early = new ColumnInfo("id", "int4", Types.INTEGER);
        assertTrue(ResultsView.alike(List.of(KNOWN), List.of(early)));
        assertTrue(ResultsView.alike(List.of(early), List.of(KNOWN)));
        assertFalse(ResultsView.alike(List.of(KNOWN), List.of(new ColumnInfo("codice", "int4", Types.INTEGER))));
    }
}
