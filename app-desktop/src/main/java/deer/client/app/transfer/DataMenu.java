package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.WriteBehind;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.input.DragEvent;
import javafx.scene.input.TransferMode;
import org.slf4j.LoggerFactory;

/**
 * Le voci di menu dei dati in entrata e in uscita, raccolte qui perché la
 * finestra principale e il navigator le aggiungano con una riga: file di
 * dati, query federate, Parquet, tabella dagli appunti, copia di tabelle,
 * anche trascinando.
 */
public final class DataMenu {
    private DataMenu() {}

    /** Spegne una voce che usa il motore locale dove il motore non c'è, scrivendo il motivo nel testo. */
    public static MenuItem engine(AppContext app, MenuItem item) {
        LocalEngine.unavailable(app).ifPresent(reason -> {
            item.setText(I18n.t("local.disabledItem", item.getText(), reason));
            item.setDisable(true);
        });
        return item;
    }

    /**
     * Le voci in più del menu di una connessione: per una query federata
     * l'importazione e le copie locali, per i file di dati la rilettura. Ci
     * sono sempre, nascoste: si vedono subito per ciò che è già in memoria, e
     * si aggiornano quando il file, riletto fuori dal thread JavaFX, arriva.
     *
     * @param refresh ricarica il nodo della connessione nel navigator
     */
    public static List<MenuItem> connectionItems(AppContext app, ConnectionProfile p, Runnable refresh) {
        MenuItem importing = engine(app, item(I18n.t("federation.import") + "…",
                () -> FederationDialog.importInto(app, p, refresh)));
        MenuItem copies = item(I18n.t("federation.copies") + "…", () -> FederationDialog.showCopies(app, p, refresh));
        MenuItem reload = engine(app, item(I18n.t("datafiles.reload"), () -> DataFilesDialog.reload(app, p, refresh)));
        List<MenuItem> out = List.of(importing, copies, reload, new SeparatorMenuItem());
        complete(out, app.writes(), LocalDataStore.path(app), p.id(), Fx::later);
        return out;
    }

    /**
     * Mostra le voci secondo ciò che si sa del file, e di nuovo, su {@code ui},
     * quando la lettura in coda arriva. Non aspetta il file.
     */
    static void complete(List<MenuItem> out, WriteBehind writes, Path file, String id, Executor ui) {
        show(out, LocalDataStore.known(file).orElseGet(() -> new LocalDataStore(null, null)), id);
        // La prima voce porta le altre: chi aspetta il file non tiene un menu chiuso.
        MenuItem carrier = out.getFirst();
        carrier.getProperties().put(DataMenu.class, out);
        Fx.onWhileAlive(ui, LocalDataStore.loading(writes, file), carrier,
                (first, read) -> show(items(first), read, id),
                (first, e) -> LoggerFactory.getLogger(DataMenu.class).warn("local-data.json: {}", Fx.message(e)));
    }

    @SuppressWarnings("unchecked")
    private static List<MenuItem> items(MenuItem first) {
        return (List<MenuItem>) first.getProperties().get(DataMenu.class);
    }

    /** Mostra le voci che valgono per la connessione; le altre restano nascoste. */
    static void show(List<MenuItem> items, LocalDataStore store, String profileId) {
        boolean federation = store.federation(profileId).isPresent();
        boolean files = store.dataFiles(profileId).isPresent();
        items.get(0).setVisible(federation);
        items.get(1).setVisible(federation);
        items.get(2).setVisible(files);
        items.get(3).setVisible(federation || files);
    }

    /**
     * Ciò che c'è in {@code local-data.json}, per un'azione dal menu: subito se
     * è in memoria, altrimenti dopo la lettura in coda.
     */
    static void withStore(AppContext app, Consumer<LocalDataStore> then) {
        withStore(app.writes(), LocalDataStore.path(app), Fx::later, then,
                e -> Fx.error(I18n.t("local.title"), e));
    }

    static void withStore(WriteBehind writes, Path file, Executor ui, Consumer<LocalDataStore> then,
            Consumer<Throwable> error) {
        LocalDataStore.known(file).ifPresentOrElse(then,
                () -> Fx.on(ui, LocalDataStore.loading(writes, file), then, error));
    }

