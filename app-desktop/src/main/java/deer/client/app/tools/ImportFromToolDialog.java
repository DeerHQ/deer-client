package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.connections.ConnectionImport;
import deer.client.connections.importers.DataGripFormat;
import deer.client.connections.importers.DbeaverFormat;
import deer.client.connections.importers.ForeignConnections;
import deer.client.connections.importers.ImportFormats;
import deer.client.connections.importers.PasswordMatches;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.DatabasePlugin;
import deer.client.db.ImportedConnection;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * Importa le connessioni dal file di un altro strumento: i formati generici
 * (DBeaver, DataGrip) e quelli dei plugin. Si sceglie il formato e il file
 * (proposto dove lo strumento lo tiene di solito), si legge in background e
 * si vede che cosa c'è, con le note su ciò che non si importa. Poi i profili
 * passano dallo stesso esame di un file di connessioni di Deer Client
 * ({@link ConnectionImportDialog}). Per un file di sole password si mostrano
 * gli abbinamenti con i profili, senza password, e si salvano solo dopo una
 * conferma.
 */
public final class ImportFromToolDialog {
    /** Il file più grande che si legge. */
    static final long MAX_FILE = 32L * 1024 * 1024;

    private ImportFromToolDialog() {}

    /** Apre la finestra. */
    public static void show(AppContext app) {
        open(app, () -> { }, null, null);
    }

    /**
     * Apre la finestra e la restituisce, già mostrata.
     *
     * @param onChanged chiamato quando si aggiungono o cambiano profili
     * @param formatId il formato da scegliere, o {@code null} per il primo
     * @param file il file da leggere subito, o {@code null}
     */
    public static Stage open(AppContext app, Runnable onChanged, String formatId, Path file) {
        return open(app, onChanged, formatId, file, Files::isRegularFile);
    }

