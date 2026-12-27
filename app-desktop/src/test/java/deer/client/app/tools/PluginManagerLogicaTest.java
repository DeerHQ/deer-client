package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.I18n;
import deer.client.app.PluginSettings;
import deer.client.core.JsonFileStore;
import deer.client.engine.plugins.ExternalPlugin;
import deer.client.engine.plugins.ExternalPlugin.Reason;
import deer.client.engine.plugins.ExternalPlugin.Status;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le impostazioni dei plugin e i testi della finestra dei plugin, senza finestre. */
class PluginManagerLogicaTest {
    private static final String IMPRONTA = "AB:".repeat(31) + "AB";

    private static ExternalPlugin plugin(Status status, Reason reason, String detail) {
        return new ExternalPlugin("esempio.jar", "esempio", "1.0.0", ">=0.1.0", "", status, reason, detail,
                IMPRONTA, "CN=Autore", List.of());
    }

    @Test
    void laFiduciaSiDaESiRevocaPerImprontaEResistaSuDisco(@TempDir Path dir) throws Exception {
        PluginSettings s = PluginSettings.defaults().withTrusted(IMPRONTA.toLowerCase(java.util.Locale.ROOT)
                .replace(":", ""), "CN=Autore");
        assertTrue(s.isTrusted(IMPRONTA));
        assertEquals(List.of(new PluginSettings.TrustedSigner(IMPRONTA, "CN=Autore")), s.trustedSigners());
        assertEquals(1, s.withTrusted(IMPRONTA, "CN=Autore").trustedSigners().size(), "niente doppioni");

        JsonFileStore<PluginSettings> file = new JsonFileStore<>(dir.resolve("plugins.json"), PluginSettings.class);
        file.write(s.withDisabled("esempio", true));
        PluginSettings letto = file.read().orElseThrow().normalized();
        assertTrue(letto.isTrusted(IMPRONTA));
        assertTrue(letto.isDisabled("esempio"));
        assertFalse(letto.withDisabled("esempio", false).isDisabled("esempio"));
        assertFalse(letto.withoutTrusted(IMPRONTA).isTrusted(IMPRONTA));
    }

    @Test
    void unFileVecchioOVuotoDaImpostazioniVuote() {
        PluginSettings s = new PluginSettings(null, null).normalized();
        assertTrue(s.trustedSigners().isEmpty());
        assertTrue(s.disabledPlugins().isEmpty());
    }

    @Test
    void loStatoMostraIlMotivoDelBlocco() {
        I18n.init("it");
        assertEquals("caricato", PluginManagerDialog.state(new PluginManagerDialog.Row(
                plugin(Status.LOADED, null, ""), null)));
        assertEquals("bloccato: non firmato", PluginManagerDialog.state(new PluginManagerDialog.Row(
                plugin(Status.BLOCKED, Reason.UNSIGNED, ""), null)));
        String versione = PluginManagerDialog.state(new PluginManagerDialog.Row(
                plugin(Status.BLOCKED, Reason.INCOMPATIBLE_VERSION, "richiede >=9.0.0, questa è la 0.1.0"), null));
        assertTrue(versione.startsWith("bloccato: non compatibile") && versione.contains(">=9.0.0"), versione);
        assertTrue(PluginManagerDialog.state(new PluginManagerDialog.Row(plugin(Status.LOADED, Reason.ID_CONFLICT,
                "incluso1"), null)).contains("incluso1"));
        for (Reason r : Reason.values()) {
            assertFalse(PluginManagerDialog.reason(r).startsWith("tools."), "testo mancante per " + r);
        }
    }
}
