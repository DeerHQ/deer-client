package deer.client.app.ai;

import deer.client.ai.ChatConversation;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import deer.client.core.PrivateFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le conversazioni del pannello AI, una per connessione, in memoria. Se
 * l'utente lo sceglie nelle preferenze si salvano in {@code ai-chats/} nella
 * cartella dei dati, una per file, leggibili solo dal proprietario; le
 * immagini non si salvano. Il contesto di una connessione vale anche per le
 * richieste {@code -- @ai} dell'editor.
 *
 * <p>Si usa dal thread JavaFX, che non tocca i file: letture, scritture
 * e cancellazioni vanno nella coda di ogni file, nell'ordine in cui si chiedono.
 */
public final class AiConversations {
    private static final Logger LOG = LoggerFactory.getLogger(AiConversations.class);
    private static final Map<AppContext, AiConversations> ALL = new WeakHashMap<>();
    /** La chiave della conversazione senza connessione. */
    static final String NONE = "_";

    /**
     * Ciò che un file deve contenere; vuoto se il file non ci deve essere. Un
     * tipo solo: una cancellazione prende il posto di una scrittura in attesa, e
     * viceversa.
     */
    private record Saved(Optional<ChatConversation> conversation) {}

    private final Path directory;
    private final WriteBehind writes;
    private final BooleanSupplier saving;
    private final Executor ui;
    private final Map<String, ChatConversation> byConnection = new HashMap<>();
    private final Map<String, CompletableFuture<ChatConversation>> opening = new HashMap<>();
    /** Le conversazioni salvate dopo l'ultima «cancella»: non sono tra quelle da cancellare. */
    private final Set<Path> savedSince = new HashSet<>();

    /**
     * @param directory la cartella dei file
     * @param writes la coda delle scritture dell'applicazione
     * @param saving vero se l'utente vuole che le conversazioni si salvino
     * @param ui porta sul thread dell'interfaccia
     */
    AiConversations(Path directory, WriteBehind writes, BooleanSupplier saving, Executor ui) {
        this.directory = directory;
        this.writes = writes;
        this.saving = saving;
        this.ui = ui;
    }

    /** Le conversazioni dell'applicazione. */
    public static synchronized AiConversations of(AppContext app) {
        return ALL.computeIfAbsent(app, a -> new AiConversations(a.platform().directories().data().resolve("ai-chats"),
                a.writes(), () -> AiPrefs.chat(a).saveConversations(), Fx::later));
    }

    private static String key(String profileId) {
        return profileId == null || profileId.isBlank() ? NONE : profileId;
    }

    /** La conversazione di una connessione ({@code null} per nessuna), se è già in memoria. */
    public Optional<ChatConversation> loaded(String profileId) {
        return Optional.ofNullable(byConnection.get(key(profileId)));
    }

    /**
     * La conversazione di una connessione ({@code null} per nessuna). La prima
     * volta si legge dal disco in sottofondo; quando il future finisce, sul
     * thread dell'interfaccia, {@link #loaded} la dà. Un file illeggibile vale
     * come nessuna conversazione.
     */
    public CompletableFuture<ChatConversation> open(String profileId) {
        String key = key(profileId);
        ChatConversation known = byConnection.get(key);
        if (known != null) {
            return CompletableFuture.completedFuture(known);
        }
        CompletableFuture<ChatConversation> already = opening.get(key);
        if (already != null) {
            return already;
        }
        if (!saving.getAsBoolean()) {
            ChatConversation empty = new ChatConversation();
            byConnection.put(key, empty);
            return CompletableFuture.completedFuture(empty);
        }
        CompletableFuture<ChatConversation> opened = new CompletableFuture<>();
        opening.put(key, opened);
        Path file = file(key);
        Fx.on(ui, FileTurns.submit(writes, file, () -> read(file)), c -> arrived(key, c, opened), e -> {
            LOG.warn("Conversazione AI illeggibile ({}): {}", file.getFileName(), e.getMessage());
            arrived(key, new ChatConversation(), opened);
        });
        return opened;
    }

    private void arrived(String key, ChatConversation conversation, CompletableFuture<ChatConversation> opened) {
        opening.remove(key);
        byConnection.put(key, conversation);
        opened.complete(conversation);
    }

    private Path file(String key) {
        return directory.resolve(key.replaceAll("[^A-Za-z0-9._-]", "_") + ".json");
    }

    private static ChatConversation read(Path file) throws IOException {
        try {
            return ChatConversation.fromJson(Files.readString(file, StandardCharsets.UTF_8));
        } catch (NoSuchFileException e) {
            return new ChatConversation();
        }
    }

    /**
     * Salva in sottofondo la conversazione di una connessione com'è adesso, se
     * l'utente l'ha chiesto; se la conversazione è vuota ne toglie il file.
     */
    public void save(String profileId) {
        String key = key(profileId);
        ChatConversation c = byConnection.get(key);
        if (c == null || !saving.getAsBoolean()) {
            return;
        }
        boolean empty = c.isEmpty() && c.context().isEmpty();
        CompletableFuture<?> written;
        synchronized (this) {
            savedSince.add(file(key));
            written = put(file(key), new Saved(empty ? Optional.empty() : Optional.of(c.copy())));
        }
        written.whenComplete((r, e) -> {
            if (e != null) {
                LOG.warn("Conversazione AI non salvata: {}", Fx.message(e));
            }
        });
    }

    private CompletableFuture<?> put(Path file, Saved saved) {
        return writes.save(file, saved, s -> {
            if (s.conversation().isEmpty()) {
                return Files.deleteIfExists(file);
            }
            PrivateFiles.ensureDirectory(file.getParent());
            PrivateFiles.ensureFile(file);
            Files.writeString(file, s.conversation().get().toJson(), StandardCharsets.UTF_8);
            return true;
        });
    }

    /**
     * Cancella in sottofondo le conversazioni salvate su disco, comprese quelle
     * che si stanno ancora scrivendo; quelle in memoria restano. Una salvata
     * dopo questa chiamata non si cancella.
     *
     * @return finisce quando i file non ci sono più, con l'errore se uno non si cancella
     */
    public CompletableFuture<Void> deleteSaved() {
        List<CompletableFuture<?>> removed = new ArrayList<>();
        synchronized (this) {
            savedSince.clear();
            // Il loro file può non esserci ancora: nell'elenco della cartella non si vedrebbe.
            byConnection.keySet().forEach(key -> removed.add(put(file(key), new Saved(Optional.empty()))));
        }
        removed.add(FileTurns.submit(writes, directory, this::deleteListed).thenCompose(AiConversations::all));
        return all(removed);
    }

    private List<CompletableFuture<?>> deleteListed() throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<Path> found;
        try (var files = Files.list(directory)) {
            found = files.filter(p -> p.getFileName().toString().endsWith(".json")).toList();
        }
        synchronized (this) {
            return found.stream().filter(f -> !savedSince.contains(f))
                    .<CompletableFuture<?>>map(f -> put(f, new Saved(Optional.empty()))).toList();
        }
    }

    private static CompletableFuture<Void> all(List<CompletableFuture<?>> parts) {
        return CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new));
    }
}
