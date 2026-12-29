package deer.client.app.notebook;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import javafx.scene.control.Tab;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/** Nuovo notebook e apertura da file, per il menu File e la pagina iniziale. */
public final class Notebooks {
    private Notebooks() {}

    /**
     * Un notebook nuovo, con una cella di testo e una cella SQL sulla
     * connessione data (se c'è), da salvare.
     */
    public static NotebookTab create(AppContext app, ConnectionProfile profile, Consumer<Path> onSaved) {
        Notebook.ConnectionRef ref = profile == null ? null : new Notebook.ConnectionRef(profile.id(),
                profile.name());
        Notebook nb = new Notebook(Notebook.FORMAT, "", Notebook.Settings.DEFAULT, List.of(
                new Notebook.Cell("intro", Notebook.Kind.MARKDOWN, null, null, I18n.t("notebook.newText"), null,
                        null),
                new Notebook.Cell("q1", Notebook.Kind.SQL, "q1", ref, "", null, null)));
        NotebookTab tab = new NotebookTab(app, NotebookFile.normalize(nb), null, profile, onSaved);
        tab.markSaved();
        return tab;
    }

    /** Chiede un file {@code .deernb} da aprire. */
    public static Optional<Path> choose(Window owner) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("notebook.open"));
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter(I18n.t("notebook.fileType"),
                "*." + NotebookFile.EXTENSION), new FileChooser.ExtensionFilter("*", "*.*"));
        File f = FileDialogs.open(FileDialogs.Kind.SCRIPT, chooser, owner);
        return Optional.ofNullable(f).map(File::toPath);
    }

    /**
     * Il notebook, letto da {@code file} con {@link NotebookFile#open}, in una
     * scheda. Non esegue niente: mostra i risultati salvati.
     */
    public static NotebookTab open(AppContext app, NotebookFile.Stored stored, Path file,
            ConnectionProfile profile, Consumer<Path> onSaved) {
        NotebookTab tab = new NotebookTab(app, stored.notebook(), file.toAbsolutePath().normalize(), profile, onSaved);
        tab.readAs(stored.stamp());
        return tab;
    }

    /** La scheda che ha già aperto il file, se c'è. */
    public static Optional<NotebookTab> find(List<Tab> tabs, Path file) {
        Path target = file.toAbsolutePath().normalize();
        return tabs.stream().filter(NotebookTab.class::isInstance).map(NotebookTab.class::cast)
                .filter(t -> t.destination() != null && t.destination().toAbsolutePath().normalize().equals(target))
                .findFirst();
    }
}
