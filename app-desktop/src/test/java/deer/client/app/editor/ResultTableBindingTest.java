package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.RowChange;
import deer.client.sql.IdentifierCase;
import deer.client.sql.SingleTableSelect;
import deer.client.sql.SqlFlavor;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ResultTableBindingTest {
    private static final TableInfo CLIENTI = new TableInfo(
            new MetaNode(MetaKind.TABLE, "clienti", null, "vendite", null, null, "", false),
            List.of(col("id", 1), col("nome", 2), col("email", 3)), List.of("id"), List.of(), List.of(), "");

    private static ColumnDef col(String name, int ordinal) {
        return new ColumnDef(name, "varchar", Types.VARCHAR, 50, 0, true, null, false, "", ordinal);
    }

    private static SingleTableSelect select(String sql) {
        return SingleTableSelect.parse(sql, SqlFlavor.STANDARD).orElseThrow();
    }

    @Test
    void conLaChiaveNelRisultatoLeColonneDellaTabellaSiModificano() {
        ResultTableBinding b = ResultTableBinding.bind(select("select id as codice, nome, upper(email) as e "
                + "from vendite.clienti"), List.of("codice", "nome", "e"), CLIENTI, List.of("id"));
        assertTrue(b.editable());
        assertEquals(Set.of(0, 1), b.editableColumns());
        assertEquals(List.of("codice"), b.keyLabels());
    }

    @Test
    void senzaLaChiaveNelRisultatoNonSiModifica() {
        ResultTableBinding b = ResultTableBinding.bind(select("select nome, email from clienti"),
                List.of("nome", "email"), CLIENTI, List.of("id"));
        assertFalse(b.editable());
        assertEquals(List.of("id"), b.missingKeyColumns());
    }

    /** In PostgreSQL «Id» senza virgolette è la colonna «id», non la chiave «Id». */
    @Test
    void unNomeSenzaVirgoletteNonPrendeLaChiaveScrittaConLeMaiuscole() {
        TableInfo codici = new TableInfo(CLIENTI.table(), List.of(col("id", 1), col("Id", 2), col("nome", 3)),
                List.of("Id"), List.of(), List.of(), "");
        ResultTableBinding sbagliata = ResultTableBinding.bind(select("select Id, nome from codici where id = 2"),
                List.of("id", "nome"), codici, List.of("Id"), IdentifierCase.LOWER);
        assertFalse(sbagliata.editable());
        assertEquals(List.of("Id"), sbagliata.missingKeyColumns());
        ResultTableBinding giusta = ResultTableBinding.bind(select("select \"Id\", Nome from codici"),
                List.of("Id", "nome"), codici, List.of("Id"), IdentifierCase.LOWER);
        assertTrue(giusta.editable());
        assertEquals("nome", giusta.labelToColumn().get("nome"));
    }

    @Test
    void leModificheTornanoAiNomiDelCatalogo() {
        ResultTableBinding b = ResultTableBinding.bind(select("select id as codice, nome as n from clienti"),
                List.of("codice", "n"), CLIENTI, List.of("id"));
        RowChange.Update u = (RowChange.Update) b.translate(new RowChange.Update(Map.of("codice", 7),
                Map.of("n", "Rossi")));
        assertEquals(Map.of("id", 7), u.keyValues());
        assertEquals(Map.of("nome", "Rossi"), u.newValues());
    }

    @Test
    void leColonneDelDatabaseSiTrovanoAncheConUnAltroNomeEQuelleCalcolateNonSiModificano() {
        TableInfo table = new TableInfo(CLIENTI.table(), List.of(new ColumnDef("id", "serial", Types.INTEGER, 0, 0,
                false, null, true, "", 1), col("nome", 2), new ColumnDef("lungo", "int4", Types.INTEGER, 0, 0, true,
                null, false, "", 3, true)), List.of("id"), List.of(), List.of(), "");
        List<String> labels = List.of("n", "codice", "lungo");
        ResultTableBinding b = ResultTableBinding.bind(select("select nome as n, id as codice, lungo from clienti"),
                labels, table, List.of("id"));
        assertEquals(Set.of(0, 1), b.editableColumns());
        assertEquals(Set.of(1, 2), b.columnsWhere(labels, table, c -> c.autoIncrement() || c.generated()));
    }

    @Test
    void duePresenzeDellaStessaColonnaSiConosconoEDueValoriDiversiSonoUnConflitto() {
        List<String> labels = List.of("id", "spesa", "costo");
        ResultTableBinding b = ResultTableBinding.bind(select("select id, nome as spesa, nome as costo from clienti"),
                labels, CLIENTI, List.of("id"));
        assertEquals(Map.of(1, List.of(2), 2, List.of(1)), b.twins(labels));
        assertEquals("nome", b.conflict(new RowChange.Insert(Map.of("spesa", "1", "costo", "2"))).orElseThrow());
        assertFalse(b.conflict(new RowChange.Insert(Map.of("spesa", "1", "costo", "1"))).isPresent());
    }
}
