package deer.client.app.sync;

import com.fasterxml.jackson.databind.JsonNode;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.shell.ShellSettings;
import deer.client.app.sync.SyncState.Conflict;
import deer.client.app.save.FileTurns;
import deer.client.app.tools.MasterPasswordDialog;
import deer.client.app.ui.A11y;
import deer.client.connections.ConnectionImport;
import deer.client.connections.MasterPasswordCrypto;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import java.util.stream.Collectors;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;

/**
 * La finestra «Profilo e sincronizzazione»: esporta il profilo in un file,
 * lo importa con l'anteprima per categoria, sceglie la cartella
 * sincronizzata e mostra i conflitti da risolvere. Il lavoro sui file gira
 * in background.
 */
public final class ProfileDialog {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
            .withZone(ZoneId.systemDefault());

    private final AppContext app;
    private final Runnable connectionsChanged;
    private final BooleanSupplier switchToDefault;
    private final Dialog<Void> dialog = new Dialog<>();
    private final TabPane tabs = new TabPane();

    private final Map<ProfileCategory, CheckBox> exportChecks = new EnumMap<>(ProfileCategory.class);
    private final CheckBox exportEncrypt = new CheckBox(I18n.t("profile.encrypt"));
    private final PasswordField exportPass = new PasswordField();
    private final PasswordField exportRepeat = new PasswordField();
    private final Label exportStatus = new Label();
    /** Conta i conteggi chiesti per la scheda «Esporta». */
    private long countTurn;

    private final PasswordField importPass = new PasswordField();
    private final HBox importPassRow = new HBox(6);
    private final VBox importCategories = new VBox(4);
    private final Map<ProfileCategory, CheckBox> importChecks = new EnumMap<>(ProfileCategory.class);
    private final ListView<String> importList = new ListView<>();
    private final Label importReview = new Label();
    private final CheckBox importKeep = new CheckBox(I18n.t("profile.import.keep"));
    private final Button importApply = new Button(I18n.t("profile.import.apply"));
    private final Label importStatus = new Label();
    private Path importFile;
    /** Conta i file scelti: l'anteprima di uno superato si scarta. */
    private long importTurn;
    private ProfileTransfer.Preview preview;

    private final TextField syncFolder = new TextField();
    private final TextField syncMachine = new TextField();
    private final CheckBox syncEncrypt = new CheckBox(I18n.t("profile.sync.encrypt"));
    private final PasswordField syncPass = new PasswordField();
    private final CheckBox syncAuto = new CheckBox(I18n.t("profile.sync.auto", SyncSettings.AUTO_MINUTES));
    private final Button syncNow = new Button(I18n.t("profile.sync.now"));
    private final Label syncStatus = new Label();
    private final Label conflictsTitle = new Label();
    private final ListView<Conflict> conflicts = new ListView<>();
    private final TextArea conflictDetail = new TextArea();
    private final Button keep = new Button(I18n.t("profile.sync.keep"));
    private final Button take = new Button(I18n.t("profile.sync.take"));
    /** Le scelte della cartella, ferme finché il loro file non è letto. */
    private final VBox choices = new VBox(10);
    /** Lo stato della cartella si sta ancora leggendo. */
    private boolean stateAwaited;

