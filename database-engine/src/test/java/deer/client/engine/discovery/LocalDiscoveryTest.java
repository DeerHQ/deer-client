package deer.client.engine.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class LocalDiscoveryTest {
    @TempDir
    Path dir;

    private final FakePlugin alfa = FakePlugin.server("alfa", 6000, "alfa", "fornitore/alfa-server");
    private final FakePlugin beta = FakePlugin.server("beta", 6100, "beta");
    private final FakePlugin file1 = FakePlugin.file("filea", "db", "filea");
    private final FakePlugin file2 = FakePlugin.file("fileb", "db", "mv.db");
    private final FakePlugin generic = new FakePlugin("generic", 0, List.of("jdbc:"), List.of(), List.of(),
            List.of(), List.of());
    private final List<DatabasePlugin> plugins = List.of(alfa, beta, file1, file2, generic);

    @Test
    void trovaLaPortaApertaSoloSuLoopbackENonQuellaChiusa() throws IOException {
        try (ServerSocket open = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            int port = open.getLocalPort();
            // La porta chiusa si sceglie con quella aperta già occupata: il sistema
            // può ridare subito una porta appena liberata, e le due coincidevano.
            int closed = closedPortOtherThan(port);
            FakePlugin aperto = FakePlugin.server("aperto", port);
            FakePlugin chiuso = FakePlugin.server("chiuso", closed);
            LocalDiscovery d = new LocalDiscovery(List.of(aperto, chiuso), Map.of(), Duration.ofMillis(500));
            List<Proposal> found = d.scanPorts();
            assertEquals(1, found.size(), found.toString());
            Proposal p = found.getFirst();
            assertEquals(port, p.port());
            assertEquals(List.of(aperto), p.candidates());
            assertEquals(Proposal.Origin.PORT, p.origin());
            assertTrue(p.host().equals("127.0.0.1") || p.host().equals("::1"));
        }
    }

    private static int closedPortOtherThan(int taken) throws IOException {
        for (int attempt = 0; attempt < 20; attempt++) {
            int candidate;
            try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                candidate = s.getLocalPort();
            }
            if (candidate != taken) {
                return candidate;
            }
        }
        throw new IOException("nessuna porta libera diversa da " + taken);
    }

    @Test
    void lePorteDaProvareSonoLUnioneDiQuelleDeiPlugin() {
        assertEquals(List.of(6000, 6100), new LocalDiscovery(plugins, Map.of(), Duration.ofMillis(1)).ports());
    }

    @Test
    void senzaDockerNelPathNonSiEsegueNulla() throws IOException {
        LocalDiscovery d = new LocalDiscovery(plugins, Map.of("PATH", dir.toString()), Duration.ofMillis(1));
        assertFalse(d.dockerAvailable());
        assertEquals(List.of(), d.scanDocker());
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void iContainerSiRiconosconoDallImmagineEDallaPortaPubblicata() throws IOException {
        Path bin = Files.createDirectory(dir.resolve("bin"));
        Path docker = bin.resolve("docker");
        Files.writeString(docker, """
                #!/bin/sh
                [ "$1" = "ps" ] || exit 3
                echo '{"Image":"registro.esempio.test:5000/fornitore/alfa-server:16.2","Names":"ordini-db","Ports":"0.0.0.0:16000->6000/tcp, :::16000->6000/tcp, 0.0.0.0:9000->9000/tcp"}'
                echo '{"Image":"altro/web:1","Names":"web","Ports":"0.0.0.0:8080->80/tcp"}'
                echo '{"Image":"beta","Names":"senza-porte","Ports":""}'
                echo 'non json'
                """);
        Files.setPosixFilePermissions(docker, PosixFilePermissions.fromString("rwx------"));
        LocalDiscovery d = new LocalDiscovery(plugins,
                Map.of("PATH", bin + File.pathSeparator + "/percorso/che/non/esiste"), Duration.ofMillis(1));
        assertTrue(d.dockerAvailable());
        List<Proposal> found = d.scanDocker();
        assertEquals(1, found.size(), found.toString());
        Proposal p = found.getFirst();
        assertEquals("ordini-db", p.name());
        assertEquals(List.of(alfa), p.candidates());
        assertEquals("localhost", p.host());
        assertEquals(16000, p.port());
        assertEquals(Proposal.Origin.DOCKER, p.origin());
    }

    @Test
    void leImmaginiPerdonoRegistroTagEDigest() {
        assertEquals("fornitore/alfa-server", DockerImages.normalize("registro.esempio.test:5000/fornitore/alfa-server:1"));
        assertEquals("alfa", DockerImages.normalize("docker.io/library/alfa:16@sha256:abc"));
        assertEquals("alfa", DockerImages.normalize("localhost/alfa"));
        assertEquals("org/alfa", DockerImages.normalize("org/alfa:latest"));
        assertEquals(List.of(alfa), DockerImages.plugins(plugins, "altra-org/alfa:2"));
    }

    @Test
    void unaPortaGiaSpiegataDaUnContainerNonSiRipete() {
        Proposal porta = new Proposal("p", List.of(alfa), "127.0.0.1", 16000, "", "", "", Proposal.Origin.PORT, "",
                null);
        Proposal altra = new Proposal("q", List.of(beta), "127.0.0.1", 6100, "", "", "", Proposal.Origin.PORT, "",
                null);
        Proposal container = new Proposal("c", List.of(alfa), "localhost", 16000, "", "", "", Proposal.Origin.DOCKER,
                "", null);
        assertEquals(List.of(altra, container), LocalDiscovery.merge(List.of(porta, altra), List.of(container)));
    }

    @Test
    void iFileDiDatabaseSiTrovanoSenzaCartelleNascosteNeNodeModules() throws IOException {
        Files.writeString(dir.resolve("vendite.filea"), "");
        Files.writeString(dir.resolve("condiviso.db"), "");
        Files.writeString(dir.resolve("lungo.mv.db"), "");
        Files.writeString(dir.resolve("note.txt"), "");
        Files.createDirectories(dir.resolve(".nascosta"));
        Files.writeString(dir.resolve(".nascosta/x.db"), "");
        Files.createDirectories(dir.resolve("node_modules/pacchetto"));
        Files.writeString(dir.resolve("node_modules/pacchetto/y.db"), "");
        Path deep = Files.createDirectories(dir.resolve("a/b/c/d/e"));
        Files.writeString(deep.resolve("troppo-in-fondo.db"), "");
        List<Proposal> found = new LocalDiscovery(plugins, Map.of(), Duration.ofMillis(1)).scanFolder(dir);
        assertEquals(3, found.size(), found.toString());
        Proposal vendite = byName(found, "vendite");
        assertEquals(List.of(file1), vendite.candidates());
        assertEquals(Proposal.Origin.FILE, vendite.origin());
        assertEquals(dir.resolve("vendite.filea").toAbsolutePath().toString(), vendite.database());
        assertEquals(List.of(file1, file2), byName(found, "condiviso").candidates(), "ambiguo: sceglie l'utente");
        assertEquals(List.of(file2), byName(found, "lungo").candidates(), "vince l'estensione più lunga");
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void iCollegamentiSimboliciNonSiSeguono() throws IOException {
        Path fuori = Files.createDirectories(dir.resolve("fuori"));
        Files.writeString(fuori.resolve("z.db"), "");
        Path radice = Files.createDirectories(dir.resolve("radice"));
        Files.createSymbolicLink(radice.resolve("link"), fuori);
        Files.createSymbolicLink(radice.resolve("file.db"), fuori.resolve("z.db"));
        assertEquals(List.of(), new LocalDiscovery(plugins, Map.of(), Duration.ofMillis(1)).scanFolder(radice));
    }

    @Test
    void gliUrlDeiFileEnvDannoServerUtenteEPasswordSoloInMemoria() throws IOException {
        Path progetto = Files.createDirectories(dir.resolve("negozio"));
        Files.writeString(progetto.resolve(".env"), """
                # commento
                export DATABASE_URL="alfa://lettore:non%40reale@db.esempio.test:6001/ordini?sslmode=disable"
                REDIS_URL=redis://localhost:6379
                ALTRO_URL=alfa://${UTENTE}:${PASSWORD}@h/x
                JDBC_ARCHIVIO=jdbc:beta://[::1]:6100/archivio;user=storico;password=finta
                INDIRIZZO=alfa://h/db
                CACHE_DSN=beta+driver://h2.esempio.test/cache # commento in coda
                """);
        List<Proposal> found = new LocalDiscovery(plugins, Map.of(), Duration.ofMillis(1)).scanFolder(dir);
        assertEquals(3, found.size(), found.toString());
        Proposal a = found.stream().filter(p -> p.name().contains("DATABASE_URL")).findFirst().orElseThrow();
        assertEquals(List.of(alfa), a.candidates());
        assertEquals("db.esempio.test", a.host());
        assertEquals(6001, a.port());
        assertEquals("ordini", a.database());
        assertEquals("lettore", a.user());
        assertEquals("non@reale", a.password().reveal());
        assertEquals(Proposal.Origin.ENV, a.origin());
        assertFalse(a.toString().contains("reale"));
        Proposal j = found.stream().filter(p -> p.name().contains("JDBC_ARCHIVIO")).findFirst().orElseThrow();
        assertEquals(List.of(beta), j.candidates());
        assertEquals("::1", j.host());
        assertEquals(6100, j.port());
        assertEquals("archivio", j.database());
        assertEquals("storico", j.user());
        assertEquals("finta", j.password().reveal());
        assertEquals("", j.url(), "un URL con la password non si tiene");
        Proposal c = found.stream().filter(p -> p.name().contains("CACHE_DSN")).findFirst().orElseThrow();
        assertEquals("cache", c.database());
        assertNull(c.password());
        ConnectionProfile profile = a.toProfile(alfa);
        assertFalse(profile.savePassword());
        assertEquals("", profile.customUrl());
        assertEquals("ordini", profile.database());
    }

    @Test
    void ilFileComposeDaLePortePubblicateDeiServiziDiUnPluginEGliUrl() throws IOException {
        Files.writeString(dir.resolve("docker-compose.yml"), """
                version: "3.9"
                services:
                  db:
                    image: "registro.esempio.test/fornitore/alfa-server:16"   # commento
                    environment:
                      ALFA_USER: chiunque
                      ALFA_PASSWORD: finta
                    ports:
                      - "127.0.0.1:16000:6000"
                      - "9000:9000"
                  archivio:
                    image: beta:3
                    ports:
                      - target: 6100
                        published: "16100"
                        host_ip: 0.0.0.0
                  web:
                    image: altro/web
                    ports: ["8080:80"]
                    environment:
                      - DATABASE_URL=alfa://app@db:6000/app
                  cache:
                    image: alfa
                volumes:
                  dati: {}
                """);
        List<Proposal> found = new LocalDiscovery(plugins, Map.of(), Duration.ofMillis(1)).scanFolder(dir);
        assertEquals(3, found.size(), found.toString());
        Proposal db = byName(found, "db");
        assertEquals(List.of(alfa), db.candidates());
        assertEquals("127.0.0.1", db.host());
        assertEquals(16000, db.port());
        assertEquals("", db.user(), "i nomi delle variabili del motore non si interpretano");
        assertNull(db.password());
        Proposal archivio = byName(found, "archivio");
        assertEquals("localhost", archivio.host());
        assertEquals(16100, archivio.port());
        Proposal url = found.stream().filter(p -> p.name().contains("DATABASE_URL")).findFirst().orElseThrow();
        assertEquals("db", url.host());
        assertEquals(Proposal.Origin.COMPOSE, url.origin());
    }

    @Test
    void unFileSporcoNonFermaLaRicerca() throws IOException {
        Files.write(dir.resolve(".env"), new byte[] {0, 1, 2, (byte) 0xff, '=', '\n', '=', '='});
        Files.writeString(dir.resolve("compose.yaml"), "services:\n  - x\n   :::\n\tports: [\n");
        assertEquals(List.of(), new LocalDiscovery(plugins, Map.of(), Duration.ofMillis(1)).scanFolder(dir));
    }

    private static Proposal byName(List<Proposal> found, String name) {
        return found.stream().filter(p -> p.name().equals(name)).findFirst().orElseThrow(() ->
                new AssertionError(name + " in " + found));
    }
}
