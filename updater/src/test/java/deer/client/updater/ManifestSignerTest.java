package deer.client.updater;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManifestSignerTest {
    @TempDir
    Path dir;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(Map<String, String> env, String... args) {
        return ManifestSigner.run(args, env, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    private Path manifest() throws Exception {
        return Files.writeString(dir.resolve("manifest.json"), """
                {"releases":[{"version":"0.2.0","date":"2027-01-15","notes":"","packages":[
                  {"platform":"linux-x64","url":"https://example.invalid/deer-client-0.2.0-linux-x64.deb",
                   "size":10,"sha256":"%s"}]}]}""".formatted("ab".repeat(32)));
    }

    @Test
    void laFirmaConLaChiaveInUnFileSiVerificaConLaPubblica() throws Exception {
        KeyPair keys = TestFeed.keys();
        Path key = Files.writeString(dir.resolve("privata.pem"), TestFeed.privatePem(keys));
        Path pub = Files.writeString(dir.resolve("pubblica.pem"), TestFeed.publicPem(keys));
        Path manifest = manifest();
        assertEquals(0, run(Map.of(), manifest.toString(), "--key", key.toString(), "--verify-with", pub.toString()),
                err.toString(StandardCharsets.UTF_8));
        byte[] sig = Files.readAllBytes(dir.resolve("manifest.json.sig"));
        ManifestSignature.verify(Files.readAllBytes(manifest), sig, keys.getPublic());
        assertFalse(out.toString(StandardCharsets.UTF_8).contains("PRIVATE"), "la chiave non si stampa");
    }

    @Test
    void laChiaveSiPuoDareNellAmbiente() throws Exception {
        KeyPair keys = TestFeed.keys();
        Path manifest = manifest();
        assertEquals(0, run(Map.of(ManifestSigner.KEY_ENV, TestFeed.privatePem(keys)), manifest.toString()));
        ManifestSignature.verify(Files.readAllBytes(manifest), Files.readAllBytes(dir.resolve("manifest.json.sig")),
                keys.getPublic());
        assertThrows(UpdateException.class, () -> ManifestSignature.verify(Files.readAllBytes(manifest),
                Files.readAllBytes(dir.resolve("manifest.json.sig")), TestFeed.keys().getPublic()));
    }

    @Test
    void senzaChiaveNonSiFirma() throws Exception {
        assertEquals(2, run(Map.of(), manifest().toString()));
        assertFalse(Files.exists(dir.resolve("manifest.json.sig")));
    }

    @Test
    void unManifestoNonValidoNonSiFirma() throws Exception {
        Path bad = Files.writeString(dir.resolve("manifest.json"), """
                {"releases":[{"version":"0.2.0","packages":[
                  {"platform":"linux-x64","url":"http://example.invalid/a.deb","size":10,"sha256":"%s"}]}]}"""
                .formatted("ab".repeat(32)));
        assertEquals(1, run(Map.of(ManifestSigner.KEY_ENV, TestFeed.privatePem(TestFeed.keys())), bad.toString()));
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("https"));
        assertFalse(Files.exists(dir.resolve("manifest.json.sig")));
    }
}
