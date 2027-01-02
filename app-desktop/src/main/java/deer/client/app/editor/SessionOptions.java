package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.db.SessionSetting;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Le impostazioni di sessione di una scheda. Si rimandano a ogni sessione nuova, così dopo una
 * riconnessione valgono quelle mostrate.
 */
final class SessionOptions {
    private final Supplier<ExecutionOptions> options;
    private final Consumer<String> log;
    /** I valori scelti, per istruzione da mandare. */
    private final Map<SessionSetting, String> chosen = new LinkedHashMap<>();
    /** Le impostazioni tolte: alla sessione aperta si rimanda il valore di partenza. */
    private final List<SessionSetting> removed = new ArrayList<>();
    private DatabaseSession applied;
    /** L'ultima sessione che ha ricevuto le impostazioni: solo lei ha bisogno dei valori di partenza. */
    private DatabaseSession reset;
    private CompletableFuture<DatabaseSession> applying;

    private final Supplier<SessionDefaults> defaults;
    private final Consumer<Boolean> mark;
    /** La connessione delle scelte, e vero se l'utente le ha fatte in questa scheda. */
    private String connection = "";
    private boolean edited;

    SessionOptions(Supplier<ExecutionOptions> options, Consumer<String> log, Supplier<SessionDefaults> defaults,
            Consumer<Boolean> mark) {
        this.options = options;
        this.log = log;
        this.defaults = defaults;
        this.mark = mark;
    }

    /** Una scheda che cambia connessione lascia le scelte dell'altra. */
    private synchronized void forConnection(String id) {
        if (!id.equals(connection)) {
            connection = id;
            edited = false;
            chosen.clear();
            removed.clear();
            applied = null;
        }
    }

    boolean changed() {
        return chosen.entrySet().stream().anyMatch(e -> !e.getKey().fallback().equals(e.getValue()));
    }

    static List<String> statements(Map<SessionSetting, String> chosen, List<SessionSetting> removed) {
        List<String> out = new ArrayList<>();
        removed.forEach(s -> out.add(s.statement(s.fallback())));
        chosen.forEach((s, v) -> out.add(s.statement(v)));
        return out;
    }

    synchronized CompletableFuture<DatabaseSession> apply(DatabaseSession session, String connectionId,
            List<SessionSetting> declared) {
        forConnection(connectionId);
        if (session == applied) {
            return applying;
        }
        // A una sessione nuova i valori di partenza non servono.
        if (reset != null && reset != session) {
            removed.clear();
        }
        applied = session;
        reset = session;
        // Senza scelte della scheda valgono i predefiniti della connessione.
        CompletableFuture<DatabaseSession> done = declared.isEmpty() ? CompletableFuture.completedFuture(session)
                : defaults.get().read(connectionId, declared).thenCompose(saved -> send(session, saved));
        applying = done.whenComplete((s, e) -> {
            if (e != null) {
                synchronized (this) {
                    applied = null;
                }
            }
        });
        return applying;
    }

    private synchronized CompletableFuture<DatabaseSession> send(DatabaseSession session,
            Map<SessionSetting, String> saved) {
        if (!edited) {
            chosen.clear();
            chosen.putAll(saved);
            boolean different = changed();
            javafx.application.Platform.runLater(() -> mark.accept(different));
        }
        CompletableFuture<DatabaseSession> done = CompletableFuture.completedFuture(session);
        for (String statement : statements(chosen, removed)) {
            done = done.thenCompose(s -> s.execute(statement, options.get()).thenApply(r -> {
                javafx.application.Platform.runLater(() -> log.accept("✓ " + statement));
                return s;
            }));
        }
        return done;
    }

    /** @return vero se qualcosa è cambiato e va applicato */
    boolean edit(String connectionId, List<SessionSetting> declared, Window owner) {
        forConnection(connectionId);
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        Map<SessionSetting, Supplier<String>> fields = new LinkedHashMap<>();
        TextArea preview = new TextArea();
        preview.setEditable(false);
        preview.setPrefRowCount(5);
        preview.setAccessibleText(I18n.t("session.preview"));
        Runnable show = () -> {
            try {
                preview.setText(String.join(";\n", statements(values(fields), List.of())));
            } catch (IllegalArgumentException e) {
                preview.setText(I18n.t("session.invalid", e.getMessage()));
            }
        };
        int row = 0;
        for (SessionSetting s : declared) {
            Label label = new Label(s.name());
            label.setMnemonicParsing(false);
            String now = chosen.getOrDefault(s, "");
            if (s.kind() == SessionSetting.Kind.CHOICE) {
                ComboBox<String> box = new ComboBox<>();
                box.getItems().add("");
                box.getItems().addAll(s.choices());
                box.setValue(now);
                box.valueProperty().addListener((o, a, b) -> show.run());
                label.setLabelFor(box);
                grid.addRow(row++, label, box);
                fields.put(s, box::getValue);
            } else {
                TextField field = new TextField(now);
                field.setPromptText(s.fallback());
                field.textProperty().addListener((o, a, b) -> show.run());
                label.setLabelFor(field);
                grid.addRow(row++, label, field);
                fields.put(s, field::getText);
            }
        }
        show.run();
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(I18n.t("session.title"));
        dialog.setHeaderText(I18n.t("session.hint"));
        CheckBox keep = new CheckBox(I18n.t("session.saveDefault"));
        dialog.getDialogPane().setContent(new VBox(8, grid, preview, keep));
        dialog.getDialogPane().getButtonTypes().setAll(ButtonType.APPLY, ButtonType.CANCEL);
        if (dialog.showAndWait().filter(ButtonType.APPLY::equals).isEmpty()) {
            return false;
        }
        Map<SessionSetting, String> next = values(fields);
        try {
            statements(next, List.of());
        } catch (IllegalArgumentException e) {
            log.accept("✗ " + I18n.t("session.invalid", e.getMessage()));
            return false;
        }
        synchronized (this) {
            chosen.keySet().stream().filter(s -> !next.containsKey(s)).forEach(removed::add);
            removed.removeIf(next::containsKey);
            chosen.clear();
            chosen.putAll(next);
            // Anche sulla sessione già aperta: si rimanda tutto alla prossima richiesta.
            applied = null;
            edited = true;
        }
        if (keep.isSelected()) {
            defaults.get().save(connectionId, next);
        }
        return true;
    }

    private static Map<SessionSetting, String> values(Map<SessionSetting, Supplier<String>> fields) {
        Map<SessionSetting, String> out = new LinkedHashMap<>();
        fields.forEach((s, value) -> {
            String v = value.get() == null ? "" : value.get().strip();
            if (!v.isEmpty()) {
                out.put(s, v);
            }
        });
        return out;
    }
}
