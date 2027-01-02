package deer.client.app;

import deer.client.app.WorkspaceState.ObjectTab;
import deer.client.app.WorkspaceState.OtherTab;
import deer.client.app.notebook.Notebook;
import deer.client.app.notebook.NotebookFile;
import deer.client.app.notebook.NotebookTab;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.app.objects.TabOfObject;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import deer.client.app.ui.EmptyState;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.control.Tab;

/**
 * Le schede della sessione che non sono editor SQL: notebook e oggetti del
 * database. Come gli editor tornano subito con titolo e posto, e
 * il loro contenuto nasce quando la scheda si sceglie: il file di un notebook
 * si legge allora, fuori dal thread JavaFX, e un oggetto aspetta anche che la
 * sua connessione sia aperta, così riaprire l'app non chiede password.
 */
final class SessionTabs {
    /** La posizione che la scheda aveva nella sessione: lega ciò che di lei sta in {@code Groups}. */
    static final String POSITION = "deer.savedPosition";

    private SessionTabs() {}

    /** Una scheda in attesa: resta il suo stato salvato finché non serve. */
    abstract static sealed class Waiting extends Tab {
        final MainWindow window;

        Waiting(MainWindow window) {
            this.window = window;
        }

        /** Costruisce la scheda, o dice che cosa manca, se è quella scelta. */
        final void shown() {
            if (getTabPane() != null && isSelected()) {
                build();
            }
        }

        abstract void build();

        abstract OtherTab saved(int position, boolean selected);
    }

    /** Un notebook in attesa. */
    static final class WaitingNotebook extends Waiting {
        private final WorkspaceState.NotebookTab saved;
        private final Path file;
        private final List<Consumer<NotebookTab>> then = new ArrayList<>();
        private CompletableFuture<NotebookFile.Stored> reading;

        WaitingNotebook(MainWindow window, WorkspaceState.NotebookTab saved) {
            super(window);
            this.saved = saved;
            this.file = saved.file() == null || saved.file().isBlank() ? null : Path.of(saved.file());
            String title = file != null ? file.getFileName().toString() : saved.content().title().isBlank()
                    ? I18n.t("notebook.untitled") : saved.content().title();
            setText(title + (saved.unsaved() ? " •" : ""));
            setGraphic(Icons.get(Icon.RECORD));
            setOnCloseRequest(e -> {
                if (saved.unsaved() && !mayDiscard()) {
                    e.consume();
                }
            });
        }

        @Override
        void build() {
            if (reading != null) {
                return;
            }
            reading = read();
            Fx.onWhileAlive(reading, this, WaitingNotebook::built, WaitingNotebook::failed);
        }

        /** Prepara i notebook modificati per la domanda collettiva, senza scegliere la scheda. */
        boolean prepareToClose() {
            if (!saved.unsaved()) {
                return true;
            }
            CompletableFuture<NotebookFile.Stored> pending = reading == null ? read() : reading;
            String title = I18n.t("notebook.close.title");
            if (!PatientWait.until(window.stage(), pending, title, I18n.t("main.opening", getText()))) {
                return false;
            }
            try {
                built(pending.join());
                return true;
            } catch (CompletionException e) {
                Fx.error(title, e);
                return false;
            }
        }

        /** Le celle della sessione con i risultati del file, o il file se non ha modifiche. */
        private CompletableFuture<NotebookFile.Stored> read() {
            Notebook content = saved.content();
            if (file == null) {
                return CompletableFuture.completedFuture(new NotebookFile.Stored(content, ""));
            }
            Path from = file;
            WriteBehind writes = window.app().writes();
            // In coda con le scritture: chi ha appena lasciato il workspace può avere il file ancora da scrivere.
            return FileTurns.read(writes, from, () -> {
                if (content == null) {
                    return NotebookFile.open(from);
                }
                // Le modifiche partono dal file di allora: se intanto è cambiato, salvarle chiede.
                String then = saved.fileStamp() == null ? "" : saved.fileStamp();
                try {
                    NotebookFile.Stored now = NotebookFile.open(from);
                    return new NotebookFile.Stored(content.withResultsOf(now.notebook()),
                            then.isEmpty() ? now.stamp() : then);
                } catch (IOException e) {
                    // Il file non c'è più o non si legge: le modifiche ci sono comunque.
                    return new NotebookFile.Stored(content, then);
                }
            });
        }

        private void built(NotebookFile.Stored stored) {
            reading = null;
            if (getTabPane() == null) {
                return;
            }
            NotebookTab tab = tab(stored);
            window.replaceTab(this, tab);
            then.forEach(t -> t.accept(tab));
        }

