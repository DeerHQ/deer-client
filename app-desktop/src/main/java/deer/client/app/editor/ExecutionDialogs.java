package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.db.ColumnInfo;
import deer.client.engine.DryRun;
import java.util.List;
import java.util.Optional;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;

/**
 * Le finestre delle protezioni prima e dopo l'esecuzione: avvisi sulle
 * stime, rete di sicurezza degli ambienti protetti, prova senza salvare e la
 * guida dei comandi dello script. Ogni finestra mostra l'SQL di cui parla.
 */
final class ExecutionDialogs {
    private ExecutionDialogs() {}

    /** Che cosa fare con una lettura senza limite da una tabella grande. */
    enum LimitChoice {
        /** Eseguire con il limite proposto. */
        ADD_LIMIT,
        /** Eseguire così com'è. */
        RUN_AS_IS,
        /** Non eseguire. */
        CANCEL
    }

    private static TextArea sqlArea(String sql) {
        TextArea area = A11y.name(new TextArea(sql), I18n.t("exec.dialog.sql"));
        area.setEditable(false);
        area.setWrapText(true);
        area.setPrefRowCount(Math.min(10, Math.max(3, sql.split("\n").length + 1)));
        area.getStyleClass().add("output");
        return area;
    }

    private static Alert alert(Alert.AlertType type, String styleClass, String title, String header) {
        Alert alert = new Alert(type);
        ExecutionStyles.style(alert);
        alert.getDialogPane().getStyleClass().add(styleClass);
        alert.setTitle(title);
        alert.setHeaderText(header);
        alert.setResizable(true);
        return alert;
    }

    /**
     * Una modifica che toccherebbe più righe della soglia.
     *
     * @param cascade apre l'effetto a catena, o {@code null} se non è un DELETE semplice
     * @return vero per eseguire
     */
    static boolean confirmAffectedRows(String sql, long estimate, long threshold, Runnable cascade) {
        Alert alert = alert(Alert.AlertType.WARNING, "exec-affected-dialog", I18n.t("exec.affected.title"),
                I18n.t("exec.affected.header", estimate, threshold));
        ButtonType run = new ButtonType(I18n.t("exec.affected.run"), ButtonBar.ButtonData.OK_DONE);
        alert.getButtonTypes().setAll(run, ButtonType.CANCEL);
        alert.getDialogPane().setContent(new VBox(8, new Label(I18n.t("exec.affected.text")), sqlArea(sql)));
        ((Button) alert.getDialogPane().lookupButton(run)).setDefaultButton(false);
        ((Button) alert.getDialogPane().lookupButton(ButtonType.CANCEL)).setDefaultButton(true);
        if (cascade != null) {
            CascadeDialog.addButton(alert, cascade);
        }
        return alert.showAndWait().filter(b -> b == run).isPresent();
    }

    /**
     * Una lettura senza limite da una tabella più grande della soglia.
     *
     * @return la scelta; chiudere la finestra vale «Annulla»
     */
    static LimitChoice askLimit(String sql, String table, long estimate, long threshold, String limited) {
        return askLimit(I18n.t("exec.limit.header", table, estimate, threshold), limited);
    }

    /**
     * Una lettura senza limite la cui stima non è arrivata in tempo.
     *
     * @return la scelta; chiudere la finestra vale «Annulla»
     */
    static LimitChoice askLimitWithoutEstimate(long seconds, String limited) {
        return askLimit(I18n.t("exec.limit.headerSlow", seconds), limited);
    }

    /**
     * Una modifica la cui stima delle righe toccate non è arrivata in tempo.
     *
     * @return vero per eseguire; chiudere la finestra vale «Annulla»
     */
    static boolean confirmWithoutEstimate(String sql, long seconds, Runnable cascade) {
        Alert alert = alert(Alert.AlertType.WARNING, "exec-affected-dialog", I18n.t("exec.affected.title"),
                I18n.t("exec.affected.headerSlow", seconds));
        ButtonType run = new ButtonType(I18n.t("exec.affected.run"), ButtonBar.ButtonData.OK_DONE);
        alert.getButtonTypes().setAll(run, ButtonType.CANCEL);
        alert.getDialogPane().setContent(new VBox(8, new Label(I18n.t("exec.affected.text")), sqlArea(sql)));
        ((Button) alert.getDialogPane().lookupButton(run)).setDefaultButton(false);
        ((Button) alert.getDialogPane().lookupButton(ButtonType.CANCEL)).setDefaultButton(true);
        if (cascade != null) {
            CascadeDialog.addButton(alert, cascade);
        }
        return alert.showAndWait().filter(b -> b == run).isPresent();
    }

