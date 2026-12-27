package deer.client.app.notebook;

import deer.client.app.editor.SessioneLungaSmoke;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javafx.scene.control.Tab;

/**
 * Il notebook della prova {@code sessione-lunga}: un file con una
 * cella di testo, una SQL e un grafico, riaperto ed eseguito ogni volta.
 */
public final class NotebookSessione {
    private static final String SQL = "SELECT c.nome, SUM(o.importo) AS totale FROM ordini o JOIN clienti c "
            + "ON c.id = o.cliente_id GROUP BY c.nome ORDER BY c.nome";

    private NotebookSessione() {}

    /**
     * Scrive il notebook in {@code file} e dice come riaprirlo.
     *
     * @param newNotebook File › Nuovo notebook
     * @param openNotebook apre un notebook in una scheda, che dà a chi l'ha chiesto
     * @param close chiude una scheda come il pulsante ×
     * @param profile la connessione della cella SQL
     * @param file dove salvare il notebook
     * @return il tipo di scheda: a ogni apertura esegue tutte le celle e aspetta la fine
     * @throws IOException se il file non si scrive
     */
    public static SessioneLungaSmoke.Kind kind(Supplier<NotebookTab> newNotebook,
            BiConsumer<Path, Consumer<NotebookTab>> openNotebook, Predicate<Tab> close, ConnectionProfile profile,
            Path file) throws IOException {
        NotebookTab first = newNotebook.get();
        CellView.Sql sql = (CellView.Sql) first.views().stream().filter(v -> v instanceof CellView.Sql).findFirst()
                .orElseThrow();
        sql.label.setText("totali");
        sql.connection.setValue(profile);
        sql.editor.area().replaceText(SQL);
        first.select(sql);
        CellView.Chart chart = (CellView.Chart) first.addCell(Notebook.Kind.CHART);
        chart.source.setValue("totali");
        first.saveTo(file);
        first.markSaved();
        if (!close.test(first)) {
            throw new IOException("il notebook di partenza non si è chiuso");
        }
        return new SessioneLungaSmoke.Kind("notebook",
                () -> openNotebook.accept(file, NotebookTab::runAll),
                tab -> {
                    if (!(tab instanceof NotebookTab nb) || nb.isRunning() || nb.executions() == 0) {
                        return false;
                    }
                    // I risultati dell'esecuzione sono una modifica: senza questo la chiusura chiederebbe di salvare.
                    nb.markSaved();
                    return true;
                },
                List.of("deer.client.app.notebook.CellView$Sql", "deer.client.app.notebook.CellView$Markdown",
                        "deer.client.app.notebook.CellView$Chart", "deer.client.app.editor.EditorWriting",
                        "deer.client.app.editor.CatalogCache"));
    }
}
