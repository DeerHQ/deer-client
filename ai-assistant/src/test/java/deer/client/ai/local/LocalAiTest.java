package deer.client.ai.local;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalAiTest {
    @TempDir
    Path dir;
    private HttpServer http;
    private final Map<String, byte[]> files = new ConcurrentHashMap<>();
    private final AtomicInteger requests = new AtomicInteger();

    @BeforeEach
    void serve() throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        http.createContext("/", ex -> {
            requests.incrementAndGet();
            byte[] body = files.get(ex.getRequestURI().getPath());
            if (body == null) {
                ex.sendResponseHeaders(404, -1);
            } else {
                ex.sendResponseHeaders(200, body.length);
                try (OutputStream out = ex.getResponseBody()) {
                    out.write(body);
                }
            }
            ex.close();
        });
        http.start();
    }

    @AfterEach
    void stop() {
        http.stop(0);
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + http.getAddress().getPort() + path);
    }

    private static String sha(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    private LocalModel model(byte[] a, byte[] b) throws Exception {
        files.put("/m.part1", a);
        files.put("/m.part2", b);
        byte[] whole = new byte[a.length + b.length];
        System.arraycopy(a, 0, whole, 0, a.length);
        System.arraycopy(b, 0, whole, a.length, b.length);
        return new LocalModel("prova-1", whole.length, sha(whole), List.of(
                new LocalModel.Part(uri("/m.part1"), a.length, sha(a)),
                new LocalModel.Part(uri("/m.part2"), b.length, sha(b))), "Apache-2.0", uri("/"));
    }

    private Path fakeServer() throws IOException {
        Path exe = dir.resolve("bin").resolve("llama-server");
        Files.createDirectories(exe.getParent());
        return Files.exists(exe) ? exe : Files.writeString(exe, "finto");
    }

    private LlamaEngine.Build zipEngine() throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buf)) {
            zip.putNextEntry(new ZipEntry("llama-b1/"));
            zip.putNextEntry(new ZipEntry("llama-b1/llama-server.exe"));
            zip.write("motore finto".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        byte[] archive = buf.toByteArray();
        files.put("/engine.zip", archive);
        return new LlamaEngine.Build("windows-x64", uri("/engine.zip"), archive.length, sha(archive));
    }

    @Test
    void ilSistemaSiChiamaComeNegliArchiviDiLlamaCpp() {
        assertEquals("macos-arm64", LlamaEngine.platform("Mac OS X", "aarch64"));
        assertEquals("linux-x64", LlamaEngine.platform("Linux", "amd64"));
        assertEquals("windows-x64", LlamaEngine.platform("Windows 11", "amd64"));
        assertEquals("windows-arm64", LlamaEngine.platform("Windows 11", "aarch64"));
        assertTrue(LlamaEngine.forPlatform("macos-arm64").isPresent());
        assertTrue(LlamaEngine.forPlatform(LlamaEngine.platform("Mac OS X", "x86_64")).isEmpty(),
                "llama.cpp non pubblica il motore per i Mac Intel");
    }

    @Test
    void ilModelloDiDeerClientHaPartiSottoIDueGigaDiGitHub() {
        LocalModel m = LocalModel.DEER_AI_SQL_1;
        assertEquals("deer-ai-sql-1", m.id());
        assertEquals(2, m.parts().size());
        assertTrue(m.parts().stream().allMatch(p -> p.size() < 2L * 1024 * 1024 * 1024));
        assertTrue(m.parts().stream().allMatch(p -> p.uri().toString().startsWith(
                "https://github.com/DeerHQ/deer-ai-models/releases/download/deer-ai-sql-1/")));
    }

    @Test
    void scaricaMotoreEParti_LeUnisceEControllaLeImpronte() throws Exception {
        byte[] a = "GGUF prima parte ".repeat(5000).getBytes(StandardCharsets.UTF_8);
        byte[] b = "seconda parte".repeat(3000).getBytes(StandardCharsets.UTF_8);
        LocalModel m = model(a, b);
        LlamaEngine.Build engine = zipEngine();
        LocalAi local = new LocalAi(dir, null, m, Optional.of(engine), Optional.empty());
        LocalAi.Status before = local.status();
        assertFalse(before.ready());
        assertEquals(m.size() + engine.size(), before.missingBytes());
        long[] last = new long[2];
        local.install((step, done, total) -> {
            last[0] = done;
            last[1] = total;
        }, () -> false);
        assertEquals(last[1], last[0], "l'avanzamento arriva in fondo");
        LocalAi.Status after = local.status();
        assertTrue(after.ready());
        assertEquals(0, after.missingBytes());
        byte[] whole = Files.readAllBytes(local.modelFile());
        assertEquals(m.size(), whole.length);
        assertEquals(m.sha256(), sha(whole));
        assertTrue(local.executable().orElseThrow().endsWith("llama-server.exe"));
        try (var s = Files.list(local.modelFile().getParent())) {
            assertTrue(s.noneMatch(p -> p.toString().endsWith(".part")), "niente file a metà");
        }
        int before2 = requests.get();
        local.install((step, done, total) -> {}, () -> false);
        assertEquals(before2, requests.get(), "quello che c'è non si scarica di nuovo");
        local.remove();
        assertFalse(local.status().modelReady());
        assertFalse(local.status().engineReady());
    }

    @Test
    void unServerIndicatoCheNonCeNonFaScaricareIlMotore() throws Exception {
        LocalModel m = model("aaaa".getBytes(StandardCharsets.UTF_8), "bbbb".getBytes(StandardCharsets.UTF_8));
        LocalAi local = new LocalAi(dir, null, m, Optional.of(zipEngine()), Optional.of(dir.resolve("non-ce")));
        LocalAi.Status s = local.status();
        assertFalse(s.engineReady());
        assertEquals(m.size(), s.missingBytes(), "il motore indicato non si scarica");
        IOException e = assertThrows(IOException.class, () -> local.install((st, d, t) -> {}, () -> false));
        assertTrue(e.getMessage().contains("non trovato"), e.getMessage());
        assertEquals(0, requests.get(), "nessun download");
    }

    @Test
    void unaParteConUnAltraImprontaSiScarta() throws Exception {
        byte[] a = "aaaa".repeat(1000).getBytes(StandardCharsets.UTF_8);
        byte[] b = "bbbb".repeat(1000).getBytes(StandardCharsets.UTF_8);
        LocalModel m = model(a, b);
        files.put("/m.part2", "cccc".repeat(1000).getBytes(StandardCharsets.UTF_8));
        LocalAi local = new LocalAi(dir, null, m, Optional.empty(), Optional.of(fakeServer()));
        IOException e = assertThrows(IOException.class, () -> local.install((s, d, t) -> {}, () -> false));
        assertTrue(e.getMessage().contains("SHA-256"), e.getMessage());
        assertFalse(Files.exists(local.modelFile()));
        assertFalse(local.status().modelReady());
        try (var s = Files.list(local.modelFile().getParent())) {
            assertEquals(List.of(), s.toList(), "niente resta sul disco");
        }
    }

    @Test
    void unaParteTroncataSiScarta() throws Exception {
        byte[] a = "aaaa".repeat(1000).getBytes(StandardCharsets.UTF_8);
        byte[] b = "bbbb".repeat(1000).getBytes(StandardCharsets.UTF_8);
        LocalModel m = model(a, b);
        files.put("/m.part1", java.util.Arrays.copyOf(a, 100));
        LocalAi local = new LocalAi(dir, null, m, Optional.empty(), Optional.of(fakeServer()));
        IOException e = assertThrows(IOException.class, () -> local.install((s, d, t) -> {}, () -> false));
        assertTrue(e.getMessage().contains("a metà"), e.getMessage());
        assertFalse(Files.exists(local.modelFile()));
    }

    @Test
    void annullareFermaIlDownloadSenzaLasciareFile() throws Exception {
        LocalModel m = model("x".repeat(3_000_000).getBytes(StandardCharsets.UTF_8), "y".getBytes(StandardCharsets.UTF_8));
        LocalAi local = new LocalAi(dir, null, m, Optional.empty(), Optional.of(fakeServer()));
        assertThrows(CancellationException.class, () -> local.install((s, d, t) -> {}, () -> true));
        assertFalse(Files.exists(local.modelFile()));
        try (var s = Files.list(local.modelFile().getParent())) {
            assertEquals(List.of(), s.toList());
        }
    }

    @Test
    void unoZipConPercorsiFuoriDallaCartellaSiRifiuta() throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buf)) {
            zip.putNextEntry(new ZipEntry("../fuori.txt"));
            zip.write(1);
            zip.closeEntry();
        }
        Path archive = dir.resolve("a.zip");
        Files.write(archive, buf.toByteArray());
        Path into = Files.createDirectories(dir.resolve("dentro"));
        assertThrows(IOException.class, () -> LocalAi.unzip(archive, into));
        assertFalse(Files.exists(dir.resolve("fuori.txt")));
    }

    @Test
    void unModelloCambiatoSulDiscoNonSiAvvia() throws Exception {
        byte[] a = "aaaa".repeat(1000).getBytes(StandardCharsets.UTF_8);
        byte[] b = "bbbb".repeat(1000).getBytes(StandardCharsets.UTF_8);
        LocalModel m = model(a, b);
        Path exe = Files.writeString(dir.resolve("llama-server"), "finto");
        LocalAi local = new LocalAi(dir.resolve("ai"), null, m, Optional.empty(), Optional.of(exe));
        local.install((s, d, t) -> {}, () -> false);
        byte[] changed = Files.readAllBytes(local.modelFile());
        changed[10] ^= 1;
        Files.write(local.modelFile(), changed);
        // Un'altra applicazione aperta: l'impronta si ricontrolla prima di avviare.
        LocalAi again = new LocalAi(dir.resolve("ai"), null, m, Optional.empty(), Optional.of(exe));
        IOException e = assertThrows(IOException.class, again::start);
        assertTrue(e.getMessage().contains("cambiato"), e.getMessage());
        assertFalse(again.status().modelReady(), "va scaricato di nuovo");
        assertArrayEquals(changed, Files.readAllBytes(again.modelFile()));
    }

    /** Accendere tiene il lucchetto anche per minuti, finché il server risponde. */
    @Test
    void loStatoRispondeAncheMentreIlServerSiAccende() throws Exception {
        LocalModel m = model("aaaa".getBytes(StandardCharsets.UTF_8), "bbbb".getBytes(StandardCharsets.UTF_8));
        LocalAi local = new LocalAi(dir, null, m, Optional.of(zipEngine()), Optional.empty());
        assertTrue(local.known().isEmpty(), "nessuno ha ancora guardato");
        synchronized (local) {
            LocalAi.Status seen = CompletableFuture.supplyAsync(local::status).get(30, TimeUnit.SECONDS);
            assertFalse(seen.ready());
            assertEquals(Optional.of(seen), local.known());
        }
        local.install((s, d, t) -> {}, () -> false);
        assertTrue(local.known().orElseThrow().ready(), "un download aggiorna ciò che si sa");
        local.remove();
        assertFalse(local.known().orElseThrow().modelReady(), "una cancellazione aggiorna ciò che si sa");
    }
}
