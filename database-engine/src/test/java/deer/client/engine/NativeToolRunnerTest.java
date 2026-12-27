package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L'uscita degli strumenti nativi: UTF-8 e codifica del sistema, anche sulla stessa riga. */
class NativeToolRunnerTest {

    @Test
    void leggeConLeLettereGiusteCioCheLoStrumentoScriveNellaCodificaDelSistema(@TempDir Path dir) throws Exception {
        Charset system = Charset.forName(System.getProperty("native.encoding"));
        // Come psql su Windows: il suo messaggio nella codifica del sistema, quello del server in UTF-8.
        assertEquals(List.of("L'input è un file: già", "città"), run(dir,
                new byte[][] {"L'input è un file: ".getBytes(system), "già\r\ncittà\n".getBytes(StandardCharsets.UTF_8)},
                new NativeToolRunner()));
    }

    @Test
    void ognunoLeggeGiustoSuOgniSistema(@TempDir Path dir) throws Exception {
        Charset windows = Charset.forName("windows-1252");
        assertEquals(List.of("È già così: città", "però"), run(dir,
                new byte[][] {"È già così: ".getBytes(windows), "città\n".getBytes(StandardCharsets.UTF_8),
                        "però".getBytes(windows)},
                new NativeToolRunner(windows)));
        // Una codifica a due byte per carattere, come quella di Windows in giapponese.
        Charset japanese = Charset.forName("windows-31j");
        assertEquals(List.of("日本語 città"), run(dir,
                new byte[][] {"日本語 ".getBytes(japanese), "città".getBytes(StandardCharsets.UTF_8)},
                new NativeToolRunner(japanese)));
        // Dove il sistema è UTF-8 nulla cambia: un byte sbagliato resta segnalato.
        assertEquals(List.of("città \uFFFD."), run(dir,
                new byte[][] {"città ".getBytes(StandardCharsets.UTF_8), {(byte) 0xE8, '.'}},
                new NativeToolRunner(StandardCharsets.UTF_8)));
    }

    @Test
    void annullareFermaIlProcessoEDiceCheEAnnullato(@TempDir Path dir) throws Exception {
        Path source = Files.writeString(dir.resolve("Endless.java"), """
                class Endless {
                    public static void main(String[] args) throws Exception {
                        System.out.println(ProcessHandle.current().pid());
                        while (true) {
                            System.out.println("ancora");
                        }
                    }
                }
                """);
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        NativeCommand command = new NativeCommand(List.of(java.toString(), source.toString()), Map.of());
        NativeToolRunner runner = new NativeToolRunner();
        var pid = new java.util.concurrent.CompletableFuture<Long>();
        var run = runner.start(command, line -> {
            if (!pid.isDone()) {
                pid.complete(Long.parseLong(line));
            }
        });
        long process = pid.get(60, TimeUnit.SECONDS);
        runner.cancel();
        assertCancelled(run);
        assertFalse(ProcessHandle.of(process).map(ProcessHandle::isAlive).orElse(false), "processo ancora vivo");
        // Annullato prima di partire: il processo non parte.
        assertCancelled(runner.start(command, line -> { }));
    }

    private static void assertCancelled(java.util.concurrent.CompletableFuture<Integer> run) {
        var e = assertThrows(java.util.concurrent.ExecutionException.class,
                () -> run.get(30, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals("Annullato", e.getCause().getMessage());
    }

    /** Lancia un programma Java che scrive i byte dati e restituisce le righe lette. */
    private static List<String> run(Path dir, byte[][] chunks, NativeToolRunner runner) throws Exception {
        Path data = dir.resolve("uscita.bin");
        try (var out = Files.newOutputStream(data)) {
            for (byte[] chunk : chunks) {
                out.write(chunk);
            }
        }
        Path source = Files.writeString(dir.resolve("Emit.java"), """
                class Emit {
                    public static void main(String[] args) throws Exception {
                        java.nio.file.Files.copy(java.nio.file.Path.of(args[0]), System.out);
                        System.out.flush();
                    }
                }
                """);
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        List<String> lines = new ArrayList<>();
        NativeCommand command = new NativeCommand(List.of(java.toString(), source.toString(), data.toString()),
                Map.of());
        assertEquals(0, runner.start(command, lines::add).join(), String.join("\n", lines));
        return lines;
    }
}
