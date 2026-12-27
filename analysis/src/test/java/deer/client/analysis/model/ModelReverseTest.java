package deer.client.analysis.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.TableInfo;
import deer.client.engine.PluginRegistry;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I nomi delle tabelle puntate durante l'importazione di uno schema. */
class ModelReverseTest {
    private static final DatabasePlugin PLUGIN = PluginRegistry.load().byId("sqlite").orElseThrow();
    private static final ColumnDef ID = new ColumnDef("id", "INTEGER", Types.INTEGER, 10, 0, false, null, false, "", 1);
    private static final ColumnDef CUSTOMER = new ColumnDef("cliente", "INTEGER", Types.INTEGER, 10, 0, true,
            null, false, "", 2);

    private static TableInfo clients(String catalog, String schema) {
        return new TableInfo(ModelSchema.node("CLIENTI", catalog, schema), List.of(ID), List.of("id"),
                List.of(), List.of(), "");
    }

    private static TableInfo orders(String catalog, String schema, String reference) {
        var fk = new ForeignKeyDef("fk_ordini", List.of("cliente"), reference, "clienti", List.of("id"), null, null);
        return new TableInfo(ModelSchema.node("ordini", catalog, schema), List.of(ID, CUSTOMER), List.of("id"),
                List.of(fk), List.of(), "");
    }

    @Test
    void ilVincoloEsternoNonSiSpostaSullaTabellaLocaleNeancheDopoIlSalvataggio(@TempDir Path dir)
            throws IOException {
        TableInfo orders = orders(null, "origine", "comune");
        var result = ModelReverse.fromTables("modello", List.of(orders, clients(null, "origine")), PLUGIN);
        assertEquals(List.of(Explanation.of(ModelProblem.FOREIGN_KEY_OUTSIDE, "ordini", "comune.clienti")),
                result.notes());
        assertEquals(ModelReverse.fromTables("modello", List.of(orders), PLUGIN).notes(), result.notes());
        assertTrue(result.model().relationships().isEmpty());
        Path file = dir.resolve("prova." + ModelFile.EXTENSION);
        ModelFile.write(result.model(), file);
        DataModel saved = ModelFile.read(file);
        assertEquals(2, saved.entities().size());
        assertTrue(saved.relationships().isEmpty());
        assertFalse(ModelSchema.ddl(saved, PLUGIN, null, null).contains("FOREIGN KEY"));
    }

    @Test
    void ilRiferimentoLocaleEsplicitoOImplicitoConservaIlNomeDelCatalogo() {
        for (String ref : new String[] {null, "", "origine"}) {
            var result = ModelReverse.fromTables("modello", List.of(orders(null, "origine", ref),
                    clients(null, "origine")), PLUGIN);
            assertTrue(result.notes().isEmpty());
            assertEquals("CLIENTI", result.model().relationship("fk_ordini").orElseThrow().to());
        }
    }

    @Test
    void schemiCheDifferisconoSoloPerMaiuscolePossonoEssereDistinti() {
        var result = ModelReverse.fromTables("modello", List.of(orders(null, "origine", "Origine"),
                clients(null, "origine")), PLUGIN);
        assertTrue(result.model().relationships().isEmpty());
        assertEquals(List.of(Explanation.of(ModelProblem.FOREIGN_KEY_OUTSIDE, "ordini", "Origine.clienti")),
                result.notes());
    }

    @Test
    void iCataloghiSenzaSchemaRestanoDistinti() {
        var result = ModelReverse.fromTables("modello", List.of(orders("origine", null, "comune"),
                clients("origine", null)), PLUGIN);
        assertTrue(result.model().relationships().isEmpty());
        assertEquals(List.of(Explanation.of(ModelProblem.FOREIGN_KEY_OUTSIDE, "ordini", "comune.clienti")),
                result.notes());
    }
}
