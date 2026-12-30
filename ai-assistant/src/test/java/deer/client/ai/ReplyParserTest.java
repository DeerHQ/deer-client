package deer.client.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class ReplyParserTest {
    @Test
    void prendeIlBloccoSql() {
        String reply = "Ecco la query:\n```sql\nSELECT *\nFROM clienti;\n```\nSpero aiuti.";
        assertEquals("SELECT *\nFROM clienti;", ReplyParser.extractSql(reply));
    }

    @Test
    void preferisceIlBloccoSqlAgliAltri() {
        String reply = "```text\nnota\n```\n```SQL\nselect 1\n```";
        assertEquals("select 1", ReplyParser.extractSql(reply));
    }

    @Test
    void senzaBloccoSqlPrendeIlPrimoBlocco() {
        assertEquals("select 2", ReplyParser.extractSql("```\nselect 2\n```"));
    }

    @Test
    void senzaBlocchiPrendeTuttoIlTesto() {
        assertEquals("select 3 from t", ReplyParser.extractSql("  select 3 from t \n"));
    }

    @Test
    void unBloccoTroncatoPerdeSoloLApertura() {
        assertEquals("select 4\nfrom", ReplyParser.extractSql("```sql\nselect 4\nfrom"));
    }

    @Test
    void unaRispostaVuotaDaUnaQueryVuota() {
        assertEquals("", ReplyParser.extractSql(null));
        assertEquals("", ReplyParser.extractSql("   "));
        assertEquals("spiega", ReplyParser.explanation("  spiega \n"));
    }

    @Test
    void ogniPropostaHaIlSuoMotivo() {
        String reply = "La query legge tutta la tabella.\n\nSenza funzione l'indice si usa.\n```sql\nSELECT 1\n```\n"
                + "Un indice evita la lettura.\n\n```SQL\nCREATE INDEX i ON t (a);\n```\n```text\nnota\n```\nFine.";
        assertEquals(List.of(new Proposal("Senza funzione l'indice si usa.", "SELECT 1"),
                new Proposal("Un indice evita la lettura.", "CREATE INDEX i ON t (a);")),
                ReplyParser.proposals(reply));
    }

    @Test
    void unaSpiegazioneSenzaBlocchiNonPropone() {
        assertEquals(List.of(), ReplyParser.proposals("La query va già bene."));
        assertEquals(List.of(), ReplyParser.proposals(null));
    }
}
