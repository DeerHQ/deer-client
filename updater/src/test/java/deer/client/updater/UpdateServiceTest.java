package deer.client.updater;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UpdateServiceTest {
    @TempDir
    Path dir;

    /** Un orologio che si sposta a mano. */
    static final class MovableClock extends Clock {
        Instant now = Instant.parse("2027-01-10T09:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void ilControlloAutomaticoParteAlPiuUnaVoltaAlGiorno() throws Exception {
        try (TestFeed feed = TestFeed.start(dir)) {
            KeyPair keys = TestFeed.keys();
            byte[] manifest = "{\"releases\":[]}".getBytes(StandardCharsets.UTF_8);
            feed.files.put("/manifest.json", manifest);
            feed.files.put("/manifest.json.sig",
                    ManifestSignature.sign(manifest, keys.getPrivate()).getBytes(StandardCharsets.US_ASCII));
            UpdateConfig config = UpdateConfig.of(feed.url("/manifest.json"), TestFeed.publicPem(keys), "0.1.0");
            MovableClock clock = new MovableClock();
            UpdateService service = new UpdateService(new Updater(config, Optional.of(PlatformId.LINUX_X64),
                    PackageKind.INSTALLER, dir.resolve("updates"), () -> TestFeed.client(dir)),
                    dir.resolve("config"), clock);

            assertTrue(service.autoCheckEnabled(), "con un feed il controllo automatico è acceso");
            assertInstanceOf(CheckResult.UpToDate.class, service.checkAutomatically().orElseThrow());
            assertEquals(2, feed.requests.get(), "manifesto e firma");

            clock.now = clock.now.plus(Duration.ofHours(23));
            assertEquals(Optional.empty(), service.checkAutomatically());
            assertEquals(2, feed.requests.get(), "nessuna richiesta prima di un giorno");

            clock.now = clock.now.plus(Duration.ofHours(1));
            assertTrue(service.checkAutomatically().isPresent());
            assertEquals(4, feed.requests.get());

            // Il controllo a mano parte sempre e sposta in avanti il prossimo automatico.
            clock.now = clock.now.plus(Duration.ofHours(12));
            service.checkNow();
            assertEquals(6, feed.requests.get());
            clock.now = clock.now.plus(Duration.ofHours(13));
            assertEquals(Optional.empty(), service.checkAutomatically());

            service.setAutoCheck(false);
            clock.now = clock.now.plus(Duration.ofDays(3));
            assertFalse(service.autoCheckEnabled());
            assertEquals(Optional.empty(), service.checkAutomatically());
            assertEquals(6, feed.requests.get(), "spento dall'utente, non parte");
        }
    }

    @Test
    void unOrologioSpostatoIndietroNonBloccaIControlli() throws Exception {
        MovableClock clock = new MovableClock();
        UpdateConfig config = UpdateConfig.of("https://127.0.0.1:1/manifest.json",
                TestFeed.publicPem(TestFeed.keys()), "0.1.0");
        UpdateService service = new UpdateService(new Updater(config, Optional.of(PlatformId.LINUX_X64),
                PackageKind.INSTALLER, dir.resolve("updates"), () -> TestFeed.client(dir)), dir.resolve("config"),
                clock);
        new deer.client.core.JsonFileStore<>(dir.resolve("config").resolve("updates.json"), UpdatePreferences.class)
                .write(new UpdatePreferences(null, clock.now.plus(Duration.ofDays(30))));
        assertTrue(service.automaticCheckDue());
    }
}
