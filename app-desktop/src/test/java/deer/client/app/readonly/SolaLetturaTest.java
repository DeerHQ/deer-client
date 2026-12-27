package deer.client.app.readonly;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.ai.AgentTools;
import deer.client.ai.ToolSpec;
import deer.client.ai.mcp.ReadOnlySql;
import deer.client.app.automation.WriteGuard;
import deer.client.core.ConnectionProfile;
import deer.client.core.ReadOnlyMode;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * «Solo lettura» lato applicazione: gli script delle attività pianificate e
 * della CLI, il legame con la presentazione, gli strumenti dell'agente AI e
 * il server MCP, che restano letture.
 */
class SolaLetturaTest {

    @AfterEach
    void spegni() {
        ReadOnlyMode.reset();
        ReadOnlySwitch.presentationChanged(false);
        ReadOnlyMode.reset();
    }

    @Test
    void gliScriptCheScrivonoNonPartonoNeiPianificatiENellaCli() {
        ConnectionProfile p = ConnectionProfile.create("prova", "sqlite");
        List<String> writes = List.of("SELECT 1", "UPDATE t SET a = 1 WHERE id = 2");
        assertTrue(WriteGuard.refusal(p, writes, SqlFlavor.STANDARD, true).isEmpty(), "spento, con il sì dell'utente si esegue");
        ReadOnlyMode.set(true);
        String why = WriteGuard.refusal(p, writes, SqlFlavor.STANDARD, true).orElseThrow();
        assertTrue(why.contains("Solo lettura"), why);
        assertTrue(WriteGuard.refusal(p, List.of("SELECT * FROM t", "COMMIT"), SqlFlavor.STANDARD, false).isEmpty(),
                "le letture si eseguono lo stesso");
        assertTrue(WriteGuard.refusal(p, List.of("SELECT * INTO copia FROM t"), SqlFlavor.STANDARD, true).isPresent());
    }

    @Test
    void laPresentazioneAccendeESpegneLaSolaLetturaSeLaPreferenzaLoChiede(@TempDir Path dir) {
        ReadOnlyMode.open(dir);
        ReadOnlySwitch.presentationChanged(true);
        assertTrue(ReadOnlyMode.isOn());
        ReadOnlySwitch.presentationChanged(false);
        assertFalse(ReadOnlyMode.isOn(), "l'aveva accesa la presentazione: si spegne con lei");

        ReadOnlySwitch.set(true);
        ReadOnlySwitch.presentationChanged(true);
        ReadOnlySwitch.presentationChanged(false);
        assertTrue(ReadOnlyMode.isOn(), "accesa dall'utente: resta accesa");

        ReadOnlySwitch.set(false);
        ReadOnlyMode.setWithPresentation(false);
        ReadOnlySwitch.presentationChanged(true);
        assertFalse(ReadOnlyMode.isOn(), "senza la preferenza la presentazione non la tocca");
        assertFalse(ReadOnlyMode.open(dir).withPresentation(), "la preferenza è salvata");
    }

    @Test
    void lAvvisoDiceCheCosaEStatoFermatoEDoveSiSpegne() {
        String text = ReadOnlyNotice.text("grid");
        assertTrue(text.startsWith("La modifica nella griglia"), text);
        assertTrue(text.contains("barra di stato"), text);
        assertTrue(ReadOnlyNotice.text("sconosciuta").startsWith("L'istruzione"));
        assertFalse(ReadOnlyNotice.blocked("grid"), "spento non blocca nulla");
    }

    @Test
    void gliStrumentiDellAgenteAiNonScrivono() {
        Set<String> names = AgentTools.specs().stream().map(ToolSpec::name).collect(Collectors.toSet());
        assertEquals(Set.of(AgentTools.DESCRIBE_TABLE, AgentTools.SAMPLE_ROWS, AgentTools.PROPOSE_QUERY), names,
                "uno strumento nuovo va controllato contro «Solo lettura»");
    }

    @Test
    void ilServerMcpRifiutaOgniScrittura() {
        for (String sql : List.of("UPDATE t SET a = 1", "DELETE FROM t WHERE id = 1", "DROP TABLE t",
                "SELECT * INTO copia FROM t", "EXPLAIN ANALYZE DELETE FROM t", "CREATE TABLE x (a int)",
                "WITH x AS (DELETE FROM t RETURNING *) SELECT * FROM x", "SELECT 1; DELETE FROM t")) {
            assertTrue(ReadOnlySql.refusal(sql, SqlFlavor.POSTGRESQL).isPresent(), sql);
        }
        assertTrue(ReadOnlySql.refusal("SELECT * FROM t", SqlFlavor.POSTGRESQL).isEmpty());
    }
}
