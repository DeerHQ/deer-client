package deer.client.app.save;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Letture e modifiche chieste a un file, una alla volta e in ordine. */
class FileTurnsTest {
    private static final Path FILE = Path.of("turni.json");
    private final WriteBehind writes = new WriteBehind();

    @Test
    void conUnFileFermoIPassiAspettanoInOrdineENessunoSiPerde() throws Exception {
        List<String> content = new ArrayList<>();
        try (FileFermo fermo = new FileFermo(writes, FILE)) {
            var first = FileTurns.submit(writes, FILE, () -> content.add("uno"));
            var read = FileTurns.submit(writes, FILE, () -> List.copyOf(content));
            var second = FileTurns.submit(writes, FILE, () -> content.add("due"));
            assertFalse(first.isDone() || read.isDone() || second.isDone(), "chi chiede non aspetta il file");
            fermo.sblocca();
            assertTrue(writes.drain(Duration.ofSeconds(30)));
            assertEquals(List.of("uno"), read.join());
            assertEquals(List.of("uno", "due"), content);
        }
    }

    @Test
    void unaRichiestaNuovaNonScavalcaUnPassoChiestoPrima() throws Exception {
        List<String> content = new ArrayList<>();
        try (FileFermo stuck = new FileFermo(writes, FILE)) {
            writes.save(FILE, new StringBuilder("due"), text -> content.add(text.toString()));
            var read = FileTurns.submit(writes, FILE, () -> content.getLast());
            // La stessa mano chiede ancora, come il salvataggio automatico: il passo non la aspetta.
            var last = writes.save(FILE, new StringBuilder("tre"), text -> content.add(text.toString()));
            stuck.sblocca();
            assertEquals("due", read.get(30, TimeUnit.SECONDS));
            last.get(30, TimeUnit.SECONDS);
        }
        assertEquals(List.of("due", "tre"), content);
    }

    @Test
    void unErroreArrivaAChiHaChiestoEIPassiDopoSiEseguono() {
        IOException broken = new IOException("disco pieno");
        var failed = FileTurns.submit(writes, FILE, () -> {
            throw broken;
        });
        assertSame(broken, assertThrows(CompletionException.class, failed::join).getCause());
        assertEquals("ancora", FileTurns.submit(writes, FILE, () -> "ancora").join());
    }

    @Test
    void unTestoInAttesaEUnPassoSulloStessoFileNonSiTolgono() throws Exception {
        for (boolean textFirst : new boolean[] {true, false}) {
            List<String> content = java.util.Collections.synchronizedList(new ArrayList<>());
            try (FileFermo fermo = new FileFermo(writes, FILE)) {
                java.util.concurrent.CompletableFuture<?> text = null;
                if (textFirst) {
                    text = writes.save(FILE, "testo", content::add);
                }
                var step = FileTurns.submit(writes, FILE, () -> content.add("passo"));
                if (!textFirst) {
                    text = writes.save(FILE, "testo", content::add);
                }
                assertEquals("testo", writes.pending(FILE, String.class).orElseThrow());
                fermo.sblocca();
                assertTrue(writes.drain(Duration.ofSeconds(30)));
                assertFalse(text.isCancelled() || step.isCancelled());
                assertEquals(textFirst ? List.of("testo", "passo") : List.of("passo", "testo"), content);
            }
        }
    }

    @Test
    void ilSalvataggioAutomaticoPrimaDiUnPassoNonSiToglie() throws Exception {
        List<String> content = new ArrayList<>();
        try (FileFermo stuck = new FileFermo(writes, FILE)) {
            Object tab = new Object();
            var saved = writes.submit(FILE, "nuovo", content::add, tab, true, (old, next) -> next);
            var read = FileTurns.submit(writes, FILE, () -> List.copyOf(content));
            writes.cancelAutomatic(FILE, tab);
            assertFalse(saved.isCancelled());
            stuck.sblocca();
            assertEquals(List.of("nuovo"), read.get(30, TimeUnit.SECONDS));
        }
    }
}
