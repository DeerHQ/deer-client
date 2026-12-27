package deer.client.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
