package deer.client.updater;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UpdaterTest {
    @TempDir
    Path dir;

    private TestFeed feed;
    private KeyPair keys;
    private final byte[] pkg = "il pacchetto della versione 0.2.0".repeat(5000).getBytes(StandardCharsets.UTF_8);

    @BeforeEach
    void start() throws Exception {
        feed = TestFeed.start(dir);
        keys = TestFeed.keys();
    }

    @AfterEach
    void stop() {
        feed.close();
    }

    private String release(String version, String platform, String url, long size, String sha) {
        return """
                {"version":"%s","date":"2027-01-15","notes":"Novità","packages":[
                  {"platform":"%s","url":"%s","size":%d,"sha256":"%s"}]}"""
                .formatted(version, platform, url, size, sha);
    }

    /** Pubblica un manifesto con queste versioni, firmato con {@code signer}. */
    private void publish(KeyPair signer, String... releases) throws Exception {
        byte[] manifest = ("{\"releases\":[" + String.join(",", releases) + "]}").getBytes(StandardCharsets.UTF_8);
        feed.files.put("/manifest.json", manifest);
        feed.files.put("/manifest.json.sig",
                ManifestSignature.sign(manifest, signer.getPrivate()).getBytes(StandardCharsets.US_ASCII));
    }

    private String validRelease() throws Exception {
        feed.files.put("/deer-client-0.2.0-linux-x64.deb", pkg);
        return release("0.2.0", "linux-x64", feed.url("/deer-client-0.2.0-linux-x64.deb"), pkg.length,
                TestFeed.sha256(pkg));
    }

    private UpdateConfig config() {
        return UpdateConfig.of(feed.url("/manifest.json"), TestFeed.publicPem(keys), "0.1.0");
    }

    private Updater updater(UpdateConfig config, PackageKind preferred) {
        return new Updater(config, Optional.of(PlatformId.LINUX_X64), preferred, dir.resolve("updates"),
                () -> TestFeed.client(dir));
    }

    private Updater updater() {
        return updater(config(), PackageKind.INSTALLER);
    }

    private Update available(Updater u) throws Exception {
        return assertInstanceOf(CheckResult.Available.class, u.check()).update();
    }

    private List<Path> downloads() throws Exception {
        Path d = dir.resolve("updates");
        if (!Files.isDirectory(d)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(d)) {
            return s.toList();
        }
    }

    @Test
    void unAggiornamentoValidoSiTrovaSiScaricaESiVerifica() throws Exception {
        publish(keys, validRelease());
        Updater u = updater();
        Update update = available(u);
        assertEquals("0.2.0", update.version().toString());
        assertEquals("0.1.0", update.current().toString());
        assertEquals(LocalDate.of(2027, 1, 15), update.date());
        assertEquals("Novità", update.notes());
        assertEquals(PackageKind.INSTALLER, update.kind());
        assertEquals(pkg.length, update.entry().size());
        List<Long> progress = new ArrayList<>();
        Path file = u.download(update, progress::add);
        assertArrayEquals(pkg, Files.readAllBytes(file));
        assertEquals(dir.resolve("updates").resolve("deer-client-0.2.0-linux-x64.deb"), file);
        assertEquals((long) pkg.length, progress.getLast());
        assertEquals(List.of(file), downloads(), "nessun file .part resta nella cartella");
        Updater.verifyFile(file, update.entry());
    }

    @Test
    void laVersionePiuNuovaConUnPacchettoPerLaPiattaformaVince() throws Exception {
        String other = release("0.3.0", "windows-x64", feed.url("/deer-client-0.3.0-windows-x64.msi"), 10,
                "0".repeat(64));
        publish(keys, validRelease(), other);
        assertEquals("0.2.0", available(updater()).version().toString());
    }

    /** Pubblica un manifesto firmato con una scadenza. */
    private void publishExpiring(java.time.Instant expires, String... releases) throws Exception {
        byte[] manifest = ("{\"expires\":\"" + expires + "\",\"releases\":[" + String.join(",", releases) + "]}")
                .getBytes(StandardCharsets.UTF_8);
        feed.files.put("/manifest.json", manifest);
        feed.files.put("/manifest.json.sig",
                ManifestSignature.sign(manifest, keys.getPrivate()).getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    void unManifestoScadutoSiRifiutaAncheSeLaFirmaEValida() throws Exception {
        publishExpiring(java.time.Instant.now().minus(java.time.Duration.ofDays(1)), validRelease());
        UpdateException e = assertThrows(UpdateException.class, () -> updater().check());
        assertTrue(e.getMessage().contains("scaduto"), e.getMessage());

        publishExpiring(java.time.Instant.now().plus(java.time.Duration.ofDays(30)), validRelease());
        assertInstanceOf(CheckResult.Available.class, updater().check());
    }

    @Test
    void unaFirmaSbagliataSiRifiuta() throws Exception {
        publish(TestFeed.keys(), validRelease());
        UpdateException e = assertThrows(UpdateException.class, () -> updater().check());
        assertTrue(e.getMessage().contains("firma"), e.getMessage());
    }

    @Test
    void unManifestoModificatoDopoLaFirmaSiRifiuta() throws Exception {
        publish(keys, validRelease());
        String tampered = new String(feed.files.get("/manifest.json"), StandardCharsets.UTF_8)
                .replace("0.2.0", "0.2.1");
        feed.files.put("/manifest.json", tampered.getBytes(StandardCharsets.UTF_8));
        assertThrows(UpdateException.class, () -> updater().check());
    }

    @Test
    void unaFirmaIllegibileSiRifiuta() throws Exception {
        publish(keys, validRelease());
        feed.files.put("/manifest.json.sig", "non è base64!".getBytes(StandardCharsets.UTF_8));
        assertThrows(UpdateException.class, () -> updater().check());
    }

    @Test
    void unPacchettoManomessoSiRifiuta() throws Exception {
        publish(keys, validRelease());
        Updater u = updater();
        Update update = available(u);
        byte[] evil = pkg.clone();
        evil[evil.length / 2] ^= 1;
        feed.files.put("/deer-client-0.2.0-linux-x64.deb", evil);
        UpdateException e = assertThrows(UpdateException.class, () -> u.download(update, n -> {}));
        assertTrue(e.getMessage().contains("SHA-256"), e.getMessage());
        assertEquals(List.of(), downloads(), "il file manomesso non resta sul disco");
    }

    @Test
    void unPacchettoGiaScaricatoMaModificatoSiScaricaDiNuovo() throws Exception {
        publish(keys, validRelease());
        Updater u = updater();
        Update update = available(u);
        Path file = u.download(update, n -> {});
        Files.writeString(file, "modificato");
        assertThrows(UpdateException.class, () -> Updater.verifyFile(file, update.entry()));
        assertArrayEquals(pkg, Files.readAllBytes(u.download(update, n -> {})));
    }

    @Test
    void unaDimensioneSbagliataSiRifiuta() throws Exception {
        feed.files.put("/deer-client-0.2.0-linux-x64.deb", pkg);
        for (long size : List.of(pkg.length + 1L, pkg.length - 1L)) {
            publish(keys, release("0.2.0", "linux-x64", feed.url("/deer-client-0.2.0-linux-x64.deb"), size,
                    TestFeed.sha256(pkg)));
            Updater u = updater();
            Update update = available(u);
            UpdateException e = assertThrows(UpdateException.class, () -> u.download(update, n -> {}));
            assertTrue(e.getMessage().contains("dimensione"), e.getMessage());
            assertEquals(List.of(), downloads());
        }
    }

    @Test
    void unDowngradeSiRifiuta() throws Exception {
        feed.files.put("/deer-client-0.0.9-linux-x64.deb", pkg);
        publish(keys, release("0.0.9", "linux-x64", feed.url("/deer-client-0.0.9-linux-x64.deb"), pkg.length,
                TestFeed.sha256(pkg)), release("0.1.0", "linux-x64", feed.url("/deer-client-0.0.9-linux-x64.deb"),
                pkg.length, TestFeed.sha256(pkg)));
        Updater u = updater();
        assertInstanceOf(CheckResult.UpToDate.class, u.check());
        Update old = new Update(Version.parse("0.1.0"), Version.parse("0.0.9"), null, "", PlatformId.LINUX_X64,
                PackageKind.INSTALLER, new Manifest.PackageEntry("linux-x64",
                        feed.url("/deer-client-0.0.9-linux-x64.deb"), pkg.length, TestFeed.sha256(pkg)));
        int before = feed.requests.get();
        UpdateException e = assertThrows(UpdateException.class, () -> u.download(old, n -> {}));
        assertTrue(e.getMessage().contains("non è più nuova"), e.getMessage());
        assertEquals(before, feed.requests.get(), "il downgrade si rifiuta prima di scaricare");
    }

    @Test
    void unIndirizzoHttpSiRifiuta() throws Exception {
        String http = feed.url("/deer-client-0.2.0-linux-x64.deb").replace("https://", "http://");
        publish(keys, release("0.2.0", "linux-x64", http, pkg.length, TestFeed.sha256(pkg)));
        UpdateException e = assertThrows(UpdateException.class, () -> updater().check());
        assertTrue(e.getMessage().contains("https"), e.getMessage());
    }

    @Test
    void unFeedHttpSpegneGliAggiornamentiSenzaUsareLaRete() throws Exception {
        publish(keys, validRelease());
        UpdateConfig config = UpdateConfig.of(feed.url("/manifest.json").replace("https://", "http://"),
                TestFeed.publicPem(keys), "0.1.0");
        assertFalse(config.configured());
        assertInstanceOf(CheckResult.NotConfigured.class, updater(config, PackageKind.INSTALLER).check());
        assertEquals(0, feed.requests.get());
    }

    @Test
    void unPacchettoPerUnAltraPiattaformaSiRifiuta() throws Exception {
        for (String name : List.of("deer-client-0.2.0-windows-x64.msi", "deer-client-0.2.0-macos-aarch64.zip",
                "deer-client-0.2.0-linux-aarch64.deb")) {
            feed.files.put("/" + name, pkg);
            publish(keys, release("0.2.0", "linux-x64", feed.url("/" + name), pkg.length, TestFeed.sha256(pkg)));
            UpdateException e = assertThrows(UpdateException.class, () -> updater().check(), name);
            assertTrue(e.getMessage().contains("linux-x64"), e.getMessage());
        }
        Update foreign = new Update(Version.parse("0.1.0"), Version.parse("0.2.0"), null, "", PlatformId.WINDOWS_X64,
                PackageKind.INSTALLER, new Manifest.PackageEntry("windows-x64",
                        feed.url("/deer-client-0.2.0-windows-x64.msi"), pkg.length, TestFeed.sha256(pkg)));
        assertThrows(UpdateException.class, () -> updater().download(foreign, n -> {}));
        assertEquals(List.of(), downloads());
    }

    @Test
    void senzaPacchettoPerLaPiattaformaSiERestaAggiornati() throws Exception {
        publish(keys, release("0.2.0", "macos-aarch64", feed.url("/deer-client-0.2.0-macos-aarch64.dmg"),
                pkg.length, TestFeed.sha256(pkg)));
        assertInstanceOf(CheckResult.UpToDate.class, updater().check());
    }

    @Test
    void lAppPortatilePreferisceLArchivioPortatile() throws Exception {
        feed.files.put("/deer-client-0.2.0-linux-x64-portable.zip", pkg);
        publish(keys, """
                {"version":"0.2.0","date":"2027-01-15","notes":"","packages":[
                  {"platform":"linux-x64","url":"%s","size":%d,"sha256":"%s"},
                  {"platform":"linux-x64","url":"%s","size":%d,"sha256":"%s"}]}"""
                .formatted(feed.url("/deer-client-0.2.0-linux-x64.deb"), pkg.length, TestFeed.sha256(pkg),
                        feed.url("/deer-client-0.2.0-linux-x64-portable.zip"), pkg.length, TestFeed.sha256(pkg)));
        assertEquals(PackageKind.PORTABLE, available(updater(config(), PackageKind.PORTABLE)).kind());
        assertEquals(PackageKind.INSTALLER, available(updater(config(), PackageKind.INSTALLER)).kind());
    }

    @Test
    void senzaConfigurazioneNonSiUsaLaRete() throws Exception {
        publish(keys, validRelease());
        Supplier<HttpClient> forbidden = () -> fail("nessun client HTTP senza configurazione");
        for (UpdateConfig config : List.of(UpdateConfig.of("", "", "0.1.0"),
                UpdateConfig.of(feed.url("/manifest.json"), "", "0.1.0"),
                UpdateConfig.of("", TestFeed.publicPem(keys), "0.1.0"))) {
            Updater u = new Updater(config, Optional.of(PlatformId.LINUX_X64), PackageKind.INSTALLER,
                    dir.resolve("updates"), forbidden);
            assertInstanceOf(CheckResult.NotConfigured.class, u.check());
            UpdateService service = new UpdateService(u, dir.resolve("config"), java.time.Clock.systemUTC());
            assertFalse(service.autoCheckEnabled());
            assertEquals(Optional.empty(), service.checkAutomatically());
            assertInstanceOf(CheckResult.NotConfigured.class, service.checkNow());
            Update update = new Update(Version.parse("0.1.0"), Version.parse("0.2.0"), null, "",
                    PlatformId.LINUX_X64, PackageKind.INSTALLER, new Manifest.PackageEntry("linux-x64",
                            feed.url("/deer-client-0.2.0-linux-x64.deb"), pkg.length, TestFeed.sha256(pkg)));
            UpdateException e = assertThrows(UpdateException.class, () -> u.download(update, n -> {}));
            assertEquals(UpdateConfig.NOT_CONFIGURED, e.getMessage());
        }
        assertEquals(0, feed.requests.get());
        assertFalse(Files.exists(dir.resolve("updates")));
    }

    @Test
    void leRisorseSeguonoLeProprietaDellaBuild() {
        UpdateConfig config = UpdateConfig.fromResources();
        // Senza -PupdateFeed e -PupdatePublicKey gli aggiornamenti sono spenti; con entrambe, attivi.
        assertEquals(Boolean.getBoolean("deer.client.updateConfigured"), config.configured());
        assertFalse(config.currentVersion().isBlank());
    }
}
