package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.repo.RepoDialogs;
import deer.client.app.ui.A11y;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.VBox;

/**
 * Git nel pannello degli script: se la cartella degli script è in un
 * repository Git, i file cambiati hanno un segno (M, A, D, ?) e un menu fa
 * commit, pull e push con la CLI {@code git}. Le credenziali restano a git e
 * ai suoi credential helper.
 */
public final class GitScripts {
    private final AppContext app;
    private volatile GitRepo repo;
    private volatile Map<Path, GitRepo.Mark> status = Map.of();
    private volatile Path folder;
    private volatile Path real;

    public GitScripts(AppContext app) {
        this.app = app;
    }

    /** Il repository della cartella, se c'è. */
    public Optional<GitRepo> repo() {
        return Optional.ofNullable(repo);
    }

    /** Rilegge lo stato fuori dal thread dell'interfaccia; poi {@code redraw} sul thread JavaFX. */
    public void refresh(Path scripts, Runnable redraw) {
        Fx.on(CompletableFuture.supplyAsync(() -> {
            Optional<GitRepo> r = GitRepo.find(scripts);
            if (r.isEmpty()) {
                return new Loaded(null, Map.of(), scripts, scripts);
            }
            try {
                Path realFolder = scripts.toRealPath();
                return new Loaded(r.get(), r.get().status(realFolder), scripts, realFolder);
            } catch (IOException e) {
                return new Loaded(r.get(), Map.of(), scripts, scripts);
            }
        }, app.background()), l -> {
            repo = l.repo();
            status = l.status();
            folder = l.folder();
            real = l.real();
            redraw.run();
        }, e -> { });
    }

    private record Loaded(GitRepo repo, Map<Path, GitRepo.Mark> status, Path folder, Path real) {}

    /** Il segno Git di un file o di una cartella del pannello, o null. */
    public Label mark(Path p) {
        if (repo == null || folder == null || p == null) {
            return null;
        }
        // Si chiama per ogni riga disegnata: niente disco. Le voci del pannello stanno nella cartella,
        // salvo quelle dell'elenco di prima quando la cartella è appena cambiata.
        Path target = p.startsWith(folder) ? real.resolve(folder.relativize(p)) : p;
        Optional<GitRepo.Mark> m = GitRepo.markOf(status, target);
        if (m.isEmpty()) {
            return null;
        }
        Label l = new Label(m.get().sign());
        l.getStyleClass().addAll("git-mark", "git-" + m.get().name().toLowerCase(java.util.Locale.ROOT));
        l.setTooltip(new Tooltip(label(m.get())));
        return l;
    }

    private static String label(GitRepo.Mark m) {
        return switch (m) {
            case MODIFIED -> I18n.t("git.mark.modified");
            case ADDED -> I18n.t("git.mark.added");
            case DELETED -> I18n.t("git.mark.deleted");
            case RENAMED -> I18n.t("git.mark.renamed");
            case UNTRACKED -> I18n.t("git.mark.untracked");
            case CONFLICT -> I18n.t("git.mark.conflict");
        };
    }

