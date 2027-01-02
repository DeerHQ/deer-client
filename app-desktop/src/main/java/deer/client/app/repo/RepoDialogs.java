package deer.client.app.repo;

import deer.client.app.AppContext;
import deer.client.app.shell.FileDialogs;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.GitRepo;
import deer.client.app.shell.GitScripts;
import deer.client.app.ui.A11y;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Dialog;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.ToolBar;
import javafx.scene.layout.BorderPane;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;

/** Le finestre di Git: clonare, creare, cambiare ramo, la storia di un file, il commit e l'unione di due file. */
public final class RepoDialogs {
    private RepoDialogs() {}

    /** Clona in una cartella nuova; {@code use} riceve la cartella se l'utente vuole usarla per gli script. */
    public static void cloneRepository(AppContext app, Consumer<Path> use) {
        String title = I18n.t("repo.clone");
        ask(title, I18n.t("repo.clone.url"), "").ifPresent(url -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle(I18n.t("repo.clone.parent"));
            File parent = FileDialogs.directory(FileDialogs.Kind.OTHER, chooser, Fx.owner());
            if (parent == null) {
                return;
            }
            String last = url.replaceAll("[/\\\\]+$", "").replaceAll("^.*[/\\\\:]", "").replaceAll("\\.git$", "");
            ask(title, I18n.t("repo.clone.name"), last).ifPresent(name -> {
                Path target = parent.toPath().resolve(name);
                Fx.on(RepoViews.background(app.background(), () -> GitRepo.clone(url, parent.toPath(), name)),
                        out -> offer(title, out, target, use), e -> Fx.error(title, e));
            });
        });
    }

    /** Un repository nuovo in una cartella scelta. */
    public static void init(AppContext app, Consumer<Path> use) {
        String title = I18n.t("repo.init");
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle(title);
        File dir = FileDialogs.directory(FileDialogs.Kind.OTHER, chooser, Fx.owner());
        if (dir != null) {
            Fx.on(RepoViews.background(app.background(), () -> GitRepo.init(dir.toPath())),
                    out -> offer(title, out, dir.toPath(), use), e -> Fx.error(title, e));
        }
    }

    private static void offer(String title, GitRepo.Output out, Path folder, Consumer<Path> use) {
        if (!out.ok()) {
            GitScripts.showOutput(title, out);
        } else if (Fx.confirm(title, I18n.t("repo.useAsScripts", folder))) {
            use.accept(folder);
        }
    }

    /**
     * Cambia ramo, o ne crea uno. {@code unsaved} dà i nomi degli editor con testo non salvato nel repository:
     * si avvisa prima. Il testo resta negli editor.
     */
    public static void branch(AppContext app, GitRepo repo, boolean create,
            Function<Path, List<String>> unsaved, Runnable after) {
        String title = I18n.t(create ? "repo.newBranch" : "repo.switch");
        Fx.on(RepoViews.background(app.background(), repo::branches), branches -> {
            var chosen = create ? ask(title, I18n.t("repo.branchName"), "") : choose(title, branches);
            chosen.ifPresent(name -> {
                List<String> open = unsaved.apply(repo.root());
                if (!create && !open.isEmpty()
                        && !Fx.confirm(title, I18n.t("repo.unsaved", String.join(", ", open)))) {
                    return;
                }
                Fx.on(RepoViews.background(app.background(), () -> repo.switchTo(name, create)), out -> {
                    GitScripts.showOutput(title, out);
                    after.run();
                }, e -> Fx.error(title, e));
            });
        }, e -> Fx.error(title, e));
    }

    private static java.util.Optional<String> choose(String title, List<String> items) {
        if (items.isEmpty()) {
            Fx.info(title, I18n.t("repo.noBranches"));
            return java.util.Optional.empty();
        }
        ChoiceDialog<String> d = new ChoiceDialog<>(items.getFirst(), items);
        d.initOwner(Fx.owner());
        d.setTitle(title);
        d.setHeaderText(title);
        return d.showAndWait();
    }

    static java.util.Optional<String> ask(String title, String label, String value) {
        TextInputDialog d = new TextInputDialog(value);
        d.initOwner(Fx.owner());
        d.setTitle(title);
        d.setHeaderText(title);
        d.setContentText(label);
        return d.showAndWait().map(String::strip).filter(s -> !s.isEmpty());
    }

    /** La storia di un file: differenze con l'ultimo commit, fra due revisioni, ritorno a una versione. */
    public static void history(AppContext app, GitRepo repo, Path file, Runnable after) {
        String title = I18n.t("repo.history");
        Fx.on(RepoViews.background(app.background(), () -> repo.log(file)), revisions -> {
            ListView<GitRepo.Revision> list = A11y.name(new ListView<>(), title);
            list.getItems().setAll(revisions);
            list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
            Button head = new Button(I18n.t("repo.diffHead"));
            head.setOnAction(e -> diff(app, repo, file, "HEAD", null));
            Button between = new Button(I18n.t("repo.diffRevisions"));
            between.setOnAction(e -> {
                var s = list.getSelectionModel().getSelectedItems();
                if (s.size() == 2) {
                    // L'elenco va dalla più recente: si confronta dalla vecchia alla nuova.
                    var ordered = s.stream().sorted(java.util.Comparator.comparingInt(revisions::indexOf)).toList();
                    diff(app, repo, file, ordered.get(1).hash(), ordered.get(0).hash());
                } else {
                    Fx.info(title, I18n.t("repo.chooseTwo"));
                }
            });
            Button restore = new Button(I18n.t("repo.restore"));
            restore.setOnAction(e -> {
                var r = list.getSelectionModel().getSelectedItem();
                if (r != null && Fx.confirm(title, I18n.t("repo.restoreConfirm", file.getFileName(), r.toString()))) {
                    Fx.on(RepoViews.background(app.background(), () -> {
                        ObjectFiles.write(file, repo.show(r.hash(), file));
                        return file;
                    }), f -> after.run(), x -> Fx.error(title, x));
                }
            });
            RepoViews.window(I18n.t("repo.historyTitle", file.getFileName()),
                    new BorderPane(list, new ToolBar(head, between, restore), null, null, null), 800, 500);
        }, e -> Fx.error(title, e));
    }

    private static void diff(AppContext app, GitRepo repo, Path file, String from, String to) {
        String title = I18n.t("repo.history");
        Fx.on(RepoViews.background(app.background(), () -> repo.diff(from, to, file)), text -> {
            TextArea area = A11y.name(new TextArea(text.isBlank() ? I18n.t("repo.noDiff") : text), title);
            area.setEditable(false);
            area.getStyleClass().add("output");
            RepoViews.window(I18n.t("repo.historyTitle", file.getFileName()), new BorderPane(area), 900, 600);
        }, e -> Fx.error(title, e));
    }

    /** Il commit di un solo file: parte solo con il pulsante. */
    public static void commit(AppContext app, GitRepo repo, Path file) {
        String title = I18n.t("git.commit");
        TextArea message = A11y.name(new TextArea(), I18n.t("git.message"));
        message.setPrefRowCount(4);
        message.setPromptText(I18n.t("git.messagePrompt"));
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(title);
        dialog.setHeaderText(I18n.t("repo.commitFile", file.getFileName()));
        dialog.getDialogPane().setContent(message);
        ButtonType ok = new ButtonType(title, ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        dialog.getDialogPane().lookupButton(ok).disableProperty().bind(message.textProperty().isEmpty());
        if (dialog.showAndWait().filter(b -> b == ok).isEmpty()) {
            return;
        }
        String text = message.getText();
        Fx.on(RepoViews.background(app.background(), () -> {
            GitRepo.Output added = repo.add(file);
            if (!added.ok()) {
                throw new IOException(added.text());
            }
            return repo.commit(file, text);
        }), out -> GitScripts.showOutput(title, out), e -> Fx.error(title, e));
    }

    /** Unisce due file, con una base facoltativa; il risultato va nel primo. */
    public static void mergeFiles(AppContext app) {
        String title = I18n.t("repo.mergeFiles");
        File mine = pick(I18n.t("repo.mergeFiles.mine"));
        File theirs = mine == null ? null : pick(I18n.t("repo.mergeFiles.theirs"));
        if (theirs == null) {
            return;
        }
        File base = Fx.confirm(title, I18n.t("repo.mergeFiles.askBase")) ? pick(I18n.t("repo.mergeFiles.base")) : null;
        Fx.on(RepoViews.background(app.background(), () -> new String[] {
            base == null ? null : ObjectFiles.read(base.toPath()), ObjectFiles.read(mine.toPath()),
            ObjectFiles.read(theirs.toPath())}),
                texts -> MergeWindow.show(mine.getName(), texts[0], texts[1], texts[2], mine.getName(),
                        theirs.getName(), result -> Fx.on(RepoViews.background(app.background(), () -> {
                            ObjectFiles.write(mine.toPath(), result);
                            return result;
                        }), r -> { }, e -> Fx.error(title, e))),
                e -> Fx.error(title, e));
    }

    private static File pick(String title) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        return FileDialogs.open(FileDialogs.Kind.OTHER, chooser, Fx.owner());
    }
}
