package deer.client.app.repo;

import deer.client.app.Fx;
import deer.client.app.ui.A11y;
import deer.client.app.ui.PlainCodeArea;
import deer.client.sqltools.diff.LineDiff;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;

/** Ciò che le finestre del repository hanno in comune: la finestra, il lavoro in background, le differenze. */
final class RepoViews {
    private RepoViews() {}

    /** La connessione dei metadati del profilo, che si apre se serve. */
    static CompletableFuture<deer.client.engine.MetadataService> metadata(deer.client.app.AppContext app,
            deer.client.core.ConnectionProfile profile) {
        return app.sessions().connect(profile).thenApply(s -> {
            try {
                return s.metadata();
            } catch (deer.client.db.DatabaseException e) {
                throw new CompletionException(e);
            }
        });
    }

    static <T> CompletableFuture<T> background(Executor background, Callable<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return work.call();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, background);
    }

    static Stage window(String title, Parent content, double width, double height) {
        Stage stage = new Stage();
        content.getStyleClass().add("tool-window");
        Scene scene = new Scene(content, width, height);
        Window main = Fx.mainWindow();
        if (main != null && main.getScene() != null) {
            scene.getStylesheets().addAll(main.getScene().getStylesheets());
            stage.initOwner(main);
        }
        stage.setScene(scene);
        stage.setTitle(title);
        stage.show();
        return stage;
    }

    /** Due testi affiancati, con le righe tolte, aggiunte e cambiate colorate. */
    static final class Diff extends SplitPane {
        private final Label leftName = new Label();
        private final Label rightName = new Label();
        private final CodeArea left = area();
        private final CodeArea right = area();

        Diff() {
            VirtualizedScrollPane<CodeArea> l = new VirtualizedScrollPane<>(left);
            VirtualizedScrollPane<CodeArea> r = new VirtualizedScrollPane<>(right);
            l.estimatedScrollYProperty().bindBidirectional(r.estimatedScrollYProperty());
            VBox.setVgrow(l, Priority.ALWAYS);
            VBox.setVgrow(r, Priority.ALWAYS);
            getItems().addAll(new VBox(4, leftName, l), new VBox(4, rightName, r));
        }

        private static CodeArea area() {
            CodeArea a = new PlainCodeArea();
            deer.client.app.QuietCaret.install(a);
            a.setEditable(false);
            a.getStyleClass().addAll("sql-editor", "sql-diff");
            return a;
        }

        void show(String nameLeft, String textLeft, String nameRight, String textRight) {
            leftName.setText(nameLeft);
            rightName.setText(nameRight);
            A11y.name(left, nameLeft);
            A11y.name(right, nameRight);
            List<String> a = new ArrayList<>();
            List<String> b = new ArrayList<>();
            List<String> as = new ArrayList<>();
            List<String> bs = new ArrayList<>();
            for (LineDiff.Row row : LineDiff.compare(textLeft == null ? "" : textLeft,
                    textRight == null ? "" : textRight).rows()) {
                a.add(row.left());
                b.add(row.right());
                as.add(switch (row.kind()) {
                    case EQUAL -> "";
                    case DELETED -> "diff-deleted";
                    case INSERTED -> "diff-filler";
                    case CHANGED -> "diff-changed";
                });
                bs.add(switch (row.kind()) {
                    case EQUAL -> "";
                    case DELETED -> "diff-filler";
                    case INSERTED -> "diff-inserted";
                    case CHANGED -> "diff-changed";
                });
            }
            fill(left, a, as);
            fill(right, b, bs);
        }

        private static void fill(CodeArea area, List<String> lines, List<String> styles) {
            area.replaceText(String.join("\n", lines));
            for (int i = 0; i < styles.size() && i < area.getParagraphs().size(); i++) {
                if (!styles.get(i).isEmpty()) {
                    area.setParagraphStyle(i, List.of(styles.get(i)));
                }
            }
            area.moveTo(0);
            area.showParagraphAtTop(0);
            deer.client.app.ui.DiffMarks.apply(area);
        }
    }
}
