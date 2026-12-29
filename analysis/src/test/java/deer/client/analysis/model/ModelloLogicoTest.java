package deer.client.analysis.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.model.DataModel.Attribute;
import deer.client.analysis.model.DataModel.Cardinality;
import deer.client.analysis.model.DataModel.Entity;
import deer.client.analysis.model.DataModel.Relationship;
import deer.client.db.LogicalType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModelloLogicoTest {

    /** Un negozio: clienti, ordini, prodotti, profili 1:1 e ordini-prodotti N:M. */
    static DataModel negozio() {
        Entity clienti = new Entity("clienti", "Le persone che comprano", 40, 60, List.of(
                Attribute.of("id", LogicalType.of(LogicalType.Kind.INTEGER), true),
                new Attribute("nome", "text(80)", true, "", "Nome e cognome"),
                Attribute.of("email", LogicalType.text(200), false),
                new Attribute("attivo", "boolean", true, "1", "")), List.of("id"),
                List.of(new DataModel.Unique("uq_clienti_email", List.of("email"))), List.of());
        Entity ordini = new Entity("ordini", "", 400, 60, List.of(
                Attribute.of("id", LogicalType.of(LogicalType.Kind.BIGINT), true),
                Attribute.of("cliente_id", LogicalType.of(LogicalType.Kind.INTEGER), true),
                Attribute.of("importo", LogicalType.decimal(10, 2), false),
                Attribute.of("creato", LogicalType.of(LogicalType.Kind.TIMESTAMP), true),
                Attribute.of("codice", LogicalType.of(LogicalType.Kind.UUID), false),
                Attribute.of("dettagli", LogicalType.of(LogicalType.Kind.JSON), false)), List.of("id"),
                List.of(), List.of(new DataModel.Index("ix_ordini_creato", false, List.of("creato"))));
        Entity prodotti = Entity.of("prodotti", List.of(
                Attribute.of("sku", LogicalType.text(20), true),
                Attribute.of("foto", LogicalType.of(LogicalType.Kind.BINARY), false),
                Attribute.of("uscita", LogicalType.of(LogicalType.Kind.DATE), false)), List.of("sku"));
        Entity profili = Entity.of("profili", List.of(
                Attribute.of("cliente_id", LogicalType.of(LogicalType.Kind.INTEGER), true),
                Attribute.of("bio", LogicalType.text(0), false)), List.of("cliente_id"));
        return new DataModel(DataModel.FORMAT, "Negozio", List.of(ordini, clienti, prodotti, profili), List.of(
                new Relationship("fk_ordini_clienti", "ordini", List.of("cliente_id"), "clienti", List.of("id"),
                        Cardinality.ONE_TO_MANY, "CASCADE", null, null),
                new Relationship("fk_profili_clienti", "profili", List.of("cliente_id"), "clienti", List.of("id"),
                        Cardinality.ONE_TO_ONE, null, null, null),
                new Relationship("righe", "ordini", List.of(), "prodotti", List.of(), Cardinality.MANY_TO_MANY,
                        null, null, "ordini_prodotti")),
                List.of(new DataModel.Note("n1", "Da rivedere con\nl'amministrazione", 10, 300)));
    }

    @Test
    void ilFileDelModelloSiRileggeUgualeEConLeStesseRighe(@TempDir Path dir) throws IOException {
        DataModel model = negozio();
        Path file = dir.resolve("negozio." + ModelFile.EXTENSION);
        ModelFile.write(model, file);
        String first = Files.readString(file);
        DataModel back = ModelFile.read(file);
        assertEquals(model.canonical(), back);
        ModelFile.write(back, file);
        assertEquals(first, Files.readString(file), "salvare due volte dà gli stessi byte");
        assertFalse(first.contains("\r"), "a capo sempre \\n");
        assertTrue(first.endsWith("}\n"));
        // Ordine stabile: le entità per nome, qualunque sia l'ordine in memoria.
        assertTrue(first.indexOf("\"clienti\"") < first.indexOf("\"ordini\""));
        assertTrue(first.contains("\"type\": \"decimal(10,2)\""), first);
        assertTrue(first.contains("\"cardinality\": \"N:M\""), first);
        assertFalse(first.contains("\"required\": false"), "i valori predefiniti non si scrivono");
    }

    @Test
    void ilFileConservaLaGenerazioneDellaColonna() throws IOException {
        var generation = new DataModel.Generation("postgresql", "GENERATED ALWAYS AS IDENTITY", true, false);
        var id = new Attribute("id", "integer", true, "", "", false, generation);
        DataModel model = DataModel.empty("Negozio")
                .withEntity(Entity.of("clienti", List.of(id), List.of("id")));

        DataModel read = ModelFile.fromJson(ModelFile.toJson(model));

        assertEquals(DataModel.GENERATION_FORMAT, read.format());
        assertEquals(id, read.entities().getFirst().attributes().getFirst());
    }

    @Test
    void ilTipoAstrattoSiLeggeESiScriveInFormaCanonica() {
        assertEquals("decimal(10,2)", LogicalType.parse(" DECIMAL ( 10 , 2 ) ").toString());
        assertEquals("text(80)", LogicalType.parse("text(80)").toString());
        assertEquals("text", LogicalType.parse("TEXT").toString());
        assertEquals("uuid", LogicalType.parse("uuid").toString());
        // La scala può superare la precisione o essere negativa: PostgreSQL e Oracle lo ammettono.
        assertEquals("decimal(2,5)", LogicalType.parse("decimal(2, 5)").toString());
        assertEquals("decimal(4,-2)", LogicalType.parse("decimal(4,-2)").toString());
        assertEquals("decimal", LogicalType.decimal(0, 3).toString());
        assertThrows(IllegalArgumentException.class, () -> LogicalType.parse("decimal(-4,2)"));
        assertThrows(IllegalArgumentException.class, () -> LogicalType.parse("integer(4)"));
        assertThrows(IllegalArgumentException.class, () -> LogicalType.parse("varchar(4)"));
        assertThrows(IllegalArgumentException.class, () -> LogicalType.parse("text(4,2)"));
    }

    @Test
    void unModelloConErroriNonSiLegge() {
        DataModel bad = negozio().withRelationship(Relationship.oneToMany("fk_x", "ordini", List.of("manca"),
                "clienti", List.of("id")));
        List<String> problems = ModelCheck.problems(bad);
        assertEquals(1, problems.size(), problems.toString());
        assertTrue(problems.getFirst().contains("manca"));
        IOException e = assertThrows(IOException.class, () -> ModelFile.fromJson(ModelFile.toJson(bad)));
        assertTrue(e.getMessage().contains("manca"));
        assertThrows(IOException.class, () -> ModelFile.fromJson("{\"format\": 99, \"name\": \"x\"}"));
    }

    @Test
    void rinominareUnEntitaAggiornaLeRelazioni() {
        DataModel model = negozio();
        Entity clienti = model.entity("clienti").orElseThrow();
        DataModel renamed = model.replaceEntity("clienti", new Entity("persone", clienti.comment(), clienti.x(),
                clienti.y(), clienti.attributes(), clienti.primaryKey(), clienti.uniques(), clienti.indexes()));
        assertEquals("persone", renamed.relationship("fk_ordini_clienti").orElseThrow().to());
        assertTrue(ModelCheck.problems(renamed).isEmpty(), ModelCheck.problems(renamed).toString());
        DataModel without = renamed.withoutEntity("persone");
        assertEquals(1, without.relationships().size());
    }
}
