package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.connections.ConnectionImport;
import deer.client.connections.ConnectionImport.Candidate;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.TextArea;

/**
 * Importa un file di connessioni. Un profilo che porta un driver
 * personalizzato, un URL scritto a mano, query d'avvio, proprietà del driver
 * o comandi della shell non entra così com'è: il dialogo mostra quei campi,
 * profilo per profilo, e il pulsante predefinito li toglie. Si tengono solo
 * con una scelta esplicita.
 */
public final class ConnectionImportDialog {

    /** Che cosa fare di un profilo con campi da confermare. */
    public enum Choice {
        /** Importarlo senza quei campi: il predefinito. */
        STRIP,
        /** Importarlo con quei campi. */
        KEEP,
        /** Non importarlo. */
        SKIP
    }

    /**
     * L'esito di un'importazione.
     *
     * @param imported i profili aggiunti
     * @param stripped quanti sono entrati senza i campi non confermati
     * @param notes ciò che l'utente deve sapere: profili rifiutati e valori tolti in ogni caso
     */
    public record Outcome(List<ConnectionProfile> imported, int stripped, List<String> notes) {}

    private ConnectionImportDialog() {}

    /**
     * Chiede per ogni profilo che lo richiede, importa e dice com'è andata.
     *
     * @param candidates i profili esaminati
     * @param extraNotes altre note da mostrare nel riepilogo
     */
    public static Optional<Outcome> show(AppContext app, List<Candidate> candidates, List<String> extraNotes)
            throws IOException {
        Outcome outcome = run(app, candidates, ConnectionImportDialog::ask);
        Fx.info(I18n.t("conn.import.title"), summary(outcome, extraNotes));
        return Optional.of(outcome);
    }

    /** Il testo del riepilogo. */
    static String summary(Outcome outcome, List<String> extraNotes) {
        String text = I18n.t("conn.import.summary", outcome.imported().size(), outcome.stripped());
        List<String> notes = new ArrayList<>(outcome.notes());
        notes.addAll(extraNotes);
        if (!notes.isEmpty()) {
            text += "\n\n" + String.join("\n", notes);
        }
        return text;
    }

    /**
     * L'importazione di profili già esaminati, senza finestre: {@code chooser}
     * decide per ogni profilo che ha campi da confermare.
     */
    public static Outcome run(AppContext app, List<Candidate> candidates, Function<Candidate, Choice> chooser)
            throws IOException {
        Review r = review(candidates, chooser);
        List<ConnectionProfile> imported = app.connections().keepImported(r.chosen(), I18n.t("connImport.copyWord"));
        if (!imported.isEmpty()) {
            app.saveConnections();
        }
        return new Outcome(imported, r.stripped(), r.notes());
    }

    /**
     * Le scelte su profili esaminati, prima di importarli.
     *
     * @param chosen i profili da importare, già nella forma scelta
     * @param stripped quanti sono senza i campi non confermati
     * @param notes profili rifiutati e valori tolti in ogni caso
     */
    public record Review(List<ConnectionProfile> chosen, int stripped, List<String> notes) {}

    /**
     * Il cuore dell'esame, senza finestre né salvataggi: i profili rifiutati
     * restano fuori con una nota, quelli con campi da confermare li decide
     * {@code chooser}, gli altri entrano così come sono.
     */
    public static Review review(List<Candidate> candidates, Function<Candidate, Choice> chooser) {
        List<ConnectionProfile> chosen = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        int stripped = 0;
        for (Candidate c : candidates) {
            if (!c.importable()) {
                notes.add(I18n.t("conn.import.rejected", c.profile().name(), problem(c.rejected(), "")));
                continue;
            }
            Choice choice = c.risky() ? chooser.apply(c) : Choice.KEEP;
            if (choice == Choice.SKIP) {
                continue;
            }
            if (choice == Choice.KEEP) {
                chosen.add(c.kept());
            } else {
                chosen.add(c.stripped());
                stripped++;
            }
            for (ConnectionImport.Removed r : c.removed()) {
                notes.add(c.profile().name() + ": " + problem(r.problem(), r.value()));
            }
        }
        return new Review(chosen, stripped, notes);
    }

    static Choice ask(Candidate c) {
        ButtonType strip = new ButtonType(I18n.t("conn.import.strip"), ButtonBar.ButtonData.OK_DONE);
        ButtonType keep = new ButtonType(I18n.t("conn.import.keep"), ButtonBar.ButtonData.OTHER);
        ButtonType skip = new ButtonType(I18n.t("conn.import.skip"), ButtonBar.ButtonData.CANCEL_CLOSE);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("conn.import.title"));
        dialog.setHeaderText(I18n.t("conn.import.header", c.profile().name()));
        TextArea details = new TextArea(describe(c));
        details.setEditable(false);
        details.setWrapText(false);
        details.setPrefRowCount(12);
        details.setPrefColumnCount(60);
        details.setAccessibleText(I18n.t("conn.import.details"));
        dialog.getDialogPane().setContent(details);
        dialog.getDialogPane().getButtonTypes().addAll(strip, keep, skip);
        dialog.setResizable(true);
        Optional<ButtonType> answer = dialog.showAndWait();
        if (answer.isPresent() && answer.get() == keep) {
            return Choice.KEEP;
        }
        return answer.isPresent() && answer.get() == strip ? Choice.STRIP : Choice.SKIP;
    }

    /** I campi da confermare di un profilo, con i loro valori, e ciò che si toglie in ogni caso. */
    public static String describe(Candidate c) {
        StringBuilder out = new StringBuilder();
        for (ConnectionImport.Finding f : c.findings()) {
            out.append(label(f.field())).append(":\n");
            for (String v : f.values()) {
                out.append("    ").append(v).append('\n');
            }
        }
        for (ConnectionImport.Removed r : c.removed()) {
            out.append(problem(r.problem(), r.value())).append('\n');
        }
        return out.toString();
    }

    private static String label(ConnectionImport.Field field) {
        return switch (field) {
            case DRIVER_JARS -> I18n.t("conn.import.field.jars");
            case DRIVER_CLASS -> I18n.t("conn.import.field.class");
            case CUSTOM_URL -> I18n.t("conn.import.field.url");
            case BOOTSTRAP_QUERIES -> I18n.t("conn.import.field.bootstrap");
            case DRIVER_PROPERTIES -> I18n.t("conn.import.field.properties");
            case SHELL_COMMANDS -> I18n.t("conn.import.field.commands");
        };
    }

    private static String problem(ConnectionImport.Problem problem, String value) {
        return switch (problem) {
            case UNKNOWN_DRIVER -> I18n.t("conn.import.problem.driver");
            case SSH_INCOMPLETE -> I18n.t("conn.err.ssh");
            case SSH_KEY_MISSING -> I18n.t("conn.err.sshKey");
            case PROXY_INCOMPLETE -> I18n.t("conn.err.proxy");
            case REMOTE_DRIVER_JAR -> I18n.t("conn.import.removed.jar", value);
            case URL_WITH_PASSWORD -> I18n.t("conn.import.removed.url");
            case SECRET_PROPERTY -> I18n.t("conn.import.removed.property", value);
        };
    }
}
