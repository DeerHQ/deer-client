package deer.client.app;

import deer.client.core.JsonFileStore;
import deer.client.history.SecretStatements;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le versioni locali del testo degli editor, in un file a parte e con le
 * password riconosciute mascherate. Ogni operazione si mette in coda sul
 * thread del disco: chi chiama non aspetta e lo stato ha un solo padrone
 * per volta.
 */
public final class TextVersions {
    /** Giorni di conservazione, se l'utente non li cambia. */
    static final int DEFAULT_DAYS = 30;
    /** Milioni di caratteri in tutto, se l'utente non li cambia. */
    static final int DEFAULT_MEGABYTES = 20;

    private static final Logger LOG = LoggerFactory.getLogger(TextVersions.class);

    /**
     * Una versione.
     *
     * @param editor l'identificativo dell'editor
     * @param title il titolo della scheda
     * @param connectionId la connessione di allora, o vuoto
     * @param schema lo schema scelto, o vuoto
     * @param at quando è stata salvata
     * @param text il testo, con le password riconosciute mascherate
     */
    public record Version(String editor, String title, String connectionId, String schema, Instant at,
            String text) {}

    /** I limiti e le esclusioni scelti dall'utente. */
    public record Options(int days, int megabytes, Set<String> excludedEditors,
            Set<String> excludedConnections) {}

    /** Il contenuto del file: le versioni dalla più recente. */
    public record Document(int days, int megabytes, List<String> excludedEditors, List<String> excludedConnections,
            List<Version> versions) {}

    private final JsonFileStore<Document> file;
    private final Executor disk;
    private final BooleanSupplier writes;
    private final List<Version> versions = new ArrayList<>();
    private final Set<String> excludedEditors = new HashSet<>();
    private final Set<String> excludedConnections = new HashSet<>();
    private int days = DEFAULT_DAYS;
    private int megabytes = DEFAULT_MEGABYTES;
    private CompletableFuture<?> queue;

    /**
     * @param path il file delle versioni
     * @param disk dove si legge e si scrive
     * @param writes vero se questa copia dell'app può scrivere i file della sessione
     */
    public TextVersions(Path path, Executor disk, BooleanSupplier writes) {
        this.file = new JsonFileStore<>(path, Document.class);
        this.disk = disk;
        this.writes = writes;
        queue = CompletableFuture.runAsync(this::load, disk);
    }

    private synchronized <T> CompletableFuture<T> next(Supplier<T> work) {
        CompletableFuture<T> result = queue.handle((a, b) -> null).thenApplyAsync(ignored -> work.get(), disk);
        queue = result;
        return result;
    }

    private void load() {
        try {
            file.read().ifPresent(d -> {
                days = d.days() > 0 ? d.days() : DEFAULT_DAYS;
                megabytes = d.megabytes() > 0 ? d.megabytes() : DEFAULT_MEGABYTES;
                if (d.excludedEditors() != null) {
                    excludedEditors.addAll(d.excludedEditors());
                }
                if (d.excludedConnections() != null) {
                    excludedConnections.addAll(d.excludedConnections());
                }
                if (d.versions() != null) {
                    d.versions().stream().filter(v -> v != null && v.text() != null && v.at() != null)
                            .forEach(versions::add);
                }
            });
        } catch (IOException | RuntimeException e) {
            LOG.warn("Versioni non lette: {}", e.getMessage());
        }
    }

    /** Salva una versione, se è diversa dall'ultima dello stesso editor e non è esclusa. */
    public CompletableFuture<Void> add(Version version) {
        return next(() -> {
            if (version.text().isBlank() || excludedEditors.contains(version.editor())
                    || excludedConnections.contains(version.connectionId())) {
                return null;
            }
            String text = SecretStatements.mask(version.text());
            boolean same = versions.stream().filter(v -> v.editor().equals(version.editor())).findFirst()
                    .map(v -> v.text().equals(text)).orElse(false);
            if (!same) {
                versions.add(0, new Version(version.editor(), version.title(), version.connectionId(),
                        version.schema(), version.at(), text));
                trim();
                save();
            }
            return null;
        });
    }

    /**
     * Le versioni dalla più recente.
     *
     * @param editor solo quelle di questo editor, o null per tutte
     * @param query testo da cercare, senza distinguere le maiuscole; vuoto per non filtrare
     */
    public CompletableFuture<List<Version>> find(String editor, String query) {
        String wanted = query.toLowerCase(Locale.ROOT);
        return next(() -> versions.stream()
                .filter(v -> editor == null || v.editor().equals(editor))
                .filter(v -> wanted.isEmpty() || v.text().toLowerCase(Locale.ROOT).contains(wanted))
                .toList());
    }

    /** I limiti e le esclusioni di adesso. */
    public CompletableFuture<Options> options() {
        return next(() -> new Options(days, megabytes, Set.copyOf(excludedEditors),
                Set.copyOf(excludedConnections)));
    }

    /** Cambia i limiti e toglie subito le versioni che non ci stanno più. */
    public CompletableFuture<Void> limits(int newDays, int newMegabytes) {
        return next(() -> {
            days = Math.max(1, newDays);
            megabytes = Math.max(1, newMegabytes);
            trim();
            save();
            return null;
        });
    }

    /** Esclude (o riammette) un editor; escluderlo cancella le sue versioni. */
    public CompletableFuture<Void> excludeEditor(String editor, boolean excluded) {
        return next(() -> {
            if (excluded) {
                excludedEditors.add(editor);
                versions.removeIf(v -> v.editor().equals(editor));
            } else {
                excludedEditors.remove(editor);
            }
            save();
            return null;
        });
    }

    /** Esclude (o riammette) una connessione; escluderla cancella le sue versioni. */
    public CompletableFuture<Void> excludeConnection(String connection, boolean excluded) {
        return next(() -> {
            if (excluded) {
                excludedConnections.add(connection);
                versions.removeIf(v -> v.connectionId().equals(connection));
            } else {
                excludedConnections.remove(connection);
            }
            save();
            return null;
        });
    }

    /** Cancella tutte le versioni; restano limiti ed esclusioni. */
    public CompletableFuture<Void> clear() {
        return next(() -> {
            versions.clear();
            save();
            return null;
        });
    }

    /** Toglie le scadute e, oltre lo spazio, le più vecchie. */
    private void trim() {
        Instant oldest = Instant.now().minus(Duration.ofDays(days));
        versions.removeIf(v -> v.at().isBefore(oldest));
        long room = megabytes * 1_000_000L;
        int kept = 0;
        for (Version v : versions) {
            room -= v.text().length();
            if (room < 0) {
                break;
            }
            kept++;
        }
        versions.subList(kept, versions.size()).clear();
    }

    private void save() {
        if (!writes.getAsBoolean()) {
            return;
        }
        try {
            file.write(new Document(days, megabytes, List.copyOf(excludedEditors),
                    List.copyOf(excludedConnections), versions));
        } catch (IOException | RuntimeException e) {
            LOG.warn("Versioni non salvate: {}", e.getMessage());
        }
    }
}
