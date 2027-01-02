package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;

/**
 * Il primo avvio, quando non c'è ancora nessuna connessione: propone di
 * creare il database d'esempio (mostrando l'SQL che eseguirà) e di fare il
 * giro guidato. Si può saltare; il giro si riapre dal menu Aiuto.
 */
public final class FirstRun {
    private FirstRun() {}

    /** Vero se va proposto: nessuna connessione e mai proposto prima. */
    public static boolean due(AppContext app) {
        return app.connections().all().isEmpty() && !ShellSettings.current().get().firstRunDone();
    }

    /**
     * Mostra la proposta e fa ciò che l'utente sceglie.
     *
     * @param created chiamata con la connessione d'esempio quando il database è pronto
     * @param tour fa partire il giro guidato
     * @param habits apre la procedura per portare le proprie abitudini
     */
    public static void offer(AppContext app, Consumer<ConnectionProfile> created, Runnable tour,
            Runnable habits) {
        CheckBox sample = new CheckBox(I18n.t("firstrun.sample"));
        boolean canCreate = app.plugins().byId(SampleDatabase.DRIVER).isPresent();
        sample.setSelected(canCreate);
        sample.setDisable(!canCreate);
        CheckBox guided = new CheckBox(I18n.t("firstrun.tour"));
        guided.setSelected(true);
        CheckBox bring = new CheckBox(I18n.t("firstrun.habits"));
        Label text = new Label(I18n.t("firstrun.text"));
        text.setWrapText(true);
        text.setMaxWidth(520);
        TextArea sql = new TextArea(String.join(";\n", SampleDatabase.schema()) + ";\n"
                + I18n.t("firstrun.ordersComment", SampleDatabase.ORDERS) + "\n" + SampleDatabase.orders().getFirst()
                .substring(0, 160) + "…");
        sql.setEditable(false);
        sql.setPrefRowCount(9);
        sql.getStyleClass().add("output");
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("firstrun.title"));
        dialog.setHeaderText(I18n.t("firstrun.header"));
        dialog.getDialogPane().setContent(new VBox(10, text, sample, guided, bring));
        dialog.getDialogPane().setExpandableContent(new VBox(6, new Label(I18n.t("firstrun.sqlShown")), sql));
        ButtonType start = new ButtonType(I18n.t("firstrun.start"), ButtonBar.ButtonData.OK_DONE);
        ButtonType skip = new ButtonType(I18n.t("firstrun.skip"), ButtonBar.ButtonData.CANCEL_CLOSE);
        dialog.getDialogPane().getButtonTypes().addAll(start, skip);
        ShellSettings.current().update(p -> p.withFirstRunDone(true));
        if (dialog.showAndWait().filter(b -> b == start).isEmpty()) {
            return;
        }
        // Un giro scelto nel manuale mentre il dialogo era aperto è già partito alla sua
        // chiusura: non si sostituisce.
        Runnable afterSample = () -> {
            if (guided.isSelected() && GuidedTour.running() == null) {
                tour.run();
            }
        };
        if (bring.isSelected()) {
            habits.run();
        }
        if (sample.isSelected()) {
            Fx.on(create(app), p -> {
                created.accept(p);
                afterSample.run();
            }, e -> {
                Fx.error(I18n.t("firstrun.title"), e);
                afterSample.run();
            });
        } else {
            afterSample.run();
        }
    }

    /**
     * Crea il database d'esempio in un file nuovo nella cartella dei dati,
     * la connessione che lo apre, e lo riempie.
     */
    public static CompletableFuture<ConnectionProfile> create(AppContext app) {
        // La cartella e il file delle connessioni si toccano fuori dal thread JavaFX.
        return CompletableFuture.supplyAsync(() -> {
            try {
                return saved(app);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, app.background()).thenCompose(p -> fill(app, p));
    }

    private static ConnectionProfile saved(AppContext app) throws IOException {
        Path dir = Files.createDirectories(app.platform().directories().data().resolve("esempi"));
        Path file = dir.resolve(SampleDatabase.FILE);
        for (int i = 2; Files.exists(file); i++) {
            file = dir.resolve("negozio-" + i + ".db");
        }
        ConnectionProfile p = new ConnectionProfile(UUID.randomUUID().toString(), I18n.t("firstrun.sampleName"),
                SampleDatabase.DRIVER, "", 0, file.toString(), "", "", Map.of(), Environment.DEV,
                I18n.t("firstrun.folder"), false, true, false);
        app.connections().save(p);
        return p;
    }

    private static CompletableFuture<ConnectionProfile> fill(AppContext app, ConnectionProfile p) {
        ExecutionOptions options = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), true);
        List<String> script = SampleDatabase.script();
        CompletableFuture<DatabaseSession> chain = app.sessions().connect(p);
        for (String st : script) {
            chain = chain.thenCompose(s -> s.execute(st, options).thenApply(r -> s));
        }
        return chain.thenCompose(s -> s.isAutoCommit() ? CompletableFuture.completedFuture(null) : s.commit())
                .thenApply(v -> p);
    }
}
