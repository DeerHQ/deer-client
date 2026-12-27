package deer.client.app;

import deer.client.app.automation.Automation;
import deer.client.app.automation.Notifications;
import deer.client.app.privacy.Presentation;
import deer.client.core.ConnectionProfile;
import deer.client.core.ReadOnlyMode;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminStatement;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ReadOnlyModeException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import javafx.animation.PauseTransition;
import javafx.scene.Parent;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.ToggleButton;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Il modo «solalettura» di {@link UiSmoke}: accende «Solo lettura» dal
 * pulsante della barra di stato e prova che nessuna scrittura arriva al
 * database di prova: un {@code UPDATE} dall'editor, la modifica di una cella
 * nella griglia, un'azione di amministrazione e uno script del pianificatore.
 * Poi il legame con la modalità presentazione e, spento l'interruttore, la
 * stessa modifica che passa. Ogni passo scrive una riga SMOKE e uno
 * screenshot accanto a {@code png}.
 */
final class SolaLetturaSmoke {
    private static final String UPDATE = "UPDATE clienti SET credito = 999 WHERE id = 1";

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final Parent root;
    private final List<String> failures = new ArrayList<>();
    private ToggleButton toggle;

    SolaLetturaSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.root = stage.getScene().getRoot();
    }

    void run() {
        toggle = (ToggleButton) root.lookup(".read-only-toggle");
        if (toggle == null) {
            failures.add("pulsante «Solo lettura» assente dalla barra di stato");
            end();
            return;
        }
        check(!toggle.isSelected() && !ReadOnlyMode.isOn(), "all'avvio è spento");
        toggle.fire();
        Path file = app.platform().directories().config().resolve(ReadOnlyMode.FILE);
        // Il file si scrive in sottofondo.
        check(app.writes().drain(java.time.Duration.ofSeconds(30)), "le scritture non finiscono");
        String saved = read(file);
        System.out.println("SMOKE sola lettura: acceso=" + ReadOnlyMode.isOn() + " pulsante=" + toggle.isSelected()
                + " file=" + saved.replaceAll("\\s+", ""));
        check(ReadOnlyMode.isOn() && toggle.isSelected(), "il pulsante accende l'interruttore");
        check(saved.replaceAll("\\s+", "").contains("\"on\":true"), "l'interruttore è salvato in " + ReadOnlyMode.FILE);
        later(0.5, () -> {
            snapshot("acceso");
            window.openEditor(profile, UPDATE, true);
            later(2.5, this::afterEditor);
        });
    }

    /** L'UPDATE dall'editor non è arrivato: il valore è quello di prima e c'è l'avviso. */
    private void afterEditor() {
        Object credito = credito();
        boolean notice = Notifications.all().stream().anyMatch(e -> e.title().equals(I18n.t("readonly.title")));
        System.out.println("SMOKE editor: credito di Ada=" + credito + " avviso=" + notice);
        check(credito != null && credito.toString().startsWith("12"), "l'UPDATE dall'editor non ha scritto");
        check(notice, "avviso dell'istruzione fermata");
        snapshot("editor");
        MetaNode clienti = new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "", false);
        window.openObject(profile, clienti, deer.client.app.objects.ObjectEditorTab.Page.DATA);
        later(3.0, this::grid);
    }

    /** La cella della griglia non entra in modifica. */
    @SuppressWarnings("unchecked")
    private void grid() {
        TableView<List<Object>> table = null;
        for (var n : root.lookupAll(".results .table-view")) {
            if (n.isVisible() && n instanceof TableView<?> t && !t.getItems().isEmpty()) {
                table = (TableView<List<Object>>) t;
            }
        }
        if (table == null) {
            failures.add("dati di clienti non caricati");
            adminAndScheduler();
            return;
        }
        TableColumn<List<Object>, ?> col = null;
        for (var c : table.getColumns()) {
            if (c.getText() != null && c.getText().startsWith("credito")) {
                col = c;
            }
        }
        if (col == null && table.getColumns().size() > 3) {
            col = table.getColumns().get(3);
        }
        TableView<List<Object>> t = table;
        t.getSelectionModel().clearAndSelect(0, col);
        t.edit(0, col);
        later(0.6, () -> {
            boolean editing = t.lookup(".table-cell .text-field") != null;
            System.out.println("SMOKE griglia: cella in modifica=" + editing + " tabella modificabile=" + t.isEditable());
            check(!editing, "la cella non entra in modifica con «Solo lettura» acceso");
            snapshot("griglia");
            adminAndScheduler();
        });
    }

    /** L'amministrazione e lo script del pianificatore sono rifiutati con il motivo. */
    private void adminAndScheduler() {
        DatabaseSession s = session();
        String admin = "";
        try {
            s.admin().run(AdminStatement.of(List.of("VACUUM")), true, line -> { }).join();
            failures.add("l'azione di amministrazione è partita");
        } catch (CompletionException e) {
            admin = e.getCause() instanceof ReadOnlyModeException r ? r.getMessage() : String.valueOf(e.getCause());
        }
        System.out.println("SMOKE amministrazione: " + admin);
        check(admin.contains("Solo lettura"), "amministrazione rifiutata da «Solo lettura»");
        String scheduled = "";
        try {
            Automation.of(app).runScript(profile, "DELETE FROM ordini WHERE id = 1", true, line -> { });
            failures.add("lo script del pianificatore è partito");
        } catch (Exception e) {
            scheduled = e.getMessage();
        }
        System.out.println("SMOKE pianificatore: " + scheduled);
        check(scheduled != null && scheduled.contains("Solo lettura"), "script pianificato rifiutato");
        presentation();
    }

    /** Spento a mano, la presentazione lo riaccende e lo rispegne. */
    private void presentation() {
        toggle.fire();
        check(!ReadOnlyMode.isOn() && !toggle.isSelected(), "il pulsante spegne l'interruttore");
        Presentation.set(true);
        later(0.5, () -> {
            boolean withPresentation = ReadOnlyMode.isOn() && toggle.isSelected();
            System.out.println("SMOKE presentazione: sola lettura accesa con la presentazione=" + withPresentation);
            check(withPresentation, "la presentazione accende «Solo lettura»");
            snapshot("presentazione");
            Presentation.set(false);
            later(0.5, () -> {
                System.out.println("SMOKE presentazione spenta: sola lettura=" + ReadOnlyMode.isOn());
                check(!ReadOnlyMode.isOn(), "spenta la presentazione, «Solo lettura» torna spento");
                writeAgain();
            });
        });
    }

    /** Spento l'interruttore, la stessa modifica passa: era proprio lui a fermarla. */
    private void writeAgain() {
        DatabaseSession s = session();
        try {
            s.execute(UPDATE, ExecutionOptions.DEFAULT).join();
            Object v = credito();
            System.out.println("SMOKE spento: credito di Ada dopo l'UPDATE=" + v);
            check(v != null && v.toString().startsWith("999"), "spento, l'UPDATE scrive");
            s.rollback().join();
        } catch (RuntimeException e) {
            failures.add("UPDATE a interruttore spento: " + e);
        }
        later(0.3, () -> {
            snapshot("spento");
            end();
        });
    }

    private DatabaseSession session() {
        return app.sessions().session(profile.id()).orElseThrow();
    }

    private Object credito() {
        try {
            var r = (ExecutionResult.Rows) session().execute("SELECT credito FROM clienti WHERE id = 1",
                    ExecutionOptions.DEFAULT).join();
            return r.rows().getFirst().getFirst();
        } catch (RuntimeException e) {
            failures.add("lettura del credito: " + e);
            return null;
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return "";
        }
    }

    private void end() {
        System.out.println("SMOKE sola lettura: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    private void snapshot(String name) {
        UiSmoke.snapshot(stage, base + "-solalettura-" + name + ".png");
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}