    /** Che cosa fare con un DDL che può bloccare una tabella. */
    enum LockChoice {
        RUN,
        PROPOSAL,
        CANCEL
    }

    /** Un DDL in un ambiente protetto; la proposta si apre in un editor, non si esegue. */
    static LockChoice askLock(String sql, String environment, String notice, Optional<String> proposal) {
        Alert alert = alert(Alert.AlertType.WARNING, "exec-lock-dialog", I18n.t("lock.title"),
                I18n.t("lock.header", environment));
        ButtonType run = new ButtonType(I18n.t("lock.run"), ButtonBar.ButtonData.OK_DONE);
        ButtonType propose = new ButtonType(I18n.t("lock.propose"), ButtonBar.ButtonData.OTHER);
        alert.getButtonTypes().setAll(run, ButtonType.CANCEL);
        TextArea text = sqlArea(notice);
        A11y.name(text, I18n.t("lock.title"));
        text.setPrefRowCount(9);
        VBox box = new VBox(8, sqlArea(sql), text);
        if (proposal.isPresent()) {
            alert.getButtonTypes().add(1, propose);
            box.getChildren().add(sqlArea(proposal.get()));
        }
        box.setPrefWidth(700);
        alert.getDialogPane().setContent(box);
        ((Button) alert.getDialogPane().lookupButton(run)).setDefaultButton(false);
        ((Button) alert.getDialogPane().lookupButton(ButtonType.CANCEL)).setDefaultButton(true);
        ButtonType answer = alert.showAndWait().orElse(ButtonType.CANCEL);
        return answer == run ? LockChoice.RUN : answer == propose ? LockChoice.PROPOSAL : LockChoice.CANCEL;
    }

    private static LimitChoice askLimit(String header, String limited) {
        Alert alert = alert(Alert.AlertType.WARNING, "exec-limit-dialog", I18n.t("exec.limit.title"), header);
        ButtonType add = new ButtonType(I18n.t("exec.limit.add"), ButtonBar.ButtonData.OK_DONE);
        ButtonType asIs = new ButtonType(I18n.t("exec.limit.asIs"), ButtonBar.ButtonData.OTHER);
        alert.getButtonTypes().setAll(add, asIs, ButtonType.CANCEL);
        alert.getDialogPane().setContent(new VBox(8, new Label(I18n.t("exec.limit.text")), sqlArea(limited)));
        Optional<ButtonType> answer = alert.showAndWait();
        if (answer.isEmpty() || answer.get() == ButtonType.CANCEL) {
            return LimitChoice.CANCEL;
        }
        return answer.get() == add ? LimitChoice.ADD_LIMIT : LimitChoice.RUN_AS_IS;
    }

    /**
     * La rete di sicurezza: la modifica è fatta ma non confermata.
     *
     * @param count le righe toccate, -1 se il driver non lo dice
     * @param earlierChanges vero se nella transazione c'erano già modifiche non confermate
     * @return vero per il commit; chiudere la finestra vale «Rollback»
     */
    static boolean askCommit(String connection, String environment, String sql, long count,
            boolean earlierChanges) {
        Alert alert = alert(Alert.AlertType.CONFIRMATION, "exec-safety-net-dialog", I18n.t("exec.safety.title"),
                count >= 0 ? I18n.t("exec.safety.header", count, connection, environment)
                        : I18n.t("exec.safety.headerUnknown", connection, environment));
        ButtonType commit = new ButtonType("Commit", ButtonBar.ButtonData.OK_DONE);
        ButtonType rollback = new ButtonType("Rollback", ButtonBar.ButtonData.CANCEL_CLOSE);
        alert.getButtonTypes().setAll(commit, rollback);
        VBox box = new VBox(8, new Label(I18n.t("exec.safety.text")), sqlArea(sql));
        if (earlierChanges) {
            Label earlier = new Label(I18n.t("exec.safety.earlier"));
            earlier.setWrapText(true);
            box.getChildren().add(earlier);
        }
        alert.getDialogPane().setContent(box);
        ((Button) alert.getDialogPane().lookupButton(commit)).setDefaultButton(false);
        ((Button) alert.getDialogPane().lookupButton(rollback)).setDefaultButton(true);
        return alert.showAndWait().filter(b -> b == commit).isPresent();
    }

