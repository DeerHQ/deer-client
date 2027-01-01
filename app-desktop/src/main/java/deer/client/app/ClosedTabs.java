package deer.client.app;

import deer.client.core.JsonFileStore;
import deer.client.history.SecretStatements;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gli editor chiusi da poco, per «Riapri la scheda chiusa», anche dopo un
 * riavvio. Stanno in un file a parte e non nella sessione: un workspace si
 * può condividere, un testo scartato no. Sul disco le password riconosciute
 * nelle istruzioni sono mascherate. I metodi pubblici si chiamano da un
 * thread qualunque e non aspettano il disco.
 */
public final class ClosedTabs {
    /** Quante schede si ricordano. */
    static final int MAX_TABS = 20;
    /** Quanti caratteri in tutto: oltre, escono le più vecchie. */
    static final int MAX_CHARS = 5_000_000;

    private static final Logger LOG = LoggerFactory.getLogger(ClosedTabs.class);

    /**
     * Una scheda chiusa.
     *
     * @param editor com'era, come nella sessione
     * @param caret dov'era il cursore
     */
    public record Closed(WorkspaceState.Editor editor, int caret) {}

    /** Il contenuto del file, dalla chiusa per ultima. */
    public record Document(List<Closed> tabs) {}

    private final JsonFileStore<Document> file;
    private final Executor disk;
    private final BooleanSupplier writes;
    private final Deque<Closed> tabs = new ArrayDeque<>();
    /** Le scritture una per volta: l'ultima porta lo stato più recente. */
    private final Object writing = new Object();
    /** Il file si riscrive solo dopo averlo letto: prima si perderebbero le schede di ieri. */
    private final CompletableFuture<Void> loaded;
    /** Vero se «Dimentica» è arrivato prima della lettura del file. */
    private boolean forgotten;

    /**
     * @param disk dove si legge e si scrive il file
     * @param writes vero se questa copia dell'app può scrivere i file della sessione
     */
    public ClosedTabs(Path file, Executor disk, BooleanSupplier writes) {
        this.file = new JsonFileStore<>(file, Document.class);
        this.disk = disk;
        this.writes = writes;
        loaded = CompletableFuture.runAsync(this::load, disk);
    }

    private void load() {
        try {
            List<Closed> read = file.read().map(Document::tabs).orElse(List.of());
            synchronized (this) {
                if (!forgotten && read != null) {
                    read.stream().filter(c -> c != null && c.editor() != null).forEach(tabs::addLast);
                    trim();
                }
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("Schede chiuse non lette: {}", e.getMessage());
        }
    }

    /** Ricorda una scheda; una vuota e senza file non serve. */
    public void add(WorkspaceState.Editor editor, int caret) {
        if (editor.text().isBlank() && (editor.file() == null || editor.file().isBlank())
                || editor.text().length() > MAX_CHARS) {
            return;
        }
        synchronized (this) {
            tabs.addFirst(new Closed(editor, Math.max(0, caret)));
            trim();
        }
        save();
    }

    /** L'ultima chiusa, che esce dall'elenco. */
    public Optional<Closed> takeLast() {
        Closed last;
        synchronized (this) {
            last = tabs.pollFirst();
        }
        if (last != null) {
            save();
        }
        return Optional.ofNullable(last);
    }

    /** Dimentica tutte le schede chiuse e cancella il file. */
    public void forget() {
        synchronized (this) {
            forgotten = true;
            tabs.clear();
        }
        save();
    }

    synchronized int size() {
        return tabs.size();
    }

    private void trim() {
        long chars = 0;
        int kept = 0;
        for (Closed c : tabs) {
            chars += c.editor().text().length();
            if (kept == MAX_TABS || chars > MAX_CHARS) {
                break;
            }
            kept++;
        }
        while (tabs.size() > kept) {
            tabs.removeLast();
        }
    }

    private void save() {
        if (!writes.getAsBoolean()) {
            return;
        }
        loaded.thenRunAsync(() -> {
            synchronized (writing) {
                List<Closed> now;
                synchronized (this) {
                    now = new ArrayList<>(tabs);
                }
                try {
                    if (now.isEmpty()) {
                        Files.deleteIfExists(file.file());
                    } else {
                        file.write(new Document(now.stream().map(ClosedTabs::masked).toList()));
                    }
                } catch (IOException | RuntimeException e) {
                    LOG.warn("Schede chiuse non salvate: {}", e.getMessage());
                }
            }
        }, disk);
    }

    private static Closed masked(Closed c) {
        WorkspaceState.Editor e = c.editor();
        String text = SecretStatements.mask(e.text());
        return text.equals(e.text()) ? c : new Closed(new WorkspaceState.Editor(e.title(), e.connectionId(), text,
                e.file(), e.result(), e.unsaved(), e.fileStamp(), e.editorZoom(), e.resultsZoom(),
                e.resultsDivider(),
                e.id(), e.schema()), c.caret());
    }
}
