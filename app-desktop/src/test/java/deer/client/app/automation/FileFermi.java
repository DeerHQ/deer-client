package deer.client.app.automation;

import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.growth.TableStat;
import deer.client.analysis.quality.QualityRule;
import deer.client.analysis.quality.QualityRuleSet;
import deer.client.analysis.quality.QualityStore;
import deer.client.analysis.schedule.Schedule;
import deer.client.analysis.schedule.ScheduledJob;
import deer.client.app.AppContext;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;

/**
 * Quello che la sessione lunga mette nei file di «Pianificatore», «Qualità dei
 * dati» e «Crescita» prima di fermarli, e come legge le loro finestre.
 */
public final class FileFermi {
    private static final String NAME = "File fermo";
    private static final String JOB = "file-fermo";

    private FileFermi() {}

    /** Il lucchetto che ogni lettura e scrittura del pianificatore prende. */
    public static Object scheduleLock(AppContext app) {
        return Automation.of(app).schedules();
    }

    /** Il lucchetto che ogni lettura e scrittura delle regole prende. */
    public static Object qualityLock(AppContext app) {
        return Automation.of(app).qualitySettings();
    }

    /** Il lucchetto che ogni lettura delle attività composte prende. */
    public static Object compositeLock(AppContext app) {
        return Automation.of(app).composites();
    }

    /** Toglie il file delle attività composte da sotto, senza prendere il suo lucchetto. */
    public static Runnable losingComposites(AppContext app) {
        return () -> {
            try {
                Files.delete(app.platform().directories().config().resolve("composite-tasks.json"));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    /**
     * Toglie l'insieme di regole da sotto. La cartella si legge adesso, prima
     * che il suo lucchetto sia preso: dopo, toglierlo non lo aspetta.
     */
    public static Runnable losingRules(AppContext app) {
        try {
            QualityStore store = Automation.of(app).qualitySettings().store();
            return () -> {
                try {
                    store.delete(NAME);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            };
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Una pianificazione spenta con la sua attività composta, un insieme di due
     * regole e una fotografia della crescita. Il future finisce quando anche la fotografia è scritta.
     */
    public static CompletableFuture<Object> seed(AppContext app, String connectionId) {
        Automation a = Automation.of(app);
        try {
            a.schedules().save(new ScheduledJob(JOB, ScheduledJob.Target.COMPOSITE, NAME,
                    Schedule.daily(LocalTime.of(3, 0)), false, false, System.currentTimeMillis(), 0));
            a.composites().save(new CompositeTask(NAME, List.of(CompositeTask.Step.waitFor(1))));
            a.qualitySettings().store().save(QualityRuleSet.of(NAME, connectionId,
                    List.of(QualityRule.notNull("a", "clienti", "nome"), QualityRule.notNull("b", "ordini", "id"))));
        } catch (IOException e) {
            return CompletableFuture.failedFuture(e);
        }
        return a.growthFiles().submit(() -> a.growth().record(connectionId, Instant.now(),
                List.of(new TableStat("", "clienti", 3, 100)))).thenApply(done -> done);
    }

    /** La tabella delle pianificazioni nella radice del pianificatore. */
    public static TableView<?> jobs(Parent root) {
        return (TableView<?>) ((BorderPane) tab(root)).getCenter();
    }

    /** L'elenco degli insiemi nella radice della qualità dei dati. */
    public static ListView<?> sets(Parent root) {
        return (ListView<?>) ((BorderPane) ((SplitPane) tab(root)).getItems().get(0)).getCenter();
    }

    /** La tabella delle regole nella radice della qualità dei dati. */
    public static TableView<?> rules(Parent root) {
        return (TableView<?>) rulesPane(root).getCenter();
    }

    /** La parte della prima linguetta con i pulsanti delle regole. */
    public static BorderPane rulesPane(Parent root) {
        return (BorderPane) ((SplitPane) tab(root)).getItems().get(1);
    }

    /** La tabella delle crescite nella radice di «Crescita». */
    public static TableView<?> growth(Parent root) {
        return (TableView<?>) ((SplitPane) ((BorderPane) root).getCenter()).getItems().get(0);
    }

    /** Il contenuto della prima linguetta. */
    public static Node tab(Parent root) {
        return ((TabPane) ((BorderPane) root).getCenter()).getTabs().getFirst().getContent();
    }

    /** Dopo le modifiche in coda: vuoto se la pianificazione non c'è più. */
    public static CompletableFuture<String> jobDeleted(AppContext app) {
        Automation a = Automation.of(app);
        return a.files().submit(() -> a.schedules().all().stream().anyMatch(j -> j.id().equals(JOB))
                ? "la pianificazione eliminata c'è ancora" : "");
    }

    /**
     * Dopo le modifiche in coda, con «a» cambiata una volta e «b» due: vuoto
     * se «a» è sospesa e «b» no, cioè se sono arrivate tutte e tre, ognuna su
     * quello che aveva lasciato la precedente.
     */
    public static CompletableFuture<String> rulesToggled(AppContext app) {
        Automation a = Automation.of(app);
        return a.files().submit(() -> {
            List<QualityRule> rules = a.qualitySettings().store().byName(NAME).orElseThrow().rules();
            return rules.get(0).disabled() && !rules.get(1).disabled() ? "" : "regole sospese: a="
                    + rules.get(0).disabled() + ", b=" + rules.get(1).disabled();
        });
    }

    /** Dopo le modifiche in coda: vuoto se non resta nessuna fotografia. */
    public static CompletableFuture<String> forgotten(AppContext app, String connectionId) {
        Automation a = Automation.of(app);
        return a.growthFiles().submit(() -> {
            try {
                int left = a.growth().snapshots(connectionId);
                return left == 0 ? "" : "fotografie rimaste: " + left;
            } catch (SQLException e) {
                return "crescita: " + e.getMessage();
            }
        });
    }
}