    private ProfileDialog(AppContext app, Runnable connectionsChanged, BooleanSupplier switchToDefault) {
        this.app = app;
        this.connectionsChanged = connectionsChanged;
        this.switchToDefault = switchToDefault;
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("profile.title"));
        dialog.setHeaderText(null);
        dialog.setResizable(true);
        dialog.getDialogPane().getStyleClass().add("profile-dialog");
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().addAll(new Tab(I18n.t("profile.tab.export"), scroll(exportPane())),
                new Tab(I18n.t("profile.tab.import"), scroll(importPane())),
                new Tab(I18n.t("profile.tab.sync"), scroll(syncPane())));
        tabs.setId("profile-tabs");
        tabs.setPrefSize(740, 620);
        dialog.getDialogPane().setContent(tabs);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.setOnHidden(e -> {
            exportPass.clear();
            exportRepeat.clear();
            importPass.clear();
            syncPass.clear();
        });
    }

    /** Apre la finestra. Il passaggio al workspace predefinito può essere annullato. */
    public static void open(AppContext app, Runnable connectionsChanged, BooleanSupplier switchToDefault) {
        create(app, connectionsChanged, switchToDefault).dialog.show();
    }

    /** La finestra costruita e non mostrata, per le prove. */
    public static ProfileDialog create(AppContext app, Runnable connectionsChanged, BooleanSupplier switchToDefault) {
        return new ProfileDialog(app, connectionsChanged, switchToDefault);
    }

    /** La finestra JavaFX. */
    public Dialog<Void> dialog() {
        return dialog;
    }

    /** Le schede: esporta, importa, cartella sincronizzata. */
    public TabPane tabs() {
        return tabs;
    }

    /**
     * Come {@link ProfileSync#run}: prima di leggere o scrivere i file del
     * profilo aspetta quelli ancora in scrittura. Mai dal thread JavaFX.
     *
     * @return falso se qualcuno non ha finito
     */
    private static boolean awaitWrites(AppContext app) {
        return app.writes().drain(java.time.Duration.ofSeconds(5));
    }

    // ------------------------------------------------------------------ esporta

    private VBox exportPane() {
        Label intro = wrap(new Label(I18n.t("profile.export.intro")));
        VBox checks = new VBox(4);
        for (ProfileCategory c : ProfileCategory.values()) {
            CheckBox b = new CheckBox(I18n.t(c.messageKey()));
            b.setSelected(true);
            b.setId("profile-export-" + c.id());
            exportChecks.put(c, b);
            checks.getChildren().add(b);
        }
        countExport();
        exportEncrypt.setId("profile-export-encrypt");
        exportPass.setId("profile-export-pass");
        exportRepeat.setId("profile-export-repeat");
        A11y.name(exportPass, I18n.t("profile.passphrase"));
        A11y.name(exportRepeat, I18n.t("profile.passphraseRepeat"));
        exportPass.disableProperty().bind(exportEncrypt.selectedProperty().not());
        exportRepeat.disableProperty().bind(exportEncrypt.selectedProperty().not());
        GridPane pass = new GridPane();
        pass.setHgap(8);
        pass.setVgap(6);
        pass.addRow(0, new Label(I18n.t("profile.passphrase")), exportPass);
        pass.addRow(1, new Label(I18n.t("profile.passphraseRepeat")), exportRepeat);
        Label hint = wrap(new Label(I18n.t("profile.passphraseHint")));
        hint.getStyleClass().add("muted");
        Button export = new Button(I18n.t("profile.export.button"));
        export.setId("profile-export-button");
        export.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setInitialFileName("deer-client-profilo.json");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
            File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, dialog.getDialogPane().getScene().getWindow());
            if (f != null) {
                exportTo(f.toPath());
            }
        });
        exportStatus.setId("profile-export-status");
        wrap(exportStatus);
        VBox box = new VBox(10, intro, checks, exportEncrypt, pass, hint, export, exportStatus);
        box.setPadding(new Insets(12));
        return box;
    }

    /** Conta gli elementi di ogni categoria e li scrive accanto alle caselle: all'apertura e quando il profilo cambia. */
    private void countExport() {
        long turn = ++countTurn;
        ProfileStores.Dirs dirs = ProfileSync.dirs(app);
        Fx.onWhileAlive(CompletableFuture.supplyAsync(() -> {
            try {
                return ProfileStores.readAll(dirs, EnumSet.allOf(ProfileCategory.class)).values().stream()
                        .collect(Collectors.groupingBy(ProfileItem::category, Collectors.counting()));
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, app.background()), this, (d, counts) -> {
            // Un conteggio cominciato prima può arrivare dopo: vale solo l'ultimo chiesto.
            if (turn == d.countTurn) {
                d.exportChecks.forEach((c, b) -> b.setText(
                        I18n.t("profile.export.count", I18n.t(c.messageKey()), counts.getOrDefault(c, 0L))));
            }
        }, (d, e) -> d.exportStatus.setText(Fx.message(e)));
    }

    /**
     * Esporta nel file con le scelte della scheda.
     *
     * @return il lavoro in corso; finisce dopo aver scritto l'esito nella scheda
     */
    public CompletableFuture<Void> exportTo(Path target) {
        Set<ProfileCategory> chosen = EnumSet.noneOf(ProfileCategory.class);
        exportChecks.forEach((c, b) -> {
            if (b.isSelected()) {
                chosen.add(c);
            }
        });
        if (chosen.isEmpty()) {
            exportStatus.setText(I18n.t("profile.export.none"));
            return CompletableFuture.completedFuture(null);
        }
        char[] pass = null;
        if (exportEncrypt.isSelected()) {
            if (exportPass.getText().length() < MasterPasswordDialog.MIN_LENGTH) {
                exportStatus.setText(I18n.t("profile.export.short", MasterPasswordDialog.MIN_LENGTH));
                return CompletableFuture.completedFuture(null);
            }
            if (!exportPass.getText().equals(exportRepeat.getText())) {
                exportStatus.setText(I18n.t("profile.export.mismatch"));
                return CompletableFuture.completedFuture(null);
            }
            pass = exportPass.getText().toCharArray();
        }
        char[] p = pass;
        exportStatus.setText(I18n.t("profile.working"));
        AppContext context = app;
        // Prima le scritture già chieste, poi il file: nella sua coda, così la chiusura dell'app lo aspetta.
        CompletableFuture<List<ProfileItem>> work = CompletableFuture.runAsync(() -> awaitWrites(context),
                app.background()).thenCompose(v -> FileTurns.submit(context.writes(), target,
                        () -> ProfileTransfer.export(ProfileSync.dirs(context), chosen, target, p,
                                MasterPasswordCrypto.DEFAULT_ITERATIONS))).whenComplete((items, e) -> {
                                    if (p != null) {
                                        Arrays.fill(p, '\0');
                                    }
                                });
        return shown(work, (d, items) -> d.exportStatus.setText(I18n.t("profile.export.done", items.size(),
                target.getFileName())), (d, e) -> d.exportStatus.setText(Fx.message(e)));
    }

    // ------------------------------------------------------------------ importa

    private VBox importPane() {
        Button choose = new Button(I18n.t("profile.import.choose"));
        choose.setId("profile-import-choose");
        choose.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
            File f = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, dialog.getDialogPane().getScene().getWindow());
            if (f != null) {
                loadImport(f.toPath());
            }
        });
        importPass.setId("profile-import-pass");
        A11y.name(importPass, I18n.t("profile.passphrase"));
        Button open = new Button(I18n.t("profile.import.open"));
        open.setId("profile-import-open");
        open.setOnAction(e -> {
            if (importFile != null) {
                loadImport(importFile);
            }
        });
        importPass.setOnAction(e -> open.fire());
        importPassRow.getChildren().addAll(new Label(I18n.t("profile.passphrase")), importPass, open);
        importPassRow.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        importPassRow.setVisible(false);
        importPassRow.setManaged(false);
        importList.setId("profile-import-list");
        A11y.name(importList, I18n.t("profile.import.listName"));
        importList.setPrefHeight(220);
        VBox.setVgrow(importList, Priority.ALWAYS);
        importKeep.setId("profile-import-keep");
        wrap(importReview);
        wrap(importKeep);
        importReview.setVisible(false);
        importReview.setManaged(false);
        importKeep.setVisible(false);
        importKeep.setManaged(false);
        importApply.setId("profile-import-apply");
        importApply.setDisable(true);
        importApply.setOnAction(e -> applyImport());
        importStatus.setId("profile-import-status");
        wrap(importStatus);
        VBox box = new VBox(10, choose, importPassRow, importStatus, importCategories, importList, importReview,
                importKeep, importApply);
        box.setPadding(new Insets(12));
        return box;
    }

    /**
     * Legge il file e mostra l'anteprima; un file cifrato chiede la
     * passphrase nella scheda.
     *
     * @return il lavoro in corso
     */
    public CompletableFuture<Void> loadImport(Path file) {
        importFile = file;
        preview = null;
        importApply.setDisable(true);
        importCategories.getChildren().clear();
        importChecks.clear();
        importList.getItems().clear();
        char[] pass = importPass.getText().isEmpty() ? null : importPass.getText().toCharArray();
        importStatus.setText(I18n.t("profile.working"));
        long turn = ++importTurn;
        AppContext context = app;
        return shown(CompletableFuture.supplyAsync(() -> {
            try {
                awaitWrites(context);
                ProfileFile.Document doc = ProfileFile.read(file, ProfileFile.encrypted(file) ? pass : null);
                return ProfileTransfer.preview(ProfileSync.dirs(context), doc);
            } catch (IOException e) {
                throw new CompletionException(e);
            } finally {
                if (pass != null) {
                    Arrays.fill(pass, '\0');
                }
            }
        }, app.background()), (d, p) -> d.showPreview(turn, p, null), (d, e) -> d.showPreview(turn, null, e));
    }

    private void showPreview(long turn, ProfileTransfer.Preview p, Throwable cause) {
        if (turn != importTurn) {
            // Intanto si è scelto un altro file: la sua anteprima è quella che conta.
            return;
        }
        if (cause != null) {
            boolean needs = cause instanceof ProfileFile.ProfileFileException pe
                    && (pe.failure() == ProfileFile.Failure.PASSPHRASE_NEEDED
                            || pe.failure() == ProfileFile.Failure.WRONG_PASSPHRASE);
            importPassRow.setVisible(needs);
            importPassRow.setManaged(needs);
            importStatus.setText(needs ? (((ProfileFile.ProfileFileException) cause).failure()
                    == ProfileFile.Failure.WRONG_PASSPHRASE ? I18n.t("profile.import.wrong")
                    : I18n.t("profile.import.encrypted")) : I18n.t("profile.import.bad", Fx.message(cause)));
            if (needs) {
                importPass.requestFocus();
            }
            return;
        }
        preview = p;
        importPass.clear();
        importPassRow.setVisible(false);
        importPassRow.setManaged(false);
        importStatus.setText(I18n.t("profile.import.written", WHEN.format(p.written())));
        for (ProfileCategory c : ProfileCategory.values()) {
            if (!p.lines().containsKey(c)) {
                continue;
            }
            CheckBox b = new CheckBox(I18n.t("profile.import.summary", I18n.t(c.messageKey()),
                    p.count(c, ProfileTransfer.Change.ADD), p.count(c, ProfileTransfer.Change.CHANGE),
                    p.count(c, ProfileTransfer.Change.SAME)));
            b.setId("profile-import-" + c.id());
            b.setSelected(p.count(c, ProfileTransfer.Change.ADD) + p.count(c, ProfileTransfer.Change.CHANGE) > 0);
            b.selectedProperty().addListener((o, a, n) -> refreshImportList());
            importChecks.put(c, b);
            importCategories.getChildren().add(b);
        }
        List<ProfileTransfer.Line> review = p.needingReview();
        boolean any = !review.isEmpty();
        importReview.setText(any ? I18n.t("profile.import.review", review.stream().map(l -> l.item().label()
                + " (" + l.review().stream().map(ProfileDialog::fieldName).collect(Collectors.joining(", ")) + ")")
                .collect(Collectors.joining("; "))) : "");
        importReview.setVisible(any);
        importReview.setManaged(any);
        importKeep.setVisible(any);
        importKeep.setManaged(any);
        importKeep.setSelected(false);
        refreshImportList();
    }

    private static String fieldName(ConnectionImport.Field f) {
        return I18n.t(switch (f) {
            case DRIVER_JARS -> "profile.field.DRIVER_JARS";
            case DRIVER_CLASS -> "profile.field.DRIVER_CLASS";
            case CUSTOM_URL -> "profile.field.CUSTOM_URL";
            case BOOTSTRAP_QUERIES -> "profile.field.BOOTSTRAP_QUERIES";
            case DRIVER_PROPERTIES -> "profile.field.DRIVER_PROPERTIES";
            case SHELL_COMMANDS -> "profile.field.SHELL_COMMANDS";
        });
    }

    private void refreshImportList() {
        List<String> lines = new ArrayList<>();
        boolean any = false;
        for (Map.Entry<ProfileCategory, CheckBox> e : importChecks.entrySet()) {
            if (!e.getValue().isSelected()) {
                continue;
            }
            for (ProfileTransfer.Line l : preview.lines().get(e.getKey())) {
                if (l.change() == ProfileTransfer.Change.SAME) {
                    continue;
                }
                any = true;
                lines.add(I18n.t(l.change() == ProfileTransfer.Change.ADD ? "profile.import.add"
                        : "profile.import.change", I18n.t(e.getKey().messageKey()), label(l.item())));
            }
        }
        importList.getItems().setAll(lines);
        importApply.setDisable(!any);
    }

    /** Il nome da mostrare: le scorciatoie col nome del comando. */
    private static String label(ProfileItem item) {
        if (item.category() == ProfileCategory.KEYMAP) {
            String t = I18n.t(item.key());
            return t.equals(item.key()) ? item.key() : deer.client.app.ui.A11y.plain(t);
        }
        return item.label();
    }

    /**
     * Importa le categorie spuntate.
     *
     * @return il lavoro in corso
     */
    public CompletableFuture<Void> applyImport() {
        if (preview == null) {
            return CompletableFuture.completedFuture(null);
        }
        Set<ProfileCategory> chosen = EnumSet.noneOf(ProfileCategory.class);
        importChecks.forEach((c, b) -> {
            if (b.isSelected()) {
                chosen.add(c);
            }
        });
        ProfileTransfer.Preview p = preview;
        String current = ShellSettings.current().get().workspace();
        if (p.replacesWorkspace(chosen, current)
                && (!Fx.confirm(I18n.t("profile.tab.import"), I18n.t("profile.import.workspace", current))
                        || !switchToDefault.getAsBoolean())) {
            return CompletableFuture.completedFuture(null);
        }
        boolean keepReviewed = importKeep.isSelected();
        importApply.setDisable(true);
        importStatus.setText(I18n.t("profile.working"));
        AppContext context = app;
        Runnable redraw = connectionsChanged;
        CompletableFuture<Done<ProfileTransfer.Result>> work = CompletableFuture.supplyAsync(() -> {
            try {
                // Un salvataggio ancora in coda scriverebbe sopra ciò che si importa.
                if (!awaitWrites(context)) {
                    return null;
                }
                return ProfileTransfer.apply(ProfileSync.dirs(context), p, chosen, keepReviewed);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, app.background()).thenCompose(r -> r == null ? CompletableFuture.completedFuture(null)
                : reloaded(context, redraw, r, r.categories(),
                        Stream.concat(r.added().stream(), r.changed().stream()).toList()));
        return shown(work, ProfileDialog::showImported,
                (d, e) -> d.importStatus.setText(I18n.t("profile.import.bad", Fx.message(e))));
    }

    private void showImported(Done<ProfileTransfer.Result> done) {
        if (done == null) {
            importStatus.setText(I18n.t("save.stillPending"));
            importApply.setDisable(false);
            return;
        }
        countExport();
        ProfileTransfer.Result r = done.report();
        StringBuilder text = new StringBuilder(I18n.t("profile.import.done", r.added().size(), r.changed().size()));
        if (!done.missing().isEmpty()) {
            text.append('\n').append(I18n.t("profile.import.passwords", String.join(", ", done.missing())));
        }
        if (!r.problems().isEmpty()) {
            text.append('\n').append(I18n.t("profile.import.problems", String.join(", ", r.problems())));
        }
        importStatus.setText(text.toString());
        preview = null;
        importList.getItems().clear();
        importCategories.getChildren().clear();
        importChecks.clear();
        importReview.setVisible(false);
        importReview.setManaged(false);
        importKeep.setVisible(false);
        importKeep.setManaged(false);
    }

    /**
     * Un'operazione finita, con i file già riletti in memoria.
     *
     * @param report ciò che ha fatto
     * @param missing le connessioni arrivate che chiederanno la password
     */
    private record Done<R>(R report, List<String> missing) {}

    /**
     * Dopo un'importazione o una sincronizzazione: rilegge i file cambiati, poi
     * cerca le password che mancano, tutto fuori dal thread JavaFX. Si fa
     * anche se intanto la finestra si chiude: per questo non la riceve.
     */
    private static <R> CompletableFuture<Done<R>> reloaded(AppContext app, Runnable connectionsChanged, R report,
            Set<ProfileCategory> categories, List<ProfileItem> arrived) {
        List<String> ids = arrived.stream().filter(i -> i.category() == ProfileCategory.CONNECTIONS)
                .map(ProfileItem::key).toList();
        return ProfileReload.after(app, categories, connectionsChanged)
                .thenApplyAsync(v -> new Done<>(report, ProfileSync.needingPassword(app, ids)), app.background());
    }

    /** Mostra l'esito se la finestra è ancora aperta; ciò che restituisce finisce quando si vede. */
    private <T> CompletableFuture<Void> shown(CompletableFuture<T> work, BiConsumer<ProfileDialog, T> ok,
            BiConsumer<ProfileDialog, Throwable> error) {
        CompletableFuture<Void> shown = new CompletableFuture<>();
        Fx.onWhileAlive(work, this, (d, value) -> {
            ok.accept(d, value);
            shown.complete(null);
        }, (d, e) -> {
            error.accept(d, e);
            shown.complete(null);
        });
        return shown;
    }

    // ------------------------------------------------------------------ cartella sincronizzata

    private VBox syncPane() {
        Label intro = wrap(new Label(I18n.t("profile.sync.intro")));
        syncFolder.setId("profile-sync-folder");
        A11y.name(syncFolder, I18n.t("profile.sync.folder"));
        HBox.setHgrow(syncFolder, Priority.ALWAYS);
        Button chooseFolder = new Button(I18n.t("profile.sync.chooseFolder"));
        chooseFolder.setOnAction(e -> {
            DirectoryChooser chooser = new DirectoryChooser();
            File d = FileDialogs.directory(FileDialogs.Kind.OTHER, chooser, dialog.getDialogPane().getScene().getWindow());
            if (d != null) {
                syncFolder.setText(d.getAbsolutePath());
            }
        });
        syncMachine.setId("profile-sync-machine");
        A11y.name(syncMachine, I18n.t("profile.sync.machine"));
        syncEncrypt.setId("profile-sync-encrypt");
        syncPass.setId("profile-sync-pass");
        A11y.name(syncPass, I18n.t("profile.passphrase"));
        syncPass.setPromptText(I18n.t("profile.sync.passPrompt"));
        syncPass.disableProperty().bind(syncEncrypt.selectedProperty().not());
        syncAuto.setId("profile-sync-auto");
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        grid.addRow(0, new Label(I18n.t("profile.sync.folder")), new HBox(6, syncFolder, chooseFolder));
        grid.addRow(1, new Label(I18n.t("profile.sync.machine")), syncMachine);
        grid.addRow(2, new Label(I18n.t("profile.passphrase")), syncPass);
        GridPane.setHgrow(syncFolder.getParent(), Priority.ALWAYS);
        syncNow.setId("profile-sync-now");
        syncNow.setOnAction(e -> syncNow());
        syncStatus.setId("profile-sync-status");
        wrap(syncStatus);
        conflictsTitle.getStyleClass().add("section-title");
        conflicts.setId("profile-sync-conflicts");
        A11y.name(conflicts, I18n.t("profile.sync.conflictsName"));
        conflicts.setPrefHeight(96);
        conflicts.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(Conflict c, boolean empty) {
                super.updateItem(c, empty);
                setText(empty || c == null ? null : describe(c));
            }
        });
        conflictDetail.setId("profile-sync-detail");
        conflictDetail.setEditable(false);
        conflictDetail.setWrapText(true);
        conflictDetail.setPrefRowCount(8);
        A11y.name(conflictDetail, I18n.t("profile.sync.detailName"));
        keep.setId("profile-sync-keep");
        take.setId("profile-sync-take");
        keep.setDisable(true);
        take.setDisable(true);
        conflicts.getSelectionModel().selectedItemProperty().addListener((o, a, c) -> {
            keep.setDisable(c == null);
            take.setDisable(c == null);
            conflictDetail.setText(c == null ? "" : detail(c) + (versions(c) > 1
                    ? "\n\n" + I18n.t("profile.sync.otherVersions") : ""));
        });
        keep.setOnAction(e -> resolve(SyncEngine.Resolution.KEEP_LOCAL));
        take.setOnAction(e -> resolve(SyncEngine.Resolution.TAKE_REMOTE));
        choices.getChildren().setAll(grid, syncEncrypt, syncAuto, syncNow);
        VBox box = new VBox(10, intro, choices, syncStatus, conflictsTitle, conflicts, conflictDetail,
                new HBox(8, keep, take));
        box.setPadding(new Insets(12));
        loadSync();
        return box;
    }

    /**
     * Legge le scelte e lo stato fuori dal thread JavaFX. Finché le
     * scelte non arrivano non si possono cambiare: la lettura le coprirebbe.
     */
    private void loadSync() {
        Path config = app.platform().directories().config();
        Path data = app.platform().directories().data();
        choices.setDisable(true);
        stateAwaited = true;
        syncStatus.setText(I18n.t("profile.working"));
        Fx.onWhileAlive(FileTurns.submit(app.writes(), config.resolve(SyncSettings.FILE_NAME),
                () -> SyncSettings.load(config)), this, ProfileDialog::showChoices, (d, e) -> { });
        Fx.onWhileAlive(FileTurns.submit(app.writes(), data.resolve(SyncState.FILE_NAME),
                () -> SyncState.load(data)), this, ProfileDialog::showState, (d, e) -> d.showStateError(e));
    }

    private void showChoices(SyncSettings s) {
        syncFolder.setText(s.folder());
        syncMachine.setText(s.machineName());
        syncEncrypt.setSelected(s.encrypted());
        syncAuto.setSelected(s.auto());
        choices.setDisable(false);
    }

    /** Lo stato letto all'apertura; una sincronizzazione chiesta intanto ne ha uno più recente. */
    private void showState(SyncState st) {
        if (!stateAwaited) {
            return;
        }
        stateAwaited = false;
        showConflicts(st.conflicts());
        syncStatus.setText(st.lastSync() == null ? ""
                : I18n.t("profile.sync.lastSync", WHEN.format(st.lastSync())));
    }

    private void showStateError(Throwable e) {
        if (stateAwaited) {
            stateAwaited = false;
            syncStatus.setText(Fx.message(e));
        }
    }

    private void showConflicts(List<Conflict> list) {
        conflicts.getItems().setAll(list);
        conflictsTitle.setText(list.isEmpty() ? I18n.t("profile.sync.noConflicts")
                : I18n.t("profile.sync.conflicts", list.size()));
        conflictDetail.clear();
    }

    /** Quante righe dell'elenco sono dello stesso elemento: la scelta su una le chiude tutte. */
    private long versions(Conflict c) {
        return conflicts.getItems().stream().filter(x -> x.id().equals(c.id())).count();
    }

    private static String describe(Conflict c) {
        String category = ProfileCategory.byId(c.category()).map(x -> I18n.t(x.messageKey())).orElse(c.category());
        String kind = switch (c.kind()) {
            case BOTH_CHANGED -> "profile.sync.kind.BOTH_CHANGED";
            case DELETED_ELSEWHERE -> "profile.sync.kind.DELETED_ELSEWHERE";
            case REVIEW -> "profile.sync.kind.REVIEW";
        };
        String row = c.label() + " · " + category + " · " + I18n.t(kind, c.remoteMachine());
        if (c.applied() == null) {
            return row + " · " + I18n.t("profile.sync.applied.OTHER");
        }
        String applied = c.applied() == SyncState.Side.LOCAL ? "profile.sync.applied.LOCAL"
                : "profile.sync.applied.REMOTE";
        return row + " · " + I18n.t(applied, c.remoteMachine());
    }

    private static String detail(Conflict c) {
        return I18n.t("profile.sync.here") + "\n" + (c.localDeleted() ? I18n.t("profile.sync.deleted")
                : pretty(c.local())) + "\n\n" + I18n.t("profile.sync.there", c.remoteMachine()) + "\n"
                + (c.remoteDeleted() ? I18n.t("profile.sync.deleted") : pretty(c.remote()));
    }

    private static String pretty(JsonNode v) {
        try {
            return ProfileJson.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(v);
        } catch (IOException e) {
            return v.toString();
        }
    }

    /**
     * Salva le scelte della cartella e sincronizza.
     *
     * @return il lavoro in corso
     */
    public CompletableFuture<Void> syncNow() {
        String folder = syncFolder.getText().strip();
        if (folder.isEmpty()) {
            syncStatus.setText(I18n.t("profile.sync.noFolder"));
            return CompletableFuture.completedFuture(null);
        }
        SyncSettings s = new SyncSettings(folder, syncMachine.getText(), syncEncrypt.isSelected(),
                syncAuto.isSelected());
        char[] pass = syncEncrypt.isSelected() && !syncPass.getText().isEmpty() ? syncPass.getText().toCharArray()
                : null;
        if (pass != null && pass.length < MasterPasswordDialog.MIN_LENGTH) {
            Arrays.fill(pass, '\0');
            syncStatus.setText(I18n.t("profile.export.short", MasterPasswordDialog.MIN_LENGTH));
            return CompletableFuture.completedFuture(null);
        }
        syncPass.clear();
        AppContext context = app;
        Path config = app.platform().directories().config();
        return synchronize(FileTurns.submit(app.writes(), config.resolve(SyncSettings.FILE_NAME), () -> {
            s.save(config);
            return s;
        }).thenApplyAsync(saved -> {
            try {
                if (pass != null) {
                    ProfileSync.rememberPassphrase(context, pass);
                } else if (!saved.encrypted()) {
                    ProfileSync.rememberPassphrase(context, null);
                }
                return ProfileSync.run(context, () -> ProfileSync.engine(context, saved).sync());
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, app.background()).whenComplete((r, e) -> {
            if (pass != null) {
                Arrays.fill(pass, '\0');
            }
        }));
    }

    /** Aspetta una sincronizzazione già cominciata, rilegge i file cambiati e mostra l'esito. */
    private CompletableFuture<Void> synchronize(CompletableFuture<SyncEngine.Report> work) {
        // Il suo esito è più recente dello stato che si stava leggendo.
        stateAwaited = false;
        syncNow.setDisable(true);
        syncStatus.setText(I18n.t("profile.sync.running"));
        AppContext context = app;
        Runnable redraw = connectionsChanged;
        return shown(work.thenCompose(r -> r == null
                ? CompletableFuture.<Done<SyncEngine.Report>>completedFuture(null)
                : reloaded(context, redraw, r, r.categories(), r.applied())), ProfileDialog::showReport, (d, e) -> {
                    d.syncNow.setDisable(false);
                    d.syncStatus.setText(Fx.message(e));
                });
    }

    private void showReport(Done<SyncEngine.Report> done) {
        syncNow.setDisable(false);
        if (done == null) {
            syncStatus.setText(I18n.t("profile.sync.running"));
            return;
        }
        countExport();
        SyncEngine.Report r = done.report();
        StringBuilder text = new StringBuilder(r.machines().isEmpty() ? I18n.t("profile.sync.alone")
                : I18n.t("profile.sync.done", r.applied().size(), String.join(", ", r.machines()), r.published()));
        if (!done.missing().isEmpty()) {
            text.append('\n').append(I18n.t("profile.import.passwords", String.join(", ", done.missing())));
        }
        if (!r.problems().isEmpty()) {
            text.append('\n').append(I18n.t("profile.sync.problems", String.join("; ", r.problems())));
        }
        syncStatus.setText(text.toString());
        showConflicts(r.conflicts());
    }

    /**
     * Risolve il conflitto scelto nell'elenco.
     *
     * @return il lavoro in corso
     */
    public CompletableFuture<Void> resolve(SyncEngine.Resolution resolution) {
        Conflict c = conflicts.getSelectionModel().getSelectedItem();
        if (c == null) {
            return CompletableFuture.completedFuture(null);
        }
        keep.setDisable(true);
        take.setDisable(true);
        AppContext context = app;
        Path config = app.platform().directories().config();
        return synchronize(FileTurns.submit(app.writes(), config.resolve(SyncSettings.FILE_NAME),
                () -> SyncSettings.load(config)).thenApplyAsync(s -> {
                    try {
                        return ProfileSync.run(context, () -> ProfileSync.engine(context, s).resolve(c, resolution));
                    } catch (IOException e) {
                        throw new CompletionException(e);
                    }
                }, app.background()));
    }

    /** I conflitti mostrati. */
    public ListView<Conflict> conflicts() {
        return conflicts;
    }

    private static Label wrap(Label l) {
        l.setWrapText(true);
        l.setMaxWidth(680);
        l.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        return l;
    }

    private static CheckBox wrap(CheckBox b) {
        b.setWrapText(true);
        b.setMaxWidth(680);
        b.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        return b;
    }

    /** Il contenuto di una scheda, che scorre se la finestra è bassa. */
    private static javafx.scene.control.ScrollPane scroll(VBox content) {
        javafx.scene.control.ScrollPane pane = new javafx.scene.control.ScrollPane(content);
        pane.setFitToWidth(true);
        pane.getStyleClass().add("edge-to-edge");
        return pane;
    }
}
