package deer.client.app.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

/** I modelli del comando della password: uno per gestore, con segnaposto e senza segreti. */
class ModelliPasswordTest {
    @Test
    void ogniGestoreHaUnModelloConISegnapostoDaSostituire() {
        List<PasswordPresets.Preset> all = PasswordPresets.all();
        assertEquals(List.of("1password", "vault", "aws", "azure", "gcp", "pass", "keychain"),
                all.stream().map(PasswordPresets.Preset::id).toList());
        assertEquals(all.size(), new HashSet<>(all.stream().map(PasswordPresets.Preset::name).toList()).size());
        for (PasswordPresets.Preset p : all) {
            assertTrue(PasswordPresets.Preset.hasPlaceholders(p.template()), p.id());
            assertFalse(p.template().contains("--password"), "il comando non porta mai una password");
        }
    }

    @Test
    void unComandoCompletoNonHaPiuSegnaposto() {
        assertFalse(PasswordPresets.Preset.hasPlaceholders("op read \"op://Prove/negozio/password\""));
        assertFalse(PasswordPresets.Preset.hasPlaceholders("echo a < b > c"));
        assertTrue(PasswordPresets.Preset.hasPlaceholders("vault kv get -field=password <secret/path>"));
        assertFalse(PasswordPresets.Preset.hasPlaceholders(null));
    }
}