        private NotebookTab tab(NotebookFile.Stored stored) {
            NotebookTab tab = new NotebookTab(window.app(), stored.notebook(), file, null, window::rememberRecent);
            tab.readAs(stored.stamp());
            if (saved.unsaved()) {
                tab.changed();
            }
            return tab;
        }

        private void failed(Throwable error) {
            reading = null;
            then.clear();
            String text = Fx.unwrap(error) instanceof NoSuchFileException ? I18n.t("main.recentMissing", file)
                    : file + "\n" + Fx.message(error);
            setContent(new EmptyState(Icon.INFO, I18n.t("reopen.notebookFailed"), text)
                    .action(I18n.t("reopen.retry"), Icon.REFRESH, this::shown));
        }

        /** La stessa domanda del notebook aperto, che può anche salvarlo. */
        private boolean mayDiscard() {
            CompletableFuture<NotebookFile.Stored> read = read();
            return PatientWait.until(window.stage(), read, I18n.t("notebook.close.title"),
                    I18n.t("main.opening", getText())) && tab(read.join()).canClose();
        }

        @Override
        OtherTab saved(int position, boolean selected) {
            return new OtherTab(position, selected, saved, null);
        }
    }

    /** La scheda di un oggetto in attesa. */
    static final class WaitingObject extends Waiting implements TabOfObject {
        private final ObjectTab saved;
        private final ConnectionProfile profile;
        private final MetaNode node;
        private final Consumer<String> sessionsListener = this::connectionChanged;

        WaitingObject(MainWindow window, ObjectTab saved, ConnectionProfile profile) {
            super(window);
            this.saved = saved;
            this.profile = profile;
            this.node = new MetaNode(MetaKind.valueOf(saved.kind()), saved.name(), saved.catalog(), saved.schema(),
                    saved.table(), null, "", false);
            setText(node.name());
            setGraphic(Icons.get(Icons.forKind(node.kind())));
            // Ascolta finché sta tra le schede: l'elenco vive quanto l'app.
            tabPaneProperty().addListener((o, a, b) -> {
                SessionManager sessions = window.app().sessions();
                sessions.removeListener(sessionsListener);
                if (b != null) {
                    sessions.addListener(sessionsListener);
                }
            });
        }

        String key() {
            return ObjectEditorTab.key(profile, node);
        }

        /** La connessione della tabella, anche se è ancora chiusa: vale per i comandi del menu. */
        @Override
        public ConnectionProfile profile() {
            return profile;
        }

        @Override
        public MetaNode node() {
            return node;
        }

        private void connectionChanged(String profileId) {
            if (profileId.equals(profile.id())) {
                shown();
            }
        }

        @Override
        void build() {
            if (window.app().sessions().isOpen(profile.id())) {
                window.replaceTab(this, window.objectTab(profile, node, page(saved.page())));
            } else if (getContent() == null) {
                setContent(new EmptyState(Icon.DATABASE, I18n.t("reopen.connectionClosed", profile.name()),
                        I18n.t("reopen.connectionHint")).action(I18n.t("menu.connect"), null, this::connect));
            }
        }

        /** Aperta la connessione, la scheda si costruisce dal suo avviso ({@link #connectionChanged}). */
        private void connect() {
            Fx.on(window.app().sessions().connect(profile), s -> shown(), e -> Fx.error(I18n.t("menu.connect"), e));
        }

        @Override
        OtherTab saved(int position, boolean selected) {
            return new OtherTab(position, selected, null, saved);
        }
    }

