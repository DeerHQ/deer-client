package deer.client.app.repo;

import deer.client.engine.ObjectState;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.GitRepo;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Label;
import javafx.scene.control.ToolBar;

/**
 * Nella pagina Sorgente di un oggetto di uno schema collegato: chi ci sta
 * lavorando e fino a quando, «Ci sto lavorando» e «Libera». Dopo un
 * salvataggio riuscito propone di aggiornare il file e di preparare il commit.
 */
public final class WorkingBanner extends ToolBar {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final MetaNode node;
    private final RepoLinks links;
    private final Label label = new Label();
    private final Button mine = new Button(I18n.t("repo.working"));
    private final Button release = new Button(I18n.t("repo.release"));
    private Path folder;

    private record State(Path folder, WorkingMarks.Mark mark) {}

    public WorkingBanner(AppContext app, ConnectionProfile profile, MetaNode node) {
        this.app = app;
        this.profile = profile;
        this.node = node;
        this.links = new RepoLinks(app.platform().directories().data());
        getItems().addAll(label, mine, release);
        mine.setOnAction(e -> mark());
        release.setOnAction(e -> Fx.on(RepoViews.background(app.background(), () -> {
            WorkingMarks.clear(folder, node);
            return node;
        }), n -> refresh(), x -> Fx.error(I18n.t("repo.release"), x)));
        setVisible(false);
        setManaged(false);
    }

    static String format(Instant until) {
        return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())
                .format(until);
    }

    /** Rilegge la segnalazione; senza cartella collegata la barra non c'è. */
    public void refresh() {
        Fx.on(RepoViews.background(app.background(), () -> {
            Path dir = links.folder(profile, node).orElse(null);
            return new State(dir, dir == null ? null : WorkingMarks.read(dir, node, Instant.now()).orElse(null));
        }), s -> {
            folder = s.folder();
            setVisible(folder != null);
            setManaged(folder != null);
            label.setText(s.mark() == null ? I18n.t("repo.nobody")
                    : I18n.t("repo.workingBy", s.mark().who(), format(s.mark().until())));
            release.setDisable(s.mark() == null);
        }, e -> org.slf4j.LoggerFactory.getLogger(WorkingBanner.class).warn("Segnalazione: {}", e.getMessage()));
    }

    private void mark() {
        ChoiceDialog<Integer> d = new ChoiceDialog<>(8, List.of(1, 4, 8, 24, 72));
        d.initOwner(Fx.owner());
        d.setTitle(I18n.t("repo.working"));
        d.setHeaderText(I18n.t("repo.workingHours"));
        d.showAndWait().ifPresent(hours -> Fx.on(RepoViews.background(app.background(), () -> {
            String who = GitRepo.find(folder).map(r -> {
                try {
                    return r.userName();
                } catch (java.io.IOException e) {
                    return "";
                }
            }).filter(n -> !n.isBlank()).orElse(System.getProperty("user.name"));
            return WorkingMarks.set(folder, node,
                    new WorkingMarks.Mark(who, Instant.now().plusSeconds(hours * 3600L)));
        }), file -> {
            refresh();
            // I colleghi la vedono dopo commit e invio, che partono solo se li chiede l'utente.
            Fx.info(I18n.t("repo.working"), I18n.t("repo.workingShare", file));
        }, e -> Fx.error(I18n.t("repo.working"), e)));
    }

    private record Saved(Path folder, Path file, String text, String database) {}

    /** Dopo un salvataggio riuscito: se il file dell'oggetto è diverso, propone di aggiornarlo. */
    public void saved() {
        var read = RepoViews.metadata(app, profile).thenCompose(md -> md.definition(node));
        Fx.on(read.thenCompose(d -> RepoViews.background(app.background(), () -> {
            Path dir = links.folder(profile, node).orElse(null);
            if (dir == null) {
                return null;
            }
            Path file = dir.resolve(ObjectFiles.relativePath(node));
            return new Saved(dir, file, ObjectFiles.read(file), d.text());
        })), s -> {
            String database = s == null ? null : ObjectState.normalize(s.database());
            if (s != null && !database.equals(ObjectState.normalize(s.text()))) {
                propose(s, database);
            }
        }, e -> Fx.error(I18n.t("repo.link"), e));
    }

    private void propose(Saved s, String database) {
        RepoViews.Diff diff = new RepoViews.Diff();
        diff.show(I18n.t("repo.inFile"), s.text(), I18n.t("repo.inDatabase"), database);
        diff.setPrefSize(800, 400);
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dialog = new javafx.scene.control.Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("repo.updateFile"));
        dialog.setHeaderText(I18n.t("repo.updateFileHeader", s.file()));
        dialog.setResizable(true);
        dialog.getDialogPane().setContent(diff);
        var ok = new javafx.scene.control.ButtonType(I18n.t("repo.updateFile"),
                javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, javafx.scene.control.ButtonType.CANCEL);
        if (dialog.showAndWait().filter(b -> b == ok).isEmpty()) {
            return;
        }
        Fx.on(RepoViews.background(app.background(), () -> {
            ObjectFiles.write(s.file(), database);
            links.setBase(profile, s.file(), s.database(), database);
            return GitRepo.find(s.folder());
        }), repo -> repo.ifPresent(r -> RepoDialogs.commit(app, r, s.file())),
                e -> Fx.error(I18n.t("repo.updateFile"), e));
    }
}
