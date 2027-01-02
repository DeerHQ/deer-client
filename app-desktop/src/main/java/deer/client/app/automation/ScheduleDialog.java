package deer.client.app.automation;

import deer.client.analysis.schedule.Schedule;
import deer.client.analysis.schedule.ScheduledJob;
import deer.client.analysis.schedule.SchedulerCore;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.util.StringConverter;

/** Crea o modifica una pianificazione: quale attività, quando, con quali protezioni. */
final class ScheduleDialog {
    static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE dd/MM/yyyy HH:mm");

    private record Choice(ScheduledJob.Target target, String name) {}

    private ScheduleDialog() {}

    private static boolean readsOnly(ScheduledJob.Target target) {
        return target == ScheduledJob.Target.QUALITY || target == ScheduledJob.Target.HEALTH;
    }

    /** Crea una pianificazione con l'insieme di regole già selezionato. */
    static Optional<ScheduledJob> addQuality(String name, SchedulerCore scheduler) {
        return show(null, new Choice(ScheduledJob.Target.QUALITY, name),
                List.of(), List.of(), List.of(name), List.of(), scheduler);
    }

    /**
     * Il dialogo.
     *
     * @param job quella da modificare, o {@code null}
     * @param saved i nomi delle attività salvate
     * @param composite i nomi delle attività composte
     * @param quality i nomi degli insiemi di regole di qualità dei dati
     * @param scheduler il pianificatore che calcola la prossima esecuzione
     */
    static Optional<ScheduledJob> edit(ScheduledJob job, List<String> saved, List<String> composite,
            List<String> quality, List<String> health, SchedulerCore scheduler) {
        Choice initial = job == null ? null : new Choice(job.target(), job.targetName());
        return show(job, initial, saved, composite, quality, health, scheduler);
    }

