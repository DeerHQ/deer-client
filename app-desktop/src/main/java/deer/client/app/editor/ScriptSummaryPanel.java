package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.sqleditor.ScriptSummary;
import deer.client.app.ui.A11y;
import java.util.function.Function;
import java.util.function.IntConsumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;

/**
 * Il riepilogo alla fine di uno script: ogni istruzione con stato, tempo e
 * righe. Un clic (o Invio) su una riga porta il cursore all'istruzione
 * nell'editor.
 */
public final class ScriptSummaryPanel extends BorderPane {
    private final TableView<ScriptSummary.Entry> table = A11y.name(new TableView<>(),
            I18n.t("exec.summary.table"));
    private final Label header = new Label();

    ScriptSummaryPanel(IntConsumer goTo) {
        getStyleClass().add("script-summary");
        ExecutionStyles.apply(this);
        header.getStyleClass().add("script-summary-header");
        table.setPlaceholder(new Label(I18n.t("exec.summary.empty")));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getColumns().add(column("#", e -> String.valueOf(e.index()), 40));
        TableColumn<ScriptSummary.Entry, String> status = column(I18n.t("exec.summary.status"), e -> switch (e.status()) {
            case OK -> I18n.t("exec.summary.ok");
            case ERROR -> I18n.t("exec.summary.error");
            case SKIPPED -> I18n.t("exec.summary.skipped");
        }, 90);
        status.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                getStyleClass().removeAll("summary-ok", "summary-error", "summary-skipped");
                ScriptSummary.Entry e = empty || getTableRow() == null ? null : getTableRow().getItem();
                setText(empty ? null : text);
                if (e != null) {
                    getStyleClass().add(switch (e.status()) {
                        case OK -> "summary-ok";
                        case ERROR -> "summary-error";
                        case SKIPPED -> "summary-skipped";
                    });
                }
            }
        });
        table.getColumns().add(status);
        table.getColumns().add(column(I18n.t("exec.summary.time"),
                e -> e.millis() < 0 ? "" : e.millis() + " ms", 90));
        table.getColumns().add(column(I18n.t("exec.summary.rows"),
                e -> e.rows() < 0 ? "" : String.valueOf(e.rows()), 80));
        table.getColumns().add(column(I18n.t("exec.summary.statement"), ScriptSummary.Entry::label, 360));
        table.getColumns().add(column(I18n.t("exec.summary.message"), ScriptSummary.Entry::message, 300));
        table.setOnMouseClicked(e -> {
            ScriptSummary.Entry entry = table.getSelectionModel().getSelectedItem();
            if (entry != null && e.getButton() == MouseButton.PRIMARY) {
                goTo.accept(entry.start());
            }
        });
        table.setOnKeyPressed(e -> {
            ScriptSummary.Entry entry = table.getSelectionModel().getSelectedItem();
            if (entry != null && e.getCode() == KeyCode.ENTER) {
                goTo.accept(entry.start());
            }
        });
        setTop(header);
        setCenter(table);
    }

    private static TableColumn<ScriptSummary.Entry, String> column(String title,
            Function<ScriptSummary.Entry, String> value, double width) {
        TableColumn<ScriptSummary.Entry, String> c = new TableColumn<>(title);
        c.setPrefWidth(width);
        c.setSortable(false);
        c.setCellValueFactory(f -> new ReadOnlyStringWrapper(f.getValue() == null ? "" : value.apply(f.getValue())));
        return c;
    }

    /**
     * Mostra il riepilogo.
     *
     * @param summary le istruzioni eseguite
     */
    public void show(ScriptSummary summary) {
        table.getItems().setAll(summary.entries());
        header.setText(I18n.t("exec.summary.header", summary.count(ScriptSummary.Status.OK),
                summary.count(ScriptSummary.Status.ERROR), summary.count(ScriptSummary.Status.SKIPPED),
                summary.totalMillis()));
    }

    /** @return la tabella, per le prove */
    public TableView<ScriptSummary.Entry> table() {
        return table;
    }
}
