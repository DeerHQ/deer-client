package deer.client.ai;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PromptBuilderTest {
    static final SchemaContext.Table CLIENTI = new SchemaContext.Table("vendite", "clienti", false,
            List.of(new SchemaContext.Column("id", "integer", false), new SchemaContext.Column("nome", "varchar(80)",
                    true)), List.of("id"), List.of());
    static final SchemaContext.Table ORDINI = new SchemaContext.Table("vendite", "ordini", false,
            List.of(new SchemaContext.Column("id", "integer", false), new SchemaContext.Column("cliente_id", "integer",
                    false)), List.of("id"), List.of(new SchemaContext.ForeignKey(List.of("cliente_id"),
                    "vendite.clienti", List.of("id"))));
    static final Map<String, SchemaContext.Rows> ESEMPI = Map.of("vendite.clienti",
            new SchemaContext.Rows(List.of("id", "nome"), List.of(List.of("1", "Rossi Mario"))));

    private final PromptBuilder builder = new PromptBuilder("Italian");

    @Test
    void ilContestoHaDialettoColonneEChiavi() {
        AiPrompt p = builder.generate(new SchemaContext("DialettoX", List.of(CLIENTI, ORDINI), Map.of(), false),
                "clienti con più ordini");
        assertTrue(p.system().contains("DialettoX"));
        assertTrue(p.user().contains("TABLE vendite.clienti"));
        assertTrue(p.user().contains("id integer NOT NULL"));
        assertTrue(p.user().contains("PRIMARY KEY (id)"));
        assertTrue(p.user().contains("FOREIGN KEY (cliente_id) REFERENCES vendite.clienti (id)"));
        assertTrue(p.user().endsWith("Request:\nclienti con più ordini"));
    }

    @Test
    void senzaConsensoLeRigheNonEntrano() {
        AiPrompt p = builder.generate(new SchemaContext("X", List.of(CLIENTI), ESEMPI, false), "tutti");
        assertFalse(p.user().contains("Rossi Mario"));
        assertFalse(p.user().contains("Sample rows"));
        assertFalse(p.preview().contains("Rossi Mario"));
    }

    @Test
    void conIlConsensoLeRigheEntranoSoloPerLeTabelleScelte() {
        AiPrompt p = builder.generate(new SchemaContext("X", List.of(CLIENTI), ESEMPI, true), "tutti");
        assertTrue(p.user().contains("Sample rows of vendite.clienti (1):"));
        assertTrue(p.user().contains("1 | Rossi Mario"));
        Map<String, SchemaContext.Rows> altrove = Map.of("vendite.ordini",
                new SchemaContext.Rows(List.of("id"), List.of(List.of("segreto-ordine"))));
        AiPrompt q = builder.generate(new SchemaContext("X", List.of(CLIENTI), altrove, true), "tutti");
        assertFalse(q.user().contains("segreto-ordine"));
    }

    @Test
    void soloLeTabelleSceltePartono() {
        AiPrompt p = builder.explain(new SchemaContext("X", List.of(ORDINI), Map.of(), false),
                "select * from ordini");
        assertTrue(p.user().contains("vendite.ordini"));
        assertFalse(p.user().contains("TABLE vendite.clienti"));
        assertTrue(p.user().contains("```sql\nselect * from ordini\n```"));
        assertTrue(p.system().contains("Answer in Italian"));
    }

    @Test
    void senzaTabelleLoDice() {
        AiPrompt p = builder.generate(new SchemaContext("X", List.of(), Map.of(), false), "ciao");
        assertTrue(p.user().contains("no tables selected"));
    }

    @Test
    void conIlConsensoRitiratoLeRigheSpariscono() {
        SchemaContext c = new SchemaContext("X", List.of(CLIENTI), ESEMPI, true).withoutRows();
        assertFalse(builder.generate(c, "x").user().contains("Rossi"));
    }

    @Test
    void leNoteDiTabellaEColonnaPartonoComeCommentiSopraLaRiga() {
        SchemaContext.Table t = new SchemaContext.Table(null, "ordini", false,
                List.of(new SchemaContext.Column("id", "integer", false),
                        new SchemaContext.Column("importo", "real", true, "In euro.\n\nIVA inclusa.")),
                List.of("id"), List.of(), "Un ordine per riga.");
        String text = PromptBuilder.schema(new SchemaContext("SQLite", List.of(t), Map.of(), false));
        assertTrue(text.contains("-- note: Un ordine per riga.\nTABLE ordini ("), text);
        assertTrue(text.contains("  -- note: In euro.\n  --   IVA inclusa.\n  importo real"), text);
        assertFalse(text.contains("--   \n"), text);
    }

    @Test
    void ottimizzareMandaPianoEIndiciMaNonLeRighe() {
        AiPrompt p = builder.optimize(new SchemaContext("DialettoX", List.of(CLIENTI), ESEMPI, false),
                "SELECT * FROM clienti WHERE nome = :n", "Seq Scan on clienti (cost=9)",
                "clienti: about 900 rows\n  INDEX i_nome (nome)");
        assertTrue(p.system().contains("DialettoX"));
        assertTrue(p.system().contains("Italian"));
        assertTrue(p.user().contains("TABLE vendite.clienti"));
        assertTrue(p.user().contains("SELECT * FROM clienti WHERE nome = :n"));
        assertTrue(p.user().contains("INDEX i_nome (nome)"));
        assertTrue(p.user().endsWith("Estimated execution plan:\nSeq Scan on clienti (cost=9)"));
        assertFalse(p.preview().contains("Rossi Mario"));
    }

    @Test
    void senzaPianoLoSiDiceAlModello() {
        AiPrompt p = builder.optimize(new SchemaContext("X", List.of(CLIENTI), Map.of(), false), "SELECT 1", "", "");
        assertTrue(p.user().endsWith("Estimated execution plan:\nnot available"));
        assertFalse(p.user().contains("Rows and indexes"));
    }
}