    /** @param isFile guarda se il file proposto c'è; si chiama fuori dal thread JavaFX */
    static Stage open(AppContext app, Runnable onChanged, String formatId, Path file, Predicate<Path> isFile) {
        List<ConnectionFileFormat> formats = ImportFormats.all(app.plugins().all());
        ComboBox<ConnectionFileFormat> format = A11y.name(new ComboBox<>(), I18n.t("importTool.format"));
        format.getItems().setAll(formats);
        format.setCellFactory(l -> formatCell());
        format.setButtonCell(formatCell());
        TextField path = A11y.name(new TextField(), I18n.t("importTool.file"));
        HBox.setHgrow(path, Priority.ALWAYS);
        Choice choice = new Choice(format, path);
        Button browse = new Button(I18n.t("importTool.browse"));
        Button read = new Button(I18n.t("importTool.read"));
        read.setDefaultButton(true);
        Label hint = new Label();
        hint.setWrapText(true);
        Label status = new Label();
        status.getStyleClass().add("tool-status");
        status.setWrapText(true);
        TableView<ImportedConnection> table = A11y.name(new TableView<>(), I18n.t("importTool.table"));
        table.setPlaceholder(new Label(I18n.t("importTool.empty")));
        table.getColumns().add(column(I18n.t("importTool.col.name"), ImportedConnection::name, 180));
        table.getColumns().add(column(I18n.t("importTool.col.driver"),
                c -> c.pluginId().isEmpty() ? c.driverHint() : c.pluginId(), 110));
        table.getColumns().add(column(I18n.t("importTool.col.server"),
                c -> c.host() + (c.port() > 0 ? ":" + c.port() : c.port() < 0 ? ":*" : ""), 180));
        table.getColumns().add(column(I18n.t("importTool.col.database"), ImportedConnection::database, 130));
        table.getColumns().add(column(I18n.t("importTool.col.user"), ImportedConnection::user, 100));
        table.getColumns().add(column(I18n.t("importTool.col.ssh"),
                c -> c.ssh().enabled() ? c.ssh().host() : "", 120));
        table.getColumns().add(column(I18n.t("importTool.col.notes"),
                c -> c.notes().stream().map(ExplanationTexts::text).collect(Collectors.joining(" ")), 320));
        Button doImport = new Button(I18n.t("importTool.import"));
        doImport.setDisable(true);

        List<ImportedConnection> loaded = new ArrayList<>();
        List<String> unknown = new java.util.concurrent.CopyOnWriteArrayList<>();
        // Cresce a ogni svuotamento: una lettura partita prima non deve più riempire l'elenco.
        int[] generation = {0};
        Runnable clear = () -> {
            generation[0]++;
            closeSecrets(loaded);
            loaded.clear();
            table.getItems().clear();
            doImport.setDisable(true);
        };
        format.valueProperty().addListener((o, a, f) -> {
            clear.run();
            status.setText("");
            hint.setText(f == null ? "" : hintFor(f));
            path.setText("");
            if (f != null) {
                propose(app, f, isFile, choice);
            }
        });
        // L'anteprima vale per il file letto: se il percorso cambia si deve rileggere.
        path.textProperty().addListener((o, a, b) -> {
            clear.run();
            status.setText("");
        });
        browse.setOnAction(e -> {
            Path current = path.getText().isBlank() ? null : Path.of(path.getText().strip()).getParent();
            browse.setDisable(true);
            // Una cartella che non risponde vale come una che non c'è: la scelta del file si apre lo stesso.
            CompletableFuture<Boolean> there = CompletableFuture.supplyAsync(
                    () -> current != null && Files.isDirectory(current), app.background())
                    .completeOnTimeout(false, 1, TimeUnit.SECONDS);
            Fx.onWhileAlive(there, browse, (button, found) -> {
                button.setDisable(false);
                choice.browse(found ? current : null);
            }, (button, ex) -> {
                button.setDisable(false);
                choice.browse(null);
            });
        });
        read.setOnAction(e -> {
            ConnectionFileFormat f = format.getValue();
            clear.run();
            if (f == null || path.getText().isBlank()) {
                status.setText(I18n.t("importTool.chooseFile"));
                return;
            }
            int turn = generation[0];
            Path p = Path.of(path.getText().strip());
            status.setText(I18n.t("importTool.reading"));
            read.setDisable(true);
            CompletableFuture<List<ImportedConnection>> future = CompletableFuture.supplyAsync(() -> {
                try {
                    List<ImportedConnection> found = read(f, p);
                    unknown.clear();
                    if (f.kind() != ConnectionFileFormat.Kind.PASSWORDS) {
                        unknown.addAll(f.unrecognized(Files.readString(p, StandardCharsets.UTF_8)));
                    }
                    return found;
                } catch (IOException ex) {
                    throw new CompletionException(ex);
                }
            }, app.background());
            app.tasks().track(I18n.t("importTool.reading"), future);
            Fx.on(future, list -> {
                read.setDisable(false);
                if (turn != generation[0]) {
                    closeSecrets(list);
                    return;
                }
                loaded.addAll(list);
                table.getItems().setAll(list);
                doImport.setDisable(list.isEmpty());
                status.setText(I18n.t("importTool.found", list.size()) + (unknown.isEmpty() ? ""
                        : "\n" + I18n.t("importTool.notRecognized", String.join(", ", unknown))));
            }, err -> {
                read.setDisable(false);
                if (turn == generation[0]) {
                    status.setText(I18n.t("importTool.readFailed", Fx.message(err)));
                }
            });
        });
        doImport.setOnAction(e -> {
            ConnectionFileFormat f = format.getValue();
            if (f == null || loaded.isEmpty()) {
                return;
            }
            try {
                CompletableFuture<String> done = f.kind() == ConnectionFileFormat.Kind.PASSWORDS
                        ? importPasswords(app, List.copyOf(loaded))
                        : CompletableFuture.completedFuture(importConnections(app, List.copyOf(loaded)));
                Fx.on(done, status::setText, err -> Fx.error(I18n.t("importTool.title"), err));
                doImport.setDisable(true);
                onChanged.run();
            } catch (IOException ex) {
                Fx.error(I18n.t("importTool.title"), ex);
            }
        });

        HBox fileRow = new HBox(8, path, browse, read);
        VBox root = new VBox(10, new HBox(8, new Label(I18n.t("importTool.format")), format), fileRow, hint, table,
                new HBox(8, doImport), status);
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(I18n.t("importTool.title"), root, 1000, 560);
        stage.setOnHidden(e -> clear.run());
        Optional<ConnectionFileFormat> initial = formatId == null ? Optional.empty()
                : ImportFormats.byId(formats, formatId);
        format.setValue(initial.orElse(formats.isEmpty() ? null : formats.getFirst()));
        if (file != null) {
            path.setText(file.toString());
            read.fire();
        }
        return stage;
    }