    /**
     * Le voci in più del menu di una tabella o vista: «Copia tabella in…».
     *
     * @param done chiamato con la connessione di destinazione dopo la copia
     */
    public static List<MenuItem> tableItems(AppContext app, ConnectionProfile p, MetaNode node,
            Consumer<ConnectionProfile> done) {
        if (node.kind() != MetaKind.TABLE && node.kind() != MetaKind.VIEW) {
            return List.of();
        }
        MenuItem copy = item(I18n.t("copyTable.menu"), () -> CopyTableDialog.show(app, p, node, null, null, null,
                done));
        if (node.kind() != MetaKind.TABLE) {
            return List.of(copy);
        }
        List<MenuItem> out = new java.util.ArrayList<>(List.of(copy, item(I18n.t("anonymize.menu"),
                () -> deer.client.app.anonymize.AnonymizeDialog.show(app, p, node)),
                item(I18n.t("merge.export"), () -> MergeExport.export(app, p, node)),
                item(I18n.t("linked.title"),
                        () -> deer.client.app.features.LinkedGridsWindow.show(app, p, node))));
        if (app.plugins().byId(p.driverId()).map(d -> d.offersBulkLoadFiles()).orElse(false)) {
            out.add(item(I18n.t("loader.export"), () -> LoaderExport.export(app, p, node)));
        }
        return out;
    }

    /**
     * Le voci in più del menu di uno schema (o di un database senza schemi):
     * «Nuova tabella dagli appunti».
     *
     * @param created chiamato dopo la creazione
     */
    public static List<MenuItem> schemaItems(AppContext app, ConnectionProfile p, String catalog, String schema,
            Runnable created) {
        if (p.readOnly()) {
            return List.of();
        }
        return List.of(item(I18n.t("paste.menu"), () -> PasteTableDialog.show(app, p, catalog, schema, created)),
                item(I18n.t("paste.fileMenu"), () -> FileTable.show(app, p, catalog, schema, created)));
    }

    /** La voce Parquet del menu «Esporta dati» del navigator. */
    public static MenuItem parquetItem(AppContext app, List<ConnectionProfile> profiles, List<MetaNode> nodes) {
        return ParquetExport.engineItem(app, "Apache Parquet…", () -> {
            for (int i = 0; i < nodes.size(); i++) {
                ParquetExport.exportTable(app, profiles.get(i), nodes.get(i));
            }
        });
    }

    /**
     * Il trascinamento sopra un nodo del navigator: accetta una tabella di
     * un'altra connessione, o di un altro schema, sopra uno schema, un
     * catalogo o una connessione.
     *
     * @param target la connessione del nodo sotto il puntatore
     * @param targetNode il nodo, {@code null} per la connessione stessa
     * @return vero se il trascinamento si accetta
     */
    public static boolean dragOver(DragEvent e, ConnectionProfile target, MetaNode targetNode) {
        Object raw = e.getDragboard().getContent(deer.client.app.features.QueryBuilderView.TABLE_FORMAT);
        if (!(raw instanceof String s) || target.readOnly() || !droppable(targetNode)) {
            return false;
        }
        var dragged = CopyTableDialog.decode(s);
        if (dragged.isEmpty() || dragged.get().profileId().equals(target.id()) && targetNode != null
                && java.util.Objects.equals(targetNode.schema(), dragged.get().node().schema())) {
            return false;
        }
        e.acceptTransferModes(TransferMode.COPY);
        return true;
    }

    private static boolean droppable(MetaNode n) {
        return n == null || n.kind() == MetaKind.SCHEMA || n.kind() == MetaKind.CATALOG
                || n.kind() == MetaKind.FOLDER && n.folderOf() == MetaKind.TABLE;
    }

    /**
     * Il rilascio di una tabella sopra un nodo: apre «Copia tabella in…» con
     * la destinazione già scelta.
     *
     * @return vero se il rilascio è stato preso
     */
    public static boolean drop(AppContext app, DragEvent e, ConnectionProfile target, MetaNode targetNode,
            Consumer<ConnectionProfile> done) {
        Object raw = e.getDragboard().getContent(deer.client.app.features.QueryBuilderView.TABLE_FORMAT);
        if (!(raw instanceof String s) || !droppable(targetNode)) {
            return false;
        }
        var dragged = CopyTableDialog.decode(s);
        var source = dragged.flatMap(d -> app.connections().byId(d.profileId()));
        if (dragged.isEmpty() || source.isEmpty()) {
            return false;
        }
        String catalog = targetNode == null ? null : targetNode.catalog();
        String schema = targetNode == null || targetNode.kind() == MetaKind.CATALOG ? null : targetNode.schema();
        // Il rilascio finisce prima che la finestra si apra: il trascinamento non resta appeso.
        javafx.application.Platform.runLater(() -> CopyTableDialog.show(app, source.get(), dragged.get().node(),
                target, catalog, schema, done));
        return true;
    }

    private static MenuItem item(String text, Runnable action) {
        MenuItem item = new MenuItem(text);
        item.setOnAction(e -> action.run());
        return item;
    }
}
