package deer.client.app.recovery;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.db.MetaNode;
import deer.client.db.Recovery;
import deer.client.engine.DatabaseSession;
import deer.client.engine.RecoveryReads;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** Le modifiche di una tabella cercate nei redo, con l'SQL inverso da aprire nell'editor senza eseguirlo. */
final class RedoDialog {
    private static final int MAX = 500;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private RedoDialog() {}

    static void show(DatabaseSession session, Recovery recovery, MetaNode node, Consumer<String> editor, Stage owner) {
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES);
        TextField from = field("recovery.redo.from", TIME.format(now.minusHours(1)));
        TextField to = field("recovery.redo.to", TIME.format(now.plusMinutes(1)));
        TextField user = field("recovery.redo.user", "");
        TableView<Recovery.RedoChange> table = A11y.name(new TableView<>(), I18n.t("recovery.redo"));
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        column(table, "recovery.redo.time", Recovery.RedoChange::time);
        column(table, "recovery.redo.user", Recovery.RedoChange::user);
        column(table, "recovery.redo.operation", Recovery.RedoChange::operation);
        column(table, "recovery.redo.sql", Recovery.RedoChange::redo);
        TextArea detail = A11y.name(new TextArea(), I18n.t("recovery.redo.sql"));
        detail.setEditable(false);
        detail.setPrefRowCount(5);
        detail.setWrapText(true);
        table.getSelectionModel().selectedItemProperty().addListener((o, a, c) -> detail.setText(c == null ? ""
                : c.redo() + "\n" + c.undo()));
        Label note = new Label(I18n.t("recovery.redo.note"));
        note.setWrapText(true);
        Button search = new Button(I18n.t("recovery.redo.search"));
        search.setDefaultButton(true);
        Button inverse = new Button(I18n.t("recovery.redo.inverse"));
        inverse.setOnAction(e -> {
            // L'inverso si applica dalla modifica più recente alla più vecchia.
            var chosen = new java.util.ArrayList<>(table.getSelectionModel().getSelectedItems());
            java.util.Collections.reverse(chosen);
            String script = chosen.stream().map(Recovery.RedoChange::undo).filter(s -> !s.isBlank())
                    .collect(java.util.stream.Collectors.joining("\n"));
            if (script.isEmpty()) {
                note.setText(I18n.t("recovery.redo.noInverse"));
            } else {
                editor.accept(script + "\n");
            }
        });
        search.setOnAction(e -> {
            Recovery.RedoFilter filter;
            try {
                ZoneOffset offset = ZoneId.systemDefault().getRules().getOffset(LocalDateTime.now());
                var start = LocalDateTime.parse(from.getText().strip(), TIME).atZone(ZoneId.systemDefault());
                var end = LocalDateTime.parse(to.getText().strip(), TIME).atZone(ZoneId.systemDefault());
                filter = new Recovery.RedoFilter(node.schema(), node.name(), user.getText(), start.toInstant(),
                        end.toInstant(), offset);
            } catch (DateTimeParseException x) {
                note.setText(I18n.t("recovery.redo.badTime"));
                return;
            }
            search.setDisable(true);
            note.setText(I18n.t("recovery.reading"));
            Fx.on(RecoveryReads.read(session, c -> {
                // I letterali vanno nel fuso del server, non in quello di questo computer.
                var server = recovery.table(c, session.plugin(), node).offset();
                return recovery.redo(c, new Recovery.RedoFilter(filter.schema(), filter.table(), filter.user(),
                        filter.from(), filter.to(), server), MAX);
            }), result -> {
                search.setDisable(false);
                table.getItems().setAll(result.changes());
                String text = I18n.t("recovery.redo.found", result.changes().size());
                if (!result.supplemental()) {
                    text += "\n" + I18n.t("recovery.redo.noSupplemental");
                }
                if (!result.complete()) {
                    text += "\n" + I18n.t("recovery.redo.incomplete");
                }
                if (result.truncated()) {
                    text += "\n" + I18n.t("recovery.redo.truncated", MAX);
                }
                note.setText(text);
            }, x -> {
                search.setDisable(false);
                note.setText(Fx.message(x) + "\n" + I18n.t("recovery.redo.permissions"));
            });
        });
        FlowPane bar = new FlowPane(8, 6, new Label(I18n.t("recovery.redo.from")), from,
                new Label(I18n.t("recovery.redo.to")), to, new Label(I18n.t("recovery.redo.user")), user, search,
                inverse);
        VBox root = new VBox(8, bar, table, detail, note);
        root.setPadding(new Insets(12));
        root.getStyleClass().add("tool-window");
        VBox.setVgrow(table, Priority.ALWAYS);
        Scene scene = new Scene(root, 900, 560);
        scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        Stage stage = new Stage();
        stage.initOwner(owner);
        stage.setScene(scene);
        stage.setTitle(I18n.t("recovery.redo") + " · " + node.name());
        stage.show();
    }

    private static TextField field(String key, String value) {
        TextField field = A11y.name(new TextField(value), I18n.t(key));
        field.setPrefColumnCount(14);
        return field;
    }

    private static void column(TableView<Recovery.RedoChange> table, String key,
            Function<Recovery.RedoChange, String> value) {
        TableColumn<Recovery.RedoChange, String> column = new TableColumn<>(I18n.t(key));
        column.setCellValueFactory(c -> new ReadOnlyStringWrapper(value.apply(c.getValue())));
        column.setPrefWidth(key.endsWith("sql") ? 480 : 130);
        table.getColumns().add(column);
    }
}