    /**
     * Mette tra gli editor le altre schede della sessione, ognuna al suo posto.
     * Una scheda che non può tornare, per esempio di una connessione tolta, si
     * salta senza fermare le altre.
     *
     * @param tabs gli editor, nell'ordine; alla fine tutte le schede
     * @return la scheda da scegliere; {@code null} se non ce ne sono
     */
    static Tab merge(MainWindow window, WorkspaceState state, List<Tab> tabs) {
        Tab chosen = tabs.isEmpty() ? null : tabs.get(Math.clamp(state.selected(), 0, tabs.size() - 1));
        if (state.others() == null) {
            return chosen;
        }
        List<OtherTab> others = state.others().stream().filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(OtherTab::position)).toList();
        int skipped = 0;
        for (OtherTab other : others) {
            Optional<Waiting> tab = waiting(window, other);
            if (tab.isEmpty()) {
                skipped++;
                continue;
            }
            tab.get().getProperties().put(POSITION, other.position());
            tabs.add(Math.clamp(other.position() - skipped, 0, tabs.size()), tab.get());
            if (other.selected() || chosen == null) {
                chosen = tab.get();
            }
        }
        return chosen;
    }

    private static Optional<Waiting> waiting(MainWindow window, OtherTab other) {
        try {
            WorkspaceState.NotebookTab notebook = other.notebook();
            if (notebook != null) {
                boolean empty = notebook.content() == null && (notebook.file() == null || notebook.file().isBlank());
                return empty ? Optional.empty() : Optional.of(new WaitingNotebook(window, notebook));
            }
            ObjectTab object = other.object();
            return object == null || object.connectionId() == null ? Optional.empty()
                    : window.app().connections().byId(object.connectionId())
                            .map(p -> new WaitingObject(window, object, p));
        } catch (IllegalArgumentException | NullPointerException e) {
            // Un percorso di un altro sistema, o un tipo di oggetto che questa versione non conosce.
            return Optional.empty();
        }
    }

    /** Vero se la sessione riporta la scheda con tutte le sue modifiche: chiuderla cambiando workspace non chiede. */
    static boolean keepsAll(Tab tab) {
        return tab instanceof Waiting || tab instanceof NotebookTab;
    }

    /** Lo stato da salvare di una scheda; vuoto se la sessione non la conserva. */
    static Optional<OtherTab> saved(Tab tab, int position, boolean selected) {
        return switch (tab) {
            case Waiting w -> Optional.of(w.saved(position, selected));
            case NotebookTab n -> {
                Path file = n.destination();
                Notebook content = file == null || n.isDirty() ? n.notebook().withoutResults() : null;
                yield Optional.of(new OtherTab(position, selected, new WorkspaceState.NotebookTab(
                        file == null ? "" : file.toString(), content, n.isDirty(), n.fileStamp()), null));
            }
            case ObjectEditorTab o -> {
                MetaNode node = o.node();
                yield Optional.of(new OtherTab(position, selected, null, new ObjectTab(o.profile().id(),
                        node.kind().name(), node.name(), node.catalog(), node.schema(),
                        // La tabella di un trigger sta nel dettaglio, che non si salva.
                        node.table() != null ? node.table() : node.triggerTable(),
                        o.page().name())));
            }
            default -> Optional.empty();
        };
    }

    /**
     * La scheda in attesa da mettere al posto di quella di un oggetto quando la sua connessione è stata
     * modificata: aspetta la connessione nuova, con gli stessi oggetto e pagina. Vuoto se la
     * connessione apre lo stesso database con lo stesso nome, o se la scheda ha modifiche non salvate:
     * quelle restano da leggere, e {@link SessionManager#connect} rifiuta di salvarle altrove.
     */
    static Optional<Waiting> renewed(MainWindow window, Tab tab) {
        if (!(tab instanceof TabOfObject o) || tab instanceof ObjectEditorTab e && e.hasUnsavedChanges()) {
            return Optional.empty();
        }
        return window.app().connections().byId(o.profile().id())
                .filter(now -> !now.opensLike(o.profile()) || !now.name().equals(o.profile().name()))
                .flatMap(now -> saved(tab, 0, false)).flatMap(state -> waiting(window, state));
    }

    /** La chiave dell'oggetto di una scheda, aperta o in attesa ({@link ObjectEditorTab#key()}). */
    static Optional<String> objectKey(Tab tab) {
        return switch (tab) {
            case ObjectEditorTab o -> Optional.of(o.key());
            case WaitingObject w -> Optional.of(w.key());
            default -> Optional.empty();
        };
    }

    /**
     * Sceglie il notebook in attesa con quel file, se c'è.
     *
     * @param then riceve la scheda quando è costruita; non si chiama se il file non si apre
     */
    static boolean select(List<Tab> tabs, Path file, Consumer<NotebookTab> then) {
        Path target = file.toAbsolutePath().normalize();
        for (Tab t : tabs) {
            if (t instanceof WaitingNotebook w && w.file != null
                    && w.file.toAbsolutePath().normalize().equals(target)) {
                w.then.add(then);
                w.getTabPane().getSelectionModel().select(w);
                Platform.runLater(w::shown);
                return true;
            }
        }
        return false;
    }

    private static ObjectEditorTab.Page page(String name) {
        try {
            return ObjectEditorTab.Page.valueOf(name);
        } catch (IllegalArgumentException | NullPointerException e) {
            return ObjectEditorTab.Page.PROPERTIES;
        }
    }
}
