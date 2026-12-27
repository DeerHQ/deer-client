package deer.client.app.shell;

import deer.client.app.Fx;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * I nomi dei workspace in memoria: il menu li mostra subito e la cartella si
 * legge fuori dal thread JavaFX. Si legge all'avvio, dopo ogni
 * modifica e quando il menu si apre; se i nomi sono cambiati si avvisa chi li
 * mostra. Tranne {@link #load}, si usa dal thread dell'interfaccia.
 */
public final class WorkspaceNames {
    private final Supplier<List<String>> folder;
    private final Executor background;
    private final Executor ui;
    private volatile List<String> names = List.of();
    /** Letti almeno una volta. */
    private volatile boolean known;
    /** I workspace che si stanno eliminando: la cartella li può avere ancora. */
    private final Set<String> leaving = new HashSet<>();
    private Runnable listener = () -> { };
    private boolean reading;
    /** I nomi sono cambiati durante la lettura in corso: il suo esito è superato. */
    private boolean outdated;

    /**
     * @param folder legge i nomi dalla cartella
     * @param background chi legge
     */
    public WorkspaceNames(Supplier<List<String>> folder, Executor background) {
        this(folder, background, Fx::later);
    }

    /** Con chi porta sul thread dell'interfaccia: per le prove. */
    WorkspaceNames(Supplier<List<String>> folder, Executor background, Executor ui) {
        this.folder = folder;
        this.background = background;
        this.ui = ui;
    }

    /** Legge i nomi adesso, dal thread che prepara l'avvio. */
    public void load() {
        names = List.copyOf(folder.get());
        known = true;
    }

    /** Chi mostra i nomi: si chiama quando cambiano. Se nessuno li ha ancora letti si leggono adesso. */
    public void onChange(Runnable changed) {
        listener = changed;
        if (!known) {
            refresh();
        }
    }

    /** I nomi, in ordine alfabetico, senza leggere il disco. */
    public List<String> all() {
        return names;
    }

    /** Vero se c'è un workspace con questo nome, senza badare alle maiuscole. */
    public boolean contains(String name) {
        return names.stream().anyMatch(n -> same(n, name));
    }

    /**
     * Rilegge la cartella. Una lettura alla volta: una cartella ferma non
     * accumula letture, e chi chiede durante una lettura ne ottiene una dopo.
     */
    public void refresh() {
        if (reading) {
            outdated = true;
            return;
        }
        reading = true;
        outdated = false;
        Fx.on(ui, CompletableFuture.supplyAsync(folder, background), read -> {
            reading = false;
            known = true;
            if (outdated) {
                refresh();
            } else {
                show(read);
            }
        }, e -> reading = false);
    }

    /** Il workspace è stato creato: il menu lo mostra senza aspettare la cartella. */
    public void added(String name) {
        leaving.remove(name);
        outdated = true;
        if (!contains(name)) {
            show(Stream.concat(names.stream(), Stream.of(name)).sorted(String.CASE_INSENSITIVE_ORDER).toList());
        }
    }

    /** Il workspace si sta eliminando: sparisce subito, fino a {@link #removed}. */
    public void removing(String name) {
        leaving.add(name);
        outdated = true;
        show(names);
    }

    /** L'eliminazione è finita, riuscita o no: decide la cartella. */
    public void removed(String name) {
        leaving.remove(name);
        refresh();
    }

    private void show(List<String> next) {
        List<String> shown = next.stream().filter(n -> !leaving.contains(n)).toList();
        if (!shown.equals(names)) {
            names = shown;
            listener.run();
        }
    }

    private static boolean same(String a, String b) {
        return a.strip().toLowerCase(Locale.ROOT).equals(b.strip().toLowerCase(Locale.ROOT));
    }
}