    /** Il formato e il file scelti nella finestra. */
    private record Choice(ComboBox<ConnectionFileFormat> format, TextField path) {
        void browse(Path directory) {
            if (path.getScene() == null || path.getScene().getWindow() == null
                    || !path.getScene().getWindow().isShowing()) {
                return;
            }
            FileChooser chooser = new FileChooser();
            ConnectionFileFormat f = format.getValue();
            if (f != null && !f.filePatterns().isEmpty()) {
                chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(formatName(f), f.filePatterns()));
            }
            if (directory != null) {
                chooser.setInitialDirectory(directory.toFile());
            }
            File chosen = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, path.getScene().getWindow());
            if (chosen != null) {
                path.setText(chosen.getAbsolutePath());
            }
        }
    }

    /** Propone il file dove lo strumento lo tiene di solito, se c'è: si guarda in sottofondo. */
    private static void propose(AppContext app, ConnectionFileFormat f, Predicate<Path> isFile, Choice choice) {
        CompletableFuture<Optional<Path>> usual = CompletableFuture.supplyAsync(
                () -> f.defaultLocation(Path.of(System.getProperty("user.home", "."))).filter(isFile),
                app.background());
        Fx.onWhileAlive(usual, choice, (c, found) -> {
            // Intanto l'utente può aver scelto un altro formato o un file suo.
            if (c.format().getValue() == f && c.path().getText().isEmpty()) {
                found.ifPresent(p -> c.path().setText(p.toString()));
            }
        }, (c, e) -> { });
    }

    /** Legge il file nel formato: con un limite di dimensione e, per DataGrip, il file locale accanto. */
    static List<ImportedConnection> read(ConnectionFileFormat format, Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new IOException(I18n.t("importTool.noFile", file.toString()));
        }
        if (Files.size(file) > MAX_FILE) {
            throw new IOException(I18n.t("importTool.tooBig", MAX_FILE / (1024 * 1024)));
        }
        String content = Files.readString(file, StandardCharsets.UTF_8);
        if (format instanceof DataGripFormat dg) {
            Path local = DataGripFormat.localFileNextTo(file);
            String localText = Files.isRegularFile(local) && Files.size(local) <= MAX_FILE
                    ? Files.readString(local, StandardCharsets.UTF_8) : null;
            return dg.parse(content, localText);
        }
        return format.parse(content);
    }

    /**
     * Le connessioni diventano profili, passano dall'esame di
     * {@link ConnectionImportDialog} e si importano; le password che il file
     * aveva in chiaro si salvano solo se l'utente lo chiede.
     *
     * @return il riepilogo da mostrare nella finestra
     */
    static String importConnections(AppContext app, List<ImportedConnection> entries) throws IOException {
        ForeignConnections.Result result = ForeignConnections.convert(entries, app.plugins().all(),
                (c, candidates) -> DriverChooserDialog.choose(app, c.name(), candidates));
        List<ConnectionProfile> profiles = result.converted().stream().map(ForeignConnections.Converted::profile)
                .toList();
        List<ConnectionImport.Candidate> candidates = ConnectionImport.inspect(profiles,
                id -> app.plugins().byId(id).isPresent());
        List<String> notes = new ArrayList<>(collapseNotes(result.converted()));
        for (ForeignConnections.Skipped s : result.skipped()) {
            notes.add(switch (s.reason()) {
                case NO_PLUGIN -> I18n.t("importTool.skipped.noPlugin", s.source().name());
                case NOT_CHOSEN -> I18n.t("importTool.skipped.notChosen", s.source().name());
            });
        }
        Optional<ConnectionImportDialog.Outcome> outcome = ConnectionImportDialog.show(app, candidates, notes);
        if (outcome.isEmpty()) {
            return "";
        }
        Map<String, Secret> secrets = new LinkedHashMap<>();
        for (ForeignConnections.Converted c : result.converted()) {
            if (c.password() != null && !c.password().isEmpty()) {
                secrets.put(c.profile().id(), c.password());
            }
        }
        offerPasswords(app, outcome.get().imported(), secrets);
        return I18n.t("importTool.done", outcome.get().imported().size());
    }

    /** Chiede se salvare le password delle connessioni appena importate; il predefinito è no. */
    private static void offerPasswords(AppContext app, List<ConnectionProfile> imported, Map<String, Secret> secrets) {
        List<FoundPasswords.Pending> pending = new ArrayList<>();
        for (ConnectionProfile p : imported) {
            Secret s = secrets.get(p.id());
            if (s != null) {
                pending.add(new FoundPasswords.Pending(p, s));
            }
        }
        if (pending.isEmpty()) {
            return;
        }
        List<String> lines = pending.stream().map(p -> p.profile().name() + "  ←  " + p.profile().host()
                + (p.profile().port() > 0 ? ":" + p.profile().port() : "") + "/" + p.profile().database() + " "
                + p.profile().user()).toList();
        if (FoundPasswords.ask(I18n.t("importTool.passwords.storeNew", pending.size()), lines)) {
            FoundPasswords.store(app, pending);
        }
    }

    /**
     * Un file di sole password: mostra quali profili ricevono una password,
     * senza mostrarla, e la salva solo dopo la conferma; poi propone di creare
     * i profili per le voci senza profilo e senza jolly.
     *
     * @return il riepilogo da mostrare nella finestra, quando l'archivio ha risposto
     */
    static CompletableFuture<String> importPasswords(AppContext app, List<ImportedConnection> entries)
            throws IOException {
        PasswordMatches.Plan plan = PasswordMatches.plan(app.connections().all(), entries,
                id -> app.plugins().byId(id).map(DatabasePlugin::defaultPort).orElse(0));
        CompletableFuture<Integer> stored = CompletableFuture.completedFuture(0);
        if (!plan.matches().isEmpty()) {
            List<String> lines = plan.matches().stream()
                    .map(m -> m.profile().name() + "  ←  " + m.describeEntry()).toList();
            if (FoundPasswords.ask(I18n.t("importTool.passwords.confirm", plan.matches().size()), lines)) {
                stored = FoundPasswords.store(app, plan.matches().stream()
                        .map(m -> new FoundPasswords.Pending(m.profile(), m.entry().password())).toList());
            }
        }
        int created = plan.creatable().isEmpty() ? 0 : offerProfiles(app, plan.creatable());
        if (plan.matches().isEmpty() && plan.creatable().isEmpty()) {
            return CompletableFuture.completedFuture(I18n.t("importTool.passwords.none"));
        }
        return stored.thenApply(n -> I18n.t("importTool.passwords.done", n, created));
    }

    /** Propone di creare i profili delle voci senza profilo, e dice quanti ne ha creati. */
    private static int offerProfiles(AppContext app, List<ImportedConnection> creatable) throws IOException {
        List<String> lines = creatable.stream().map(PasswordMatches::describe).toList();
        if (!FoundPasswords.ask(I18n.t("importTool.passwords.create", creatable.size()), lines)) {
            return 0;
        }
        String done = importConnections(app, creatable.stream().map(ImportFromToolDialog::named).toList());
        return done.isEmpty() ? 0 : creatable.size();
    }

    /** Una voce di un file di password con un nome da mostrare: {@code utente@server/database}. */
    static ImportedConnection named(ImportedConnection e) {
        if (!e.name().isEmpty()) {
            return e;
        }
        return new ImportedConnection(e.user() + "@" + e.host() + "/" + e.database(), e.pluginId(), e.driverHint(),
                e.host(), Math.max(0, e.port()), e.database(), e.user(), e.url(), e.properties(), e.folder(), e.ssh(),
                e.notes(), e.password());
    }

    /**
     * Le note delle connessioni, senza ripetere quelle che valgono per molte:
     * una nota comune a più di tre connessioni si scrive una volta, con il
     * numero; le altre con il nome della connessione.
     */
    static List<String> collapseNotes(List<ForeignConnections.Converted> converted) {
        Map<Explanation, List<String>> byNote = new LinkedHashMap<>();
        for (ForeignConnections.Converted c : converted) {
            for (Explanation n : c.notes()) {
                byNote.computeIfAbsent(n, k -> new ArrayList<>()).add(c.profile().name());
            }
        }
        List<String> out = new ArrayList<>();
        byNote.forEach((reason, names) -> {
            String note = ExplanationTexts.text(reason);
            if (names.size() > 3) {
                out.add(I18n.t("importTool.noteMany", note, names.size()));
            } else {
                names.forEach(n -> out.add(n + ": " + note));
            }
        });
        return out;
    }

    /**
     * Il nome di un formato nella lingua. Il formato lo offre un driver o il gestore delle connessioni,
     * che non traducono: la chiave {@code importTool.format.name.<id>} c'è per i nomi che sono frasi, gli
     * altri (DBeaver, pgAdmin, tnsnames.ora) restano quelli.
     */
    public static String formatName(ConnectionFileFormat f) {
        String key = "importTool.format.name." + f.id();
        String text = I18n.t(key);
        return text.equals(key) ? f.displayName() : text;
    }

    /** Il testo che spiega che cosa del formato non si importa. */
    static String hintFor(ConnectionFileFormat f) {
        if (f.kind() == ConnectionFileFormat.Kind.PASSWORDS) {
            return I18n.t("importTool.hint.passwords");
        }
        if (DbeaverFormat.ID.equals(f.id())) {
            return I18n.t("importTool.hint.dbeaver");
        }
        if (DataGripFormat.ID.equals(f.id())) {
            return I18n.t("importTool.hint.jetbrains");
        }
        return I18n.t("importTool.hint.generic");
    }

    private static void closeSecrets(List<ImportedConnection> entries) {
        for (ImportedConnection c : entries) {
            if (c.password() != null) {
                c.password().close();
            }
        }
    }

    private static ListCell<ConnectionFileFormat> formatCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(ConnectionFileFormat item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : formatName(item));
            }
        };
    }

    private static TableColumn<ImportedConnection, String> column(String title,
            java.util.function.Function<ImportedConnection, String> value, double width) {
        TableColumn<ImportedConnection, String> c = new TableColumn<>(title);
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        c.setPrefWidth(width);
        return c;
    }
}