    /**
     * Prima della prova senza salvare: le istruzioni che girano e poi si annullano.
     *
     * @return vero per provare
     */
    static boolean confirmDryRun(List<String> statements) {
        Alert alert = alert(Alert.AlertType.CONFIRMATION, "exec-dry-run-confirm", I18n.t("exec.dryRun.title"),
                I18n.t("exec.dryRun.confirmHeader"));
        alert.getDialogPane().setContent(new VBox(8, new Label(I18n.t("exec.dryRun.confirmText")),
                sqlArea(String.join(";\n", statements))));
        return alert.showAndWait().filter(b -> b == ButtonType.OK).isPresent();
    }

    /** Quante righe ha toccato la prova; se di un'istruzione non si sa, lo dice invece di dare un totale. */
    static String affected(DryRun.Outcome outcome) {
        return outcome.complete() ? I18n.t("exec.dryRun.affected", outcome.affected())
                : outcome.affected() > 0 ? I18n.t("exec.dryRun.atLeast", outcome.affected())
                        : I18n.t("exec.dryRun.unknown");
    }

    /** L'esito della prova, già annullata. */
    static void showDryRun(DryRun.Outcome outcome) {
        Alert alert = alert(Alert.AlertType.INFORMATION, "dry-run-dialog", I18n.t("exec.dryRun.title"),
                I18n.t("exec.dryRun.resultHeader"));
        Label count = new Label(affected(outcome));
        count.getStyleClass().add("dry-run-count");
        StringBuilder steps = new StringBuilder();
        for (DryRun.Step s : outcome.steps()) {
            steps.append(s.count() >= 0 ? I18n.t("editor.updated", s.count())
                            : I18n.t(s.unknown() ? "exec.dryRun.unknown" : "editor.done"))
                    .append("  ·  ").append(firstLine(s.sql())).append('\n');
        }
        steps.append(I18n.t("exec.dryRun.elapsed", outcome.elapsed().toMillis()));
        VBox box = new VBox(8, count, new Label(I18n.t("exec.dryRun.rolledBack")), sqlArea(steps.toString()));
        if (outcome.before().isPresent() || outcome.after().isPresent()) {
            TabPane tabs = new TabPane();
            tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
            outcome.before().ifPresent(b -> tabs.getTabs().add(new Tab(I18n.t("exec.dryRun.before",
                    b.rows().size()) + (b.truncated() ? "+" : ""), grid(b))));
            outcome.after().ifPresent(a -> tabs.getTabs().add(new Tab(I18n.t("exec.dryRun.after",
                    a.rows().size()) + (a.truncated() ? "+" : ""), grid(a))));
            tabs.setPrefHeight(300);
            box.getChildren().add(tabs);
        } else if (outcome.target().isEmpty()) {
            box.getChildren().add(new Label(I18n.t("exec.dryRun.noSnapshot")));
        }
        box.setPrefWidth(760);
        alert.getDialogPane().setContent(box);
        alert.showAndWait();
    }

    /** I comandi del client che si scrivono negli script. */
    static void showCommandsHelp() {
        Alert alert = alert(Alert.AlertType.INFORMATION, "exec-commands-help", I18n.t("exec.commands.title"),
                I18n.t("exec.commands.header"));
        TextArea text = sqlArea(I18n.t("exec.commands.text"));
        text.setPrefRowCount(14);
        alert.getDialogPane().setContent(text);
        alert.showAndWait();
    }

    static TableView<List<Object>> grid(DryRun.Snapshot snapshot) {
        TableView<List<Object>> table = A11y.name(new TableView<>(), I18n.t("exec.dryRun.grid"));
        List<ColumnInfo> columns = snapshot.columns();
        for (int i = 0; i < columns.size(); i++) {
            int index = i;
            TableColumn<List<Object>, String> c = new TableColumn<>(columns.get(i).label());
            c.setCellValueFactory(f -> {
                Object v = f.getValue() == null || index >= f.getValue().size() ? null : f.getValue().get(index);
                return new ReadOnlyStringWrapper(v == null ? "NULL" : String.valueOf(v));
            });
            table.getColumns().add(c);
        }
        table.getItems().setAll(snapshot.rows());
        table.setPlaceholder(new Label(I18n.t("exec.dryRun.noRows")));
        return table;
    }

    private static String firstLine(String sql) {
        return deer.client.app.ui.OneLine.of(sql, 100);
    }
}
