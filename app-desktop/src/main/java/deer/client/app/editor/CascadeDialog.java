package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.engine.BoundStatement;
import deer.client.engine.CascadeCount;
import deer.client.engine.DatabaseSession;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.VBox;

/** La finestra «Effetto a catena» di un DELETE: conta con sole letture e mostra l'albero. */
public final class CascadeDialog {
    private CascadeDialog() {}

    /** Apre la finestra e conta in sottofondo. */
    public static void show(Supplier<CompletableFuture<DatabaseSession>> session, List<BoundStatement> deletes) {
        if (deletes.isEmpty()) {
            Fx.error(I18n.t("cascade.title"), I18n.t("cascade.noDeletes"));
            return;
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("cascade.title"));
        dialog.setHeaderText(I18n.t("cascade.counting"));
        dialog.setResizable(true);
        TreeView<String> tree = A11y.name(new TreeView<>(), I18n.t("cascade.title"));
        tree.setPrefSize(640, 340);
        Label notes = new Label();
        notes.setWrapText(true);
        dialog.getDialogPane().getStyleClass().add("cascade-dialog");
        dialog.getDialogPane().setContent(new VBox(8, tree, notes));
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        Fx.on(session.get().thenCompose(s -> CascadeCount.run(s, deletes, CascadeCount.Limits.DEFAULT)
                .thenApply(report -> new Counted(report, s.transactionPending()))), counted -> {
            CascadeCount.Report report = counted.report();
            dialog.setHeaderText(I18n.t(report.blocked() ? "cascade.blocked" : "cascade.done"));
            fill(tree, report);
            StringBuilder text = new StringBuilder();
            if (report.truncated()) {
                text.append(I18n.t("cascade.stopped")).append('\n');
            }
            if (report.triggersUnknown()) {
                text.append(I18n.t("cascade.triggersUnknown")).append('\n');
            }
            if (counted.pending()) {
                text.append(I18n.t("cascade.transaction")).append('\n');
            }
            notes.setText(text.append(I18n.t("cascade.hidden")).toString());
        }, e -> dialog.setHeaderText(I18n.t("cascade.failed", Fx.message(e))));
        dialog.show();
    }

    /** Una conferma con il pulsante dell'effetto a catena; il predefinito è «Annulla». */
    public static boolean confirm(String title, String text,
            Supplier<CompletableFuture<DatabaseSession>> session, List<BoundStatement> deletes) {
        javafx.scene.control.Alert alert = new javafx.scene.control.Alert(
                javafx.scene.control.Alert.AlertType.CONFIRMATION, text, ButtonType.OK, ButtonType.CANCEL);
        alert.initOwner(Fx.owner());
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.setResizable(true);
        ((Button) alert.getDialogPane().lookupButton(ButtonType.OK)).setDefaultButton(false);
        ((Button) alert.getDialogPane().lookupButton(ButtonType.CANCEL)).setDefaultButton(true);
        addButton(alert, () -> show(session, deletes));
        return alert.showAndWait().filter(b -> b == ButtonType.OK).isPresent();
    }

    /** Aggiunge a una conferma il pulsante che apre la finestra senza chiuderla. */
    public static void addButton(Dialog<ButtonType> confirm, Runnable open) {
        ButtonType type = new ButtonType(I18n.t("cascade.menu"), ButtonBar.ButtonData.LEFT);
        confirm.getDialogPane().getButtonTypes().add(type);
        Button button = (Button) confirm.getDialogPane().lookupButton(type);
        button.addEventFilter(ActionEvent.ACTION, e -> {
            e.consume();
            open.run();
        });
    }

    private record Counted(CascadeCount.Report report, boolean pending) {}

    private static String rows(CascadeCount.Entry e) {
        if (e.rows() == CascadeCount.NOT_COUNTED) {
            return I18n.t("cascade.notCounted");
        }
        String n = Long.toString(e.rows());
        return e.complete() ? n : I18n.t("cascade.atLeast", n);
    }

    private static String text(CascadeCount.Entry e) {
        String key = switch (e.effect()) {
            case DELETE -> "cascade.deleted";
            case SET_NULL -> "cascade.nulled";
            case SET_DEFAULT -> "cascade.defaulted";
            case BLOCK -> "cascade.blocks";
        };
        return I18n.t(key, e.table(), rows(e), e.constraint());
    }

    private static void fill(TreeView<String> tree, CascadeCount.Report report) {
        TreeItem<String> top = new TreeItem<>();
        // Le voci arrivano con il padre prima dei figli, livello per livello.
        Deque<CascadeCount.Entry> waiting = new ArrayDeque<>(report.entries().stream()
                .sorted(java.util.Comparator.comparingInt(CascadeCount.Entry::depth)).toList());
        java.util.Map<String, TreeItem<String>> byTable = new java.util.HashMap<>();
        java.util.Map<String, TreeItem<String>> updated = new java.util.HashMap<>();
        for (CascadeCount.Entry e : waiting) {
            TreeItem<String> item = new TreeItem<>(text(e));
            item.setExpanded(true);
            byTable.getOrDefault(e.parent(), updated.getOrDefault(e.parent(), top)).getChildren().add(item);
            if (e.effect() == CascadeCount.Effect.DELETE) {
                byTable.putIfAbsent(e.table(), item);
            } else if (e.effect() != CascadeCount.Effect.BLOCK) {
                updated.putIfAbsent(e.table(), item);
            }
        }
        if (!report.triggers().isEmpty()) {
            TreeItem<String> triggers = new TreeItem<>(I18n.t("cascade.triggers"));
            triggers.setExpanded(true);
            report.triggers().forEach(t -> triggers.getChildren().add(new TreeItem<>(I18n.t("cascade.trigger",
                    t.name(), t.table(), t.timing() == null ? "" : t.timing(), t.event() == null ? "" : t.event()))));
            top.getChildren().add(triggers);
        }
        tree.setShowRoot(false);
        tree.setRoot(top);
    }
}
