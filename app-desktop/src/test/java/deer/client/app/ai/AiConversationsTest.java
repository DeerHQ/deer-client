package deer.client.app.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.ai.ChatConversation;
import deer.client.ai.ChatMessage;
import deer.client.app.save.FileFermo;
import deer.client.app.save.WriteBehind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Queue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le conversazioni salvate, con i file nella coda delle scritture. */
class AiConversationsTest {
    @TempDir
    Path data;
    private Path dir;
    private final WriteBehind writes = new WriteBehind();
    /** Ciò che aspetta il thread dell'interfaccia: qui lo esegue il test. */
    private final Queue<Runnable> ui = new ArrayDeque<>();
    private boolean saving = true;
    private AiConversations chats;

    @BeforeEach
    void open() {
        dir = data.resolve("ai-chats");
        chats = another();
    }

    private AiConversations another() {
        return new AiConversations(dir, writes, () -> saving, r -> {
            synchronized (ui) {
                ui.add(r);
            }
        });
    }

    /** Aspetta i file, poi fa ciò che è arrivato per l'interfaccia. */
    private void settle() throws Exception {
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        long end = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        // Il future di una lettura finisce appena dopo il suo turno nella coda.
        while (ui.isEmpty() && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        synchronized (ui) {
            while (!ui.isEmpty()) {
                ui.poll().run();
            }
        }
    }

    private static ChatConversation said(String text) {
        ChatConversation c = new ChatConversation();
        c.add(ChatMessage.user(text));
        return c;
    }

    private ChatConversation opened(AiConversations in, String id) throws Exception {
        var opened = in.open(id);
        if (!opened.isDone()) {
            settle();
        }
        return opened.join();
    }

    private void saved(String id, String text) throws Exception {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(id + ".json"), said(text).toJson());
    }

    @Test
    void laConversazioneSiLeggeFuoriEArrivaSulThreadDellInterfaccia() throws Exception {
        saved("uno", "ciao");
        Path file = dir.resolve("uno.json");
        try (FileFermo fermo = new FileFermo(writes, file)) {
            var first = chats.open("uno");
            assertFalse(first.isDone(), "chi apre non aspetta il file");
            assertTrue(chats.loaded("uno").isEmpty());
            assertSame(first, chats.open("uno"), "due richieste insieme sono una lettura sola");
            fermo.sblocca();
            settle();
            assertTrue(first.join().toJson().contains("ciao"));
        }
        assertSame(chats.loaded("uno").orElseThrow(), chats.open("uno").join());
    }

    @Test
    void unFileIllegibileOAssenteEUnaConversazioneNuova() throws Exception {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("rotta.json"), "{ non è json");
        assertTrue(opened(chats, "rotta").isEmpty());
        assertTrue(opened(chats, "assente").isEmpty());
        assertTrue(opened(chats, null).isEmpty(), "senza connessione");
    }

    @Test
    void senzaSalvarleIFileNonSiLeggonoENonSiScrivono() throws Exception {
        saved("uno", "ciao");
        saving = false;
        ChatConversation c = chats.open("uno").join();
        assertTrue(c.isEmpty(), "quella sul disco non si legge");
        c.add(ChatMessage.user("nuova"));
        chats.save("uno");
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        assertFalse(Files.readString(dir.resolve("uno.json")).contains("nuova"));
    }

    @Test
    void siSalvaComEraQuandoSiEChiestoELUltimaVince() throws Exception {
        ChatConversation c = opened(chats, "uno");
        Path file = dir.resolve("uno.json");
        try (FileFermo fermo = new FileFermo(writes, file)) {
            c.add(ChatMessage.user("prima"));
            chats.save("uno");
            c.add(ChatMessage.user("seconda"));
            chats.save("uno");
            c.add(ChatMessage.user("non salvata"));
            fermo.sblocca();
            assertTrue(writes.drain(Duration.ofSeconds(30)));
        }
        String written = Files.readString(file);
        assertTrue(written.indexOf("prima") >= 0 && written.indexOf("prima") < written.indexOf("seconda"), written);
        assertFalse(written.contains("non salvata"), "si scrive com'era alla richiesta");
        assertEquals(2, opened(another(), "uno").messages().size());
    }

    @Test
    void unaConversazioneSvuotataNonLasciaIlFile() throws Exception {
        saved("uno", "ciao");
        ChatConversation c = opened(chats, "uno");
        c.clear();
        chats.save("uno");
        assertTrue(writes.drain(Duration.ofSeconds(30)));
        assertFalse(Files.exists(dir.resolve("uno.json")));
    }

    @Test
    void cancellarleVinceSuUnaScritturaInAttesa() throws Exception {
        saved("chiusa", "di un'altra volta");
        ChatConversation c = opened(chats, "uno");
        c.add(ChatMessage.user("ciao"));
        try (FileFermo fermo = new FileFermo(writes, dir.resolve("uno.json"))) {
            chats.save("uno");
            var deleted = chats.deleteSaved();
            assertFalse(deleted.isDone(), "un file è ancora fermo");
            fermo.sblocca();
            deleted.join();
        }
        assertFalse(Files.exists(dir.resolve("uno.json")), "la scrittura in attesa non la rimette");
        assertFalse(Files.exists(dir.resolve("chiusa.json")), "si cancellano anche quelle non aperte");
        assertFalse(chats.loaded("uno").orElseThrow().isEmpty(), "in memoria resta");
    }

    @Test
    void unaConversazioneSalvataDopoLaCancellazioneResta() throws Exception {
        saved("uno", "vecchia");
        ChatConversation c = opened(chats, "uno");
        try (FileFermo fermo = new FileFermo(writes, dir)) {
            // L'elenco della cartella arriva dopo che la conversazione è stata salvata di nuovo.
            var deleted = chats.deleteSaved();
            c.add(ChatMessage.user("nuova"));
            chats.save("uno");
            long end = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (!written(dir.resolve("uno.json")).contains("nuova")) {
                assertTrue(System.nanoTime() < end, "la nuova non si scrive");
                Thread.sleep(5);
            }
            fermo.sblocca();
            deleted.join();
        }
        assertTrue(Files.readString(dir.resolve("uno.json")).contains("nuova"));
    }

    /** Il testo del file, vuoto se non c'è: la cancellazione può passare in mezzo. */
    private static String written(Path file) throws IOException {
        try {
            return Files.readString(file);
        } catch (NoSuchFileException e) {
            return "";
        }
    }

    @Test
    void unFileCheNonSiCancellaLoDice() throws Exception {
        // Una cartella piena con quel nome: non si può cancellare come un file.
        Files.createDirectories(dir.resolve("uno.json"));
        Files.writeString(dir.resolve("uno.json").resolve("dentro"), "");
        saved("due", "ciao");
        var deleted = chats.deleteSaved().handle((r, e) -> e);
        assertTrue(deleted.join() != null, "l'errore non arriva a chi ha chiesto");
        assertFalse(Files.exists(dir.resolve("due.json")), "le altre si cancellano lo stesso");
    }
}