    /** Il menu Git della barra del pannello: commit, pull, push. */
    public MenuButton menu(Supplier<Path> scripts, Runnable afterChange, Supplier<Optional<Path>> selected,
            Function<Path, List<String>> unsaved, Consumer<Path> useScripts) {
        MenuButton menu = new MenuButton("Git");
        A11y.name(menu, I18n.t("git.menu"));
        MenuItem commit = new MenuItem(I18n.t("git.commit"));
        MenuItem pull = new MenuItem(I18n.t("git.pull"));
        MenuItem push = new MenuItem(I18n.t("git.push"));
        commit.setOnAction(e -> commit(scripts.get(), afterChange));
        pull.setOnAction(e -> run(I18n.t("git.pull"), r -> r.pull(), afterChange));
        push.setOnAction(e -> run(I18n.t("git.push"), r -> r.push(), afterChange));
        MenuItem clone = new MenuItem(I18n.t("repo.clone"));
        MenuItem init = new MenuItem(I18n.t("repo.init"));
        MenuItem switchBranch = new MenuItem(I18n.t("repo.switch"));
        MenuItem newBranch = new MenuItem(I18n.t("repo.newBranch"));
        MenuItem history = new MenuItem(I18n.t("repo.history"));
        MenuItem merge = new MenuItem(I18n.t("repo.mergeFiles"));
        clone.setOnAction(e -> RepoDialogs.cloneRepository(app, useScripts));
        init.setOnAction(e -> RepoDialogs.init(app, useScripts));
        switchBranch.setOnAction(e -> RepoDialogs.branch(app, repo, false, unsaved, afterChange));
        newBranch.setOnAction(e -> RepoDialogs.branch(app, repo, true, unsaved, afterChange));
        history.setOnAction(e -> selected.get().ifPresentOrElse(
                f -> RepoDialogs.history(app, repo, f, afterChange),
                () -> Fx.info(I18n.t("repo.history"), I18n.t("repo.chooseFile"))));
        merge.setOnAction(e -> RepoDialogs.mergeFiles(app));
        menu.setOnShowing(e -> {
            boolean has = repo != null;
            commit.setDisable(!has);
            pull.setDisable(!has);
            push.setDisable(!has);
            switchBranch.setDisable(!has);
            newBranch.setDisable(!has);
            history.setDisable(!has);
        });
        menu.getItems().addAll(commit, pull, push, new SeparatorMenuItem(), switchBranch, newBranch, history,
                new SeparatorMenuItem(), clone, init, merge);
        return menu;
    }

    @FunctionalInterface
    interface GitCall {
        GitRepo.Output call(GitRepo repo) throws IOException;
    }

    private void run(String title, GitCall call, Runnable afterChange) {
        GitRepo r = repo;
        if (r == null) {
            Fx.error(title, I18n.t("git.notRepo"));
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return call.call(r);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, app.background()), out -> {
            showOutput(title, out);
            afterChange.run();
        }, e -> Fx.error(title, e));
    }

    /** Il commit: lo stato, il messaggio e, dopo, ciò che git ha scritto. */
    private void commit(Path scripts, Runnable afterChange) {
        GitRepo r = repo;
        if (r == null) {
            Fx.error(I18n.t("git.commit"), I18n.t("git.notRepo"));
            return;
        }
        // «git status» legge tutta la cartella: fuori dal thread JavaFX.
        Fx.on(ScriptFiles.submit(app.background(), () -> r.shortStatus(scripts.toRealPath()).text()),
                changes -> commit(r, changes, scripts, afterChange), e -> Fx.error(I18n.t("git.commit"), e));
    }

    private void commit(GitRepo r, String changes, Path scripts, Runnable afterChange) {
        if (changes.isBlank()) {
            Fx.info(I18n.t("git.commit"), I18n.t("git.nothing"));
            return;
        }
        TextArea files = A11y.name(new TextArea(changes), I18n.t("git.changes"));
        files.setEditable(false);
        files.setPrefRowCount(8);
        files.getStyleClass().add("output");
        TextArea message = A11y.name(new TextArea(), I18n.t("git.message"));
        message.setPrefRowCount(4);
        message.setPromptText(I18n.t("git.messagePrompt"));
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("git.commit"));
        dialog.setHeaderText(I18n.t("git.commitHeader", r.root()));
        dialog.getDialogPane().setContent(new VBox(8, new Label(I18n.t("git.changes")), files,
                new Label(I18n.t("git.message")), message));
        ButtonType ok = new ButtonType(I18n.t("git.commit"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        dialog.getDialogPane().lookupButton(ok).disableProperty().bind(message.textProperty().isEmpty());
        if (dialog.showAndWait().filter(b -> b == ok).isEmpty()) {
            return;
        }
        String text = message.getText();
        run(I18n.t("git.commit"), g -> g.commit(scripts.toRealPath(), text), afterChange);
    }

    /** Ciò che git ha scritto, in una finestra. */
    public static void showOutput(String title, GitRepo.Output out) {
        TextArea text = new TextArea(out.text().isBlank() ? "✓" : out.text());
        text.setEditable(false);
        text.setPrefRowCount(10);
        text.getStyleClass().add("output");
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(title);
        dialog.setHeaderText(out.ok() ? I18n.t("git.ok") : I18n.t("git.failed"));
        dialog.getDialogPane().setContent(text);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.show();
    }
}
