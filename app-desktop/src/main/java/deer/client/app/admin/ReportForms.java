package deer.client.app.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import javafx.scene.Node;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;

/**
 * I moduli guidati di pianificazioni condivise e sottoscrizioni. Producono il JSON dell'interfaccia REST, che
 * l'utente rivede e conferma prima dell'invio; per questo non chiedono password.
 */
final class ReportForms {

    static final String EMAIL = "Report Server Email";
    static final String FILE_SHARE = "Report Server FileShare";
    private static final ObjectMapper JSON = new ObjectMapper();

    private ReportForms() {
    }

    /** Ogni quanto: {@code every} è il numero di minuti, giorni o settimane. */
    enum Repeat {
        ONCE, MINUTES, DAILY, WEEKLY
    }

    static ObjectNode schedule(String name, OffsetDateTime start, Repeat repeat, int every, List<String> days) {
        ObjectNode out = JSON.createObjectNode().put("Name", name);
        ObjectNode definition = out.putObject("Definition").put("StartDateTime", start.toString());
        definition.put("EndDateSpecified", false);
        if (repeat != Repeat.ONCE) {
            ObjectNode recurrence = definition.putObject("Recurrence");
            switch (repeat) {
                case MINUTES -> recurrence.putObject("MinuteRecurrence").put("MinutesInterval", every);
                case DAILY -> recurrence.putObject("DailyRecurrence").put("DaysInterval", every);
                default -> {
                    ObjectNode weekly = recurrence.putObject("WeeklyRecurrence").put("WeeksInterval", every)
                            .put("WeeksIntervalSpecified", true);
                    ObjectNode week = weekly.putObject("DaysOfWeek");
                    days.forEach(d -> week.put(d, true));
                }
            }
        }
        return out;
    }

    /** {@code target} sono i destinatari della posta o la cartella condivisa. */
    static ObjectNode subscription(String report, String description, String scheduleId, String delivery,
            String target, String subject, String format, String values) {
        ObjectNode out = JSON.createObjectNode().put("Report", report).put("Description", description)
                .put("EventType", "TimedSubscription").put("IsDataDriven", false).put("DeliveryExtension", delivery);
        out.putObject("Schedule").put("ScheduleID", scheduleId);
        ObjectNode settings = out.putObject("ExtensionSettings").put("Extension", delivery);
        var list = settings.putArray("ParameterValues");
        if (delivery.equals(EMAIL)) {
            value(list.addObject(), "TO", target);
            value(list.addObject(), "Subject", subject);
            value(list.addObject(), "RenderFormat", format);
            value(list.addObject(), "IncludeReport", "True");
        } else {
            value(list.addObject(), "PATH", target);
            value(list.addObject(), "FILENAME", subject);
            value(list.addObject(), "RENDER_FORMAT", format);
            value(list.addObject(), "WRITEMODE", "AutoIncrement");
        }
        var parameters = out.putArray("ParameterValues");
        for (String line : values.split("\\R")) {
            int eq = line.indexOf('=');
            if (eq > 0) {
                value(parameters.addObject(), line.substring(0, eq).strip(), line.substring(eq + 1));
            }
        }
        return out;
    }

    private static void value(ObjectNode node, String name, String value) {
        node.put("Name", name).put("Value", value);
    }

    static Optional<String> askSchedule() {
        TextField name = new TextField();
        DatePicker date = new DatePicker(LocalDate.now().plusDays(1));
        TextField time = new TextField("06:00");
        ComboBox<String> repeat = new ComboBox<>();
        for (Repeat r : Repeat.values()) {
            String key = "reports.repeat." + r.name().toLowerCase(java.util.Locale.ROOT);
            repeat.getItems().add(I18n.t(key));
        }
        repeat.getSelectionModel().select(Repeat.DAILY.ordinal());
        TextField every = new TextField("1");
        TextField days = new TextField("Monday");
        GridPane grid = grid(List.of("catalog.field.name", "reports.form.date", "reports.form.time",
                "reports.form.repeat", "reports.form.every", "reports.form.days"),
                List.of(name, date, time, repeat, every, days));
        if (!ok(grid)) {
            return Optional.empty();
        }
        LocalTime at = LocalTime.parse(time.getText().strip());
        OffsetDateTime start = date.getValue().atTime(at).atZone(ZoneId.systemDefault()).toOffsetDateTime();
        return Optional.of(schedule(name.getText().strip(), start,
                Repeat.values()[repeat.getSelectionModel().getSelectedIndex()],
                Integer.parseInt(every.getText().strip()),
                java.util.Arrays.stream(days.getText().split("[ ,]+")).filter(d -> !d.isEmpty()).toList())
                .toPrettyString());
    }

    /** {@code schedules} sono coppie «id», «nome» delle pianificazioni condivise. */
    static Optional<String> askSubscription(String report, List<List<String>> schedules) {
        TextField path = new TextField(report);
        TextField description = new TextField();
        ComboBox<String> schedule = new ComboBox<>();
        schedules.forEach(s -> schedule.getItems().add(s.get(1)));
        schedule.getSelectionModel().selectFirst();
        ComboBox<String> delivery = new ComboBox<>();
        delivery.getItems().addAll(EMAIL, FILE_SHARE);
        delivery.setValue(EMAIL);
        TextField target = new TextField();
        TextField subject = new TextField("@ReportName");
        ComboBox<String> format = new ComboBox<>();
        format.getItems().addAll("PDF", "EXCELOPENXML", "WORDOPENXML", "CSV", "XML");
        format.setValue("PDF");
        TextArea values = new TextArea();
        values.setPrefRowCount(3);
        GridPane grid = grid(List.of("reports.form.report", "reports.form.description", "reports.form.schedule",
                "reports.form.delivery", "reports.form.target", "reports.form.subject", "catalog.field.format",
                "catalog.field.values"),
                List.of(path, description, schedule, delivery, target, subject, format, values));
        if (!ok(grid)) {
            return Optional.empty();
        }
        int chosen = schedule.getSelectionModel().getSelectedIndex();
        return Optional.of(subscription(path.getText().strip(), description.getText(),
                chosen < 0 ? "" : schedules.get(chosen).getFirst(), delivery.getValue(), target.getText().strip(),
                subject.getText(), format.getValue(), values.getText()).toPrettyString());
    }

    private static GridPane grid(List<String> labels, List<Node> inputs) {
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        for (int i = 0; i < labels.size(); i++) {
            String key = labels.get(i);
            Label label = new Label(I18n.t(key));
            label.setLabelFor(inputs.get(i));
            A11y.name(inputs.get(i), label.getText());
            grid.addRow(i, label, inputs.get(i));
        }
        return grid;
    }

    private static boolean ok(GridPane grid) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(I18n.t("reports.editTitle"));
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        return dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    }
}
