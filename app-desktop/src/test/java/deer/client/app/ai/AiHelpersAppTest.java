package deer.client.app.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.DependencyDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.ReferenceDef;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Le parti del pannello AI che non hanno bisogno della finestra. */
class AiHelpersAppTest {
    @Test
    void ilTrascinamentoPortaConnessioneTipoENome() {
        List<AiDrag.Dragged> d = AiDrag.parse("smoke-sqlite\tTABLE\t\tmain\tclienti\nx\tNONESISTE\t\t\tq\nrotta\n");
        assertEquals(1, d.size());
        assertEquals("smoke-sqlite", d.getFirst().profileId());
        assertEquals(MetaKind.TABLE, d.getFirst().node().kind());
        assertEquals("main", d.getFirst().node().schema());
        assertEquals("clienti", d.getFirst().node().name());
    }

    @Test
    void ilCommentoPropostoEPrimaFraseSenzaFormattazione() {
        assertEquals("Anagrafica dei **clienti** del negozio.".replace("**", ""),
                AiDescribe.comment("Anagrafica dei **clienti** del negozio. Ogni riga è un cliente.\n\nColonne: ..."));
        assertEquals("", AiDescribe.comment(""));
        assertTrue(AiDescribe.comment("x".repeat(900)).length() <= AiDescribe.MAX_COMMENT);
    }

    @Test
    void iRiferimentiDiventanoUnaRigaCiascuno() {
        String r = AiDescribe.references(List.of(new ReferenceDef("main", "ordini", new ForeignKeyDef("fk_cliente",
                List.of("cliente_id"), "main", "clienti", List.of("id"), "", ""))), List.of(new DependencyDef("main",
                        "totali", "VIEW", true)));
        assertEquals("referenced by main.ordini (foreign key fk_cliente)\nused by view main.totali", r);
        assertTrue(AiDescribe.describable(MetaKind.PROCEDURE));
        assertFalse(AiDescribe.describable(MetaKind.SCHEMA));
    }

    @Test
    void leImmaginiSiRiconosconoDallEstensione() {
        assertEquals(Optional.of("image/png"), AiChatPanel.imageType("schema.png"));
        assertEquals(Optional.of("image/jpeg"), AiChatPanel.imageType("foto.jpeg"));
        assertEquals(Optional.empty(), AiChatPanel.imageType("note.txt"));
    }
}