    private static Optional<ScheduledJob> show(ScheduledJob job, Choice initial, List<String> saved,
            List<String> composite, List<String> quality, List<String> health, SchedulerCore scheduler) {
        Dialog<ScheduledJob> dialog = new Dialog<>();
        dialog.setTitle(I18n.t(job == null ? "sched.new" : "sched.edit"));
        if (Fx.owner() != null) {
            dialog.initOwner(Fx.owner());
        }
        ButtonType ok = new ButtonType(I18n.t("an.save"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        AnalysisStyles.apply(dialog.getDialogPane());
        ComboBox<Choice> task = A11y.name(new ComboBox<>(), I18n.t("sched.task"));
        saved.forEach(n -> task.getItems().add(new Choice(ScheduledJob.Target.SAVED_TASK, n)));
        composite.forEach(n -> task.getItems().add(new Choice(ScheduledJob.Target.COMPOSITE, n)));
        quality.forEach(n -> task.getItems().add(new Choice(ScheduledJob.Target.QUALITY, n)));
        task.setConverter(new StringConverter<>() {
            @Override
            public String toString(Choice c) {
                return c == null ? "" : targetLabel(c.target(), c.name());
            }

            @Override
            public Choice fromString(String s) {
                return null;
            }
        });
        health.forEach(n -> task.getItems().add(new Choice(ScheduledJob.Target.HEALTH, n)));
        if (initial != null && task.getItems().contains(initial)) {
            task.setValue(initial);
        }
        ComboBox<Schedule.Kind> kind = A11y.name(new ComboBox<>(), I18n.t("sched.kind"));
        kind.getItems().setAll(Schedule.Kind.values());
        kind.setConverter(new StringConverter<>() {
            @Override
            public String toString(Schedule.Kind k) {
                return k == null ? "" : kindName(k);
            }

            @Override
            public Schedule.Kind fromString(String s) {
                return null;
            }
        });
        Schedule s = job == null ? Schedule.daily(LocalTime.of(2, 0)) : job.schedule();
        kind.setValue(s.kind());
        TextField time = A11y.name(new TextField(s.time().isEmpty() ? "02:00" : s.time()), I18n.t("sched.time"));
        FlowPane days = new FlowPane(6, 6);
        List<CheckBox> dayBoxes = new ArrayList<>();
        for (DayOfWeek d : DayOfWeek.values()) {
            CheckBox c = new CheckBox(d.getDisplayName(TextStyle.SHORT, I18n.locale()));
            c.setUserData(d);
            c.setSelected(s.days().contains(d));
            dayBoxes.add(c);
            days.getChildren().add(c);
        }
        Spinner<Integer> minutes = A11y.name(new Spinner<>(1, 7 * 24 * 60, s.minutes() > 0 ? s.minutes() : 60),
                I18n.t("sched.minutes"));
        minutes.setEditable(true);
        TextField cron = A11y.name(new TextField(s.cron().isEmpty() ? "0 2 * * 1-5" : s.cron()), I18n.t("sched.cron"));
        CheckBox enabled = new CheckBox(I18n.t("sched.enabled"));
        enabled.setSelected(job == null || job.enabled());
        CheckBox protectedWrites = new CheckBox(I18n.t("sched.protected"));
        protectedWrites.setSelected(job != null && job.allowProtectedWrites());
        protectedWrites.setWrapText(true);
        // Le regole di qualità leggono soltanto: la spunta non le riguarda.
        protectedWrites.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
                () -> task.getValue() != null && readsOnly(task.getValue().target()),
                task.valueProperty()));
        Label next = new Label();
        next.setWrapText(true);
        long lastRunMillis = job == null ? 0 : job.lastRunMillis();
        Runnable update = () -> {
            Schedule.Kind k = kind.getValue();
            time.setDisable(k != Schedule.Kind.DAILY && k != Schedule.Kind.WEEKLY);
            days.setDisable(k != Schedule.Kind.WEEKLY);
            minutes.setDisable(k != Schedule.Kind.EVERY_MINUTES);
            cron.setDisable(k != Schedule.Kind.CRON);
            try {
                Schedule sc = build(kind.getValue(), time.getText(), dayBoxes, minutes.getValue(), cron.getText());
                ScheduledJob probe = new ScheduledJob(job == null ? "x" : job.id(),
                        ScheduledJob.Target.SAVED_TASK, "x", sc, true, false,
                        job == null ? System.currentTimeMillis() : job.createdMillis(), lastRunMillis);
                if (job != null && probe.restartsSchedule(job)) {
                    probe = probe.withCreated(System.currentTimeMillis());
                }
                Optional<String> run = scheduler.nextRun(probe)
                        .map(z -> I18n.t("sched.nextAt", WHEN.withLocale(I18n.locale()).format(z)));
                next.setText(AutomationTexts.schedule(sc) + " · " + run.orElse(I18n.t("sched.never")));
                next.getStyleClass().remove("tile-error");
            } catch (IllegalArgumentException e) {
                next.setText(Fx.message(e));
                if (!next.getStyleClass().contains("tile-error")) {
                    next.getStyleClass().add("tile-error");
                }
            }
        };
        kind.valueProperty().addListener((o, a, b) -> update.run());
        time.textProperty().addListener((o, a, b) -> update.run());
        cron.textProperty().addListener((o, a, b) -> update.run());
        minutes.valueProperty().addListener((o, a, b) -> update.run());
        dayBoxes.forEach(c -> c.selectedProperty().addListener((o, a, b) -> update.run()));
        update.run();
        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(8);
        g.setPadding(new Insets(10));
        int r = 0;
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("sched.task"), task), task);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("sched.kind"), kind), kind);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("sched.time"), time), time);
        g.addRow(r++, new Label(I18n.t("sched.days")), days);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("sched.minutes"), minutes), minutes);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("sched.cron"), cron), cron);
        g.add(new Label(I18n.t("sched.cronHint")), 1, r++);
        g.addRow(r++, new Label(), enabled);
        g.addRow(r++, new Label(), protectedWrites);
        g.add(next, 0, r, 2, 1);
        dialog.getDialogPane().setContent(g);
        dialog.getDialogPane().setPrefWidth(620);
        dialog.getDialogPane().lookupButton(ok).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            if (task.getValue() == null) {
                next.setText(I18n.t("sched.chooseTask"));
                e.consume();
                return;
            }
            try {
                build(kind.getValue(), time.getText(), dayBoxes, minutes.getValue(), cron.getText());
            } catch (IllegalArgumentException ex) {
                next.setText(Fx.message(ex));
                e.consume();
            }
        });
        dialog.setResultConverter(b -> {
            if (b != ok) {
                return null;
            }
            Schedule sc = build(kind.getValue(), time.getText(), dayBoxes, minutes.getValue(), cron.getText());
            return new ScheduledJob(job == null ? UUID.randomUUID().toString() : job.id(), task.getValue().target(),
                    task.getValue().name(), sc, enabled.isSelected(),
                    protectedWrites.isSelected() && !readsOnly(task.getValue().target()),
                    job == null ? System.currentTimeMillis() : job.createdMillis(), lastRunMillis);
        });
        return dialog.showAndWait();
    }

    private static Schedule build(Schedule.Kind kind, String time, List<CheckBox> days, int minutes, String cron) {
        return switch (kind) {
            case DAILY -> Schedule.daily(parse(time));
            case WEEKLY -> Schedule.weekly(days.stream().filter(CheckBox::isSelected)
                    .map(c -> (DayOfWeek) c.getUserData()).toList(), parse(time));
            case EVERY_MINUTES -> Schedule.everyMinutes(minutes);
            case CRON -> Schedule.cron(cron);
        };
    }

    private static LocalTime parse(String time) {
        try {
            return LocalTime.parse(time.strip().length() == 4 ? "0" + time.strip() : time.strip());
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException(I18n.t("sched.badTime", time));
        }
    }

    /** L'attività di una pianificazione, col suo tipo davanti. */
    static String targetLabel(ScheduledJob.Target target, String name) {
        return switch (target) {
            case SAVED_TASK -> I18n.t("sched.saved", name);
            case COMPOSITE -> I18n.t("sched.composite", name);
            case QUALITY -> I18n.t("sched.quality", name);
            case HEALTH -> I18n.t("sched.health", name);
        };
    }

    static String kindName(Schedule.Kind k) {
        return switch (k) {
            case DAILY -> I18n.t("sched.kind.daily");
            case WEEKLY -> I18n.t("sched.kind.weekly");
            case EVERY_MINUTES -> I18n.t("sched.kind.minutes");
            case CRON -> I18n.t("sched.kind.cron");
        };
    }
}
