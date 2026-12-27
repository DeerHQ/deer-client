package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.ai.AiConfig;
import deer.client.ai.AiProviderKind;
import deer.client.app.I18n;
import deer.client.core.AdminPolicy;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutionException;
import javafx.scene.control.MenuItem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SicurezzaLogicaTest {

    @AfterEach
    void togliLaPolicy() {
        AdminGuard.install(AdminPolicy.NONE);
    }

    private static AdminPolicy policy(String json) {
        return AdminPolicy.parse(json.getBytes(StandardCharsets.UTF_8), "test");
    }

    @Test
    void senzaPolicyNienteEVietato() {
        assertFalse(AdminGuard.exportForbidden());
        assertFalse(AdminGuard.aiForbidden());
        assertFalse(AdminGuard.pluginsForbidden());
        MenuItem item = AdminGuard.block(new MenuItem("Esporta"), AdminGuard.exportForbidden());
        assertFalse(item.isDisable());
        assertEquals("Esporta", item.getText());
        assertTrue(AdminGuard.describe(AdminPolicy.NONE).isEmpty());
    }

    @Test
    void unaVoceBloccataESpentaEDiceChiLHaBloccata() {
        AdminGuard.install(policy("{\"forbidExport\": true, \"forbidAiAssistant\": true}"));
        assertTrue(AdminGuard.exportForbidden());
        assertTrue(AdminGuard.aiForbidden());
        assertFalse(AdminGuard.pluginsForbidden());
        MenuItem item = AdminGuard.block(new MenuItem("Esporta"), AdminGuard.exportForbidden());
        assertTrue(item.isDisable());
        assertTrue(item.getText().startsWith("Esporta"));
        assertTrue(item.getText().contains(I18n.t("admin.blocked")));
        assertEquals(item.getText(), AdminGuard.withSuffix(item.getText()), "il testo non si ripete");
    }

    @Test
    void lExportSalvatoOPianificatoSiFermaConLaPolicy() {
        AdminGuard.install(policy("{\"forbidExport\": true}"));
        var future = new TransferJobs().exportTables(null, List.of(), ExportFormat.CSV, Path.of("."),
                ExportOptions.defaults(), new ExecutionOptions(100, 100, false), t -> { });
        ExecutionException e = assertThrows(ExecutionException.class, future::get);
        assertInstanceOf(IOException.class, e.getCause());
        assertEquals(I18n.t("admin.exportForbidden"), e.getCause().getMessage());
    }

    @Test
    void laDescrizioneElencaOgniRestrizione() {
        List<String> all = AdminGuard.describe(policy("{\"readOnly\": [\"PROD\", \"UAT\"], \"forbidExport\": true,"
                + " \"forbidAiAssistant\": true, \"forbidPlugins\": true, \"forceConfirmations\": true}"));
        assertEquals(5, all.size());
        assertTrue(all.getFirst().contains("UAT, PROD"), all.getFirst());
        assertEquals(I18n.t("admin.rule.readOnlyAll"), AdminGuard.describe(policy("{\"readOnly\": true}")).getFirst());
    }

    @Test
    void leChiaviDaRicifrareComprendonoConnessioniEAssistente() {
        ConnectionProfile plain = ConnectionProfile.create("a", "d");
        ConnectionProfile saved = new ConnectionProfile("b", "b", "d", "", 0, "", "", "", null, Environment.PROD, "",
                false, true, true);
        List<String> keys = SecurityKeys.collect(List.of(plain, saved), List.of());
        assertTrue(keys.contains(plain.credentialKey()));
        assertTrue(keys.contains(plain.sshCredentialKey()));
        assertTrue(keys.contains("proxy:" + plain.id()));
        assertTrue(keys.contains(saved.credentialKey()));
        for (AiProviderKind k : AiProviderKind.values()) {
            assertTrue(keys.contains(AiConfig.credentialKey(k)));
        }
        assertEquals(keys.size(), keys.stream().distinct().count());
    }

    @Test
    void laNuovaPasswordPrincipaleDeveEssereLungaERipetuta() {
        var enable = MasterPasswordDialog.Mode.ENABLE;
        assertNotNull(MasterPasswordDialog.validate(enable, "", "corta", "corta"));
        assertNotNull(MasterPasswordDialog.validate(enable, "", "abbastanza-lunga", "diversa-lunga"));
        assertNull(MasterPasswordDialog.validate(enable, "", "abbastanza-lunga", "abbastanza-lunga"));
        var change = MasterPasswordDialog.Mode.CHANGE;
        assertNotNull(MasterPasswordDialog.validate(change, "", "abbastanza-lunga", "abbastanza-lunga"));
        assertNotNull(MasterPasswordDialog.validate(change, "abbastanza-lunga", "abbastanza-lunga",
                "abbastanza-lunga"));
        assertNull(MasterPasswordDialog.validate(change, "vecchia-123", "abbastanza-lunga", "abbastanza-lunga"));
        assertNotNull(MasterPasswordDialog.validate(MasterPasswordDialog.Mode.DISABLE, "", "", ""));
        assertNull(MasterPasswordDialog.validate(MasterPasswordDialog.Mode.DISABLE, "x", "", ""));
    }
}
