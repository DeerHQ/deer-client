package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.ServerQueryHistory;
import deer.client.db.admin.ServerQueryHistory.Settings;
import deer.client.db.admin.ServerQueryHistory.State;
import deer.client.db.admin.ServerQueryHistory.Status;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javafx.beans.Observable;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;

/** Il modulo che accende e regola la raccolta: l'SQL si vede prima e parte solo dopo la conferma. */
final class QueryHistorySettings {
    private QueryHistorySettings() {}

    static AdminRunDialog show(AppContext app, ConnectionProfile profile, ServerQueryHistory history, Status current,
            Settings start, Consumer<String> openInEditor, Runnable done) {
        CheckBox enabled = new CheckBox(I18n.t("qhist.set.enabled"));
        enabled.setSelected(start.enabled());
        CheckBox write = new CheckBox(I18n.t("qhist.set.readWrite"));
        write.setSelected(start.readWrite());
        CheckBox waits = new CheckBox(I18n.t("qhist.set.waits"));
        waits.setSelected(start.waits());
        waits.setDisable(!history.waits(current));
        ComboBox<String> capture = new ComboBox<>();
        capture.getItems().addAll("AUTO", "ALL", "NONE");
        if (history.customCapture(current)) {
            capture.getItems().add("CUSTOM");
        }
        capture.setValue(capture.getItems().contains(start.captureMode()) ? start.captureMode() : "AUTO");
        ComboBox<Integer> interval = new ComboBox<>();
        interval.getItems().addAll(1, 5, 10, 15, 30, 60, 1440);
        interval.setValue(start.intervalMinutes());
        TextField size = new TextField(String.valueOf(start.maxStorageMb()));
        TextField flush = new TextField(String.valueOf(start.flushSeconds()));
        TextField days = new TextField(String.valueOf(start.retentionDays()));
        List<TextField> policy = start.capturePolicy().stream().map(v -> new TextField(String.valueOf(v))).toList();

        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        grid.add(enabled, 0, 0, 2, 1);
        grid.add(write, 0, 1, 2, 1);
        int row = 2;
        row = row(grid, row, "qhist.set.capture", capture);
        row = row(grid, row, "qhist.set.size", size);
        row = row(grid, row, "qhist.set.flush", flush);
        row = row(grid, row, "qhist.set.interval", interval);
        row = row(grid, row, "qhist.set.days", days);
        grid.add(waits, 0, row++, 2, 1);
        String[] keys = {"qhist.set.policyRuns", "qhist.set.policyCompile", "qhist.set.policyCpu",
                "qhist.set.policyHours"};
        for (int i = 0; i < keys.length; i++) {
            policy.get(i).disableProperty().bind(capture.valueProperty().isNotEqualTo("CUSTOM"));
            row = row(grid, row, keys[i], policy.get(i));
        }

        List<Observable> changes = new ArrayList<>(List.of(enabled.selectedProperty(), write.selectedProperty(),
                waits.selectedProperty(), capture.valueProperty(), interval.valueProperty(), size.textProperty(),
                flush.textProperty(), days.textProperty()));
        policy.forEach(f -> changes.add(f.textProperty()));
        String title = I18n.t("qhist.set.title");
        return AdminRunDialog.show(app, profile, new AdminRunDialog.Request(title, I18n.t("qhist.set.header"), grid,
                () -> history.configure(new Settings(enabled.isSelected(), write.isSelected(), capture.getValue(),
                        number(size), number(flush), interval.getValue(), number(days), waits.isSelected(),
                        policy.stream().map(QueryHistorySettings::number).toList()), current),
                changes), openInEditor, done);
    }

    /** I valori da cui parte il modulo: quelli del server, o quelli consigliati se è spenta. */
    static Settings from(ServerQueryHistory history, Status s) {
        boolean off = s.actual() == State.OFF;
        boolean full = QueryHistoryText.full(s);
        int size = off || s.maxMb() <= 0 ? 1000 : (int) Math.min(Integer.MAX_VALUE, full ? s.maxMb() * 2 : s.maxMb());
        String mode = s.captureMode() == null || off ? "AUTO" : s.captureMode();
        return new Settings(true, true, mode, size, off || s.flushSeconds() <= 0 ? 900 : s.flushSeconds(),
                off || s.intervalMinutes() <= 0 ? 60 : s.intervalMinutes(),
                off ? 30 : s.retentionDays(), history.waits(s), null);
    }

    private static int row(GridPane grid, int row, String key, javafx.scene.Node field) {
        String text = I18n.t(key);
        Label label = new Label(text);
        label.setLabelFor(field);
        A11y.name(field, text);
        grid.add(label, 0, row);
        grid.add(field, 1, row);
        return row + 1;
    }

    private static int number(TextField field) {
        try {
            return Integer.parseInt(field.getText().strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(I18n.t("qhist.set.notNumber", field.getText()), e);
        }
    }
}
