package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.FileStore;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/** I file di una tabella di file: elenco, caricamento, scaricamento ed eliminazione a flusso, annullabili. */
final class FileStoreWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final FileStore store;
    private final String schema;
    private final String table;
    private final TableView<FileStore.Entry> files = new TableView<>();
    private final Label status = new Label();
    private final Button upload = new Button(I18n.t("filestore.upload"));
    private final Button download = new Button(I18n.t("filestore.download"));
    private final Button delete = new Button(I18n.t("filestore.delete"));
    private final Button cancel = new Button(I18n.t("filestore.cancel"));
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicReference<Statement> running = new AtomicReference<>();
    private String off;
    private boolean busy;
    private Stage stage;

    private FileStoreWindow(AppContext app, ConnectionProfile profile, FileStore store, String schema, String table) {
        this.app = app;
        this.profile = profile;
        this.store = store;
        this.schema = schema;
        this.table = table;
    }

    static void show(AppContext app, ConnectionProfile profile, FileStore store, String schema, String table) {
        new FileStoreWindow(app, profile, store, schema, table).build();
    }

    private void build() {
        column("filestore.path", 420, FileStore.Entry::path);
        column("filestore.size", 100, e -> e.folder() ? "" : Long.toString(e.size()));
        column("filestore.created", 170, FileStore.Entry::created);
        column("filestore.written", 170, FileStore.Entry::written);
        A11y.name(files, I18n.t("filestore.title", table));
        off = InstanceWindow.offReason(profile);
        upload.setOnAction(e -> upload());
        download.setOnAction(e -> download());
        delete.setOnAction(e -> delete());
        cancel.setOnAction(e -> cancel());
        Button refresh = new Button(I18n.t("tools.refresh"));
        refresh.setOnAction(e -> load());
        files.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> enable());
        status.setWrapText(true);
        VBox root = new VBox(8, new FlowPane(8, 6, refresh, upload, download, delete, cancel), files, status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(files, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("filestore.title", table) + " · " + profile.name(), root, 920, 560);
        HelpContext.tag(stage, HelpTopic.SERVER_TOOLS);
        stage.addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN, e -> cancel());
        enable();
        load();
    }

    private void column(String key, double width, java.util.function.Function<FileStore.Entry, String> value) {
        TableColumn<FileStore.Entry, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        c.setPrefWidth(width);
        files.getColumns().add(c);
    }

    private void enable() {
        FileStore.Entry chosen = files.getSelectionModel().getSelectedItem();
        upload.setDisable(busy || off != null);
        delete.setDisable(busy || off != null || chosen == null);
        download.setDisable(busy || chosen == null || chosen.folder());
        cancel.setDisable(!busy);
    }

    private <T> CompletableFuture<T> read(deer.client.engine.MetadataService.ConnectionRead<T> work) {
        return app.sessions().connect(profile).thenCompose(s -> s.readAside(work));
    }

    private record Listing(String reason, List<FileStore.Entry> entries) {}

    private void load() {
        Fx.on(read(c -> {
            var why = store.unavailable(c);
            return new Listing(why.map(ExplanationTexts::text).orElse(null),
                    why.isPresent() ? List.<FileStore.Entry>of() : store.list(c, schema, table));
        }), found -> {
            if (found.reason() != null) {
                off = found.reason();
            }
            files.getItems().setAll(found.entries());
            status.setText(off != null ? off : I18n.t("admin.view.count", found.entries().size()));
            enable();
        }, e -> status.setText(Fx.message(e)));
    }

    /** Un trasferimento in un thread della connessione laterale; l'errore con file aperti lo dice. */
    private void run(Work work) {
        busy = true;
        cancelled.set(false);
        enable();
        status.setText(I18n.t("filestore.working"));
        Fx.on(read(c -> {
            try {
                work.run(c);
                return Boolean.TRUE;
            } catch (SQLException e) {
                int handles = openHandles(c);
                if (handles > 0 && !cancelled.get()) {
                    throw new SQLException(I18n.t("filestore.inUse", handles, e.getMessage()), e);
                }
                throw e;
            } catch (IOException e) {
                throw new SQLException(e.getMessage(), e);
            } finally {
                running.set(null);
            }
        }), done -> {
            busy = false;
            load();
        }, e -> {
            busy = false;
            status.setText(cancelled.get() ? I18n.t("filestore.cancelled") : Fx.message(e));
            enable();
        });
    }

    private int openHandles(Connection c) {
        try {
            return store.openHandles(c, schema, table);
        } catch (SQLException e) {
            return 0;
        }
    }

    private interface Work {
        void run(Connection c) throws SQLException, IOException;
    }

    private void cancel() {
        if (!busy) {
            return;
        }
        cancelled.set(true);
        Statement statement = running.get();
        if (statement != null) {
            Thread.ofVirtual().start(() -> {
                try {
                    statement.cancel();
                } catch (SQLException e) {
                    // L'istruzione è già finita.
                }
            });
        }
    }

    private void upload() {
        File chosen = FileDialogs.open(FileDialogs.Kind.IMPORT, new FileChooser(), stage);
        if (chosen == null) {
            return;
        }
        FileStore.Entry selected = files.getSelectionModel().getSelectedItem();
        FileStore.Entry folder = selected != null && selected.folder() ? selected : null;
        String name = chosen.getName();
        String prefix = folder == null ? null : folder.path() + "\\";
        FileStore.Entry replace = files.getItems().stream().filter(e -> !e.folder() && e.name().equalsIgnoreCase(name)
                && (prefix == null ? e.path().chars().filter(ch -> ch == '\\').count()
                        == files.getItems().stream().mapToLong(x -> x.path().chars().filter(ch -> ch == '\\').count())
                                .min().orElse(0)
                        : e.path().equalsIgnoreCase(prefix + name))).findFirst().orElse(null);
        String ask = replace != null ? I18n.t("filestore.confirmReplace", replace.path())
                : I18n.t("filestore.confirmUpload", name, folder == null ? table : folder.path());
        if (!Fx.confirm(I18n.t("filestore.upload"), ask)) {
            return;
        }
        run(c -> {
            Path path = chosen.toPath();
            try (InputStream in = new FilterInputStream(Files.newInputStream(path)) {
                @Override
                public int read(byte[] b, int from, int count) throws IOException {
                    if (cancelled.get()) {
                        throw new IOException("cancelled");
                    }
                    return super.read(b, from, count);
                }
            }) {
                store.upload(c, schema, table, folder, replace, name, in, Files.size(path), running::set);
            }
        });
    }

    private void download() {
        FileStore.Entry entry = files.getSelectionModel().getSelectedItem();
        File folder = FileDialogs.directory(FileDialogs.Kind.EXPORT, new DirectoryChooser(), stage);
        if (folder == null) {
            return;
        }
        Path target;
        try {
            target = FileStore.target(folder.toPath(), entry.name());
        } catch (IllegalArgumentException e) {
            status.setText(I18n.t("filestore.badName", entry.name()));
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> Files.exists(target)), exists -> {
            if (!exists || Fx.confirm(I18n.t("filestore.download"), I18n.t("filestore.confirmOverwrite", target))) {
                run(c -> {
                    // Prima in un file a parte: annullato o fallito, sul disco non resta niente a metà.
                    Path part = Files.createTempFile(target.getParent(), ".deer-", ".part");
                    try {
                        try (OutputStream out = new FilterOutputStream(Files.newOutputStream(part)) {
                            @Override
                            public void write(byte[] b, int from, int count) throws IOException {
                                if (cancelled.get()) {
                                    throw new IOException("cancelled");
                                }
                                out.write(b, from, count);
                            }
                        }) {
                            store.download(c, schema, table, entry, out, running::set);
                        }
                        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
                    } finally {
                        Files.deleteIfExists(part);
                    }
                });
            }
        }, e -> status.setText(Fx.message(e)));
    }

    private void delete() {
        FileStore.Entry entry = files.getSelectionModel().getSelectedItem();
        if (Fx.confirm(I18n.t("filestore.delete"), I18n.t("filestore.confirmDelete", entry.path()))) {
            run(c -> store.delete(c, schema, table, entry));
        }
    }
}
