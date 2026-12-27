package deer.client.app.features;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;
import static deer.client.app.ProvaFile.window;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.ProvaFile;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.net.URI;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.stage.Stage;

/**
 * Il progettista dopo uno script riuscito, fermato a metà o annullato:
 * «Applica» non deve proporre di nuovo ciò che è già fatto, né cercare la
 * tabella con il nome di prima. Su un file SQLite nuovo e, se c'è
 * {@code DEER_CLIENT_TEST_PG}, anche su quel server.
 */
public final class ProgettistaSmoke {
    private final AppContext app;
    private final Consumer<ConnectionProfile> newTable;
    private final BiConsumer<ConnectionProfile, MetaNode> editTable;
    private final Parent root;
    private final ProvaFile prova;

    /**
     * @param newTable «Nuova tabella» della finestra
     * @param editTable «Modifica struttura» della finestra
     */
    public ProgettistaSmoke(AppContext app, Consumer<ConnectionProfile> newTable,
            BiConsumer<ConnectionProfile, MetaNode> editTable, Parent root, ProvaFile prova) {
        this.app = app;
        this.newTable = newTable;
        this.editTable = editTable;
        this.root = root;
        this.prova = prova;
    }

    public void steps() throws Exception {
        on(new ConnectionProfile("smoke-progettista", "Progettista", "sqlite", "", 0,
                Files.createTempDirectory("deer-progettista").resolve("prova.db").toString(), "", "", Map.of(),
                Environment.DEV, "Prove", false, true, false, ConnectionOptions.DEFAULTS));
        String url = System.getenv("DEER_CLIENT_TEST_PG");
        if (url != null && !url.isBlank()) {
            URI u = URI.create(url);
            ConnectionProfile pg = new ConnectionProfile("smoke-progettista-pg", "Progettista PG", "postgresql",
                    u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(), "", Map.of(), Environment.DEV,
                    "Prove", false, true, false, ConnectionOptions.DEFAULTS);
            try (Secret password = Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_PG_PASSWORD", ""))) {
                app.credentials().remember(pg, password);
            }
            on(pg);
        }
    }

    private void on(ConnectionProfile profile) throws Exception {
        app.connections().save(profile);
        DatabaseSession s = fx(() -> app.sessions().connect(profile)).join();
        try {
            clean(s);
            created(profile, s);
            renamed(profile, s);
            stoppedHalfway(profile, s);
            if (profile.driverId().equals("postgresql")) {
                generated(profile, s);
            }
            s.setAutoCommit(false).join();
            undone(profile, s);
            System.out.println("SMOKE progettista: passi finiti su " + profile.driverId());
        } finally {
            fx(() -> {
                List.copyOf(Stage.getWindows()).stream().filter(w -> w.getScene() != null
                        && w.getScene().getRoot() instanceof DialogPane).forEach(javafx.stage.Window::hide);
                return null;
            });
            s.rollback().join();
            s.setAutoCommit(true).join();
            clean(s);
            fx(() -> {
                app.sessions().disconnect(profile.id());
                return null;
            });
            app.connections().delete(profile.id());
        }
    }

    private static void clean(DatabaseSession s) {
        for (String t : List.of("qa esempio", "qa archivio", "qa inizio", "qa_nuova", "qa_auto")) {
            run(s, "DROP TABLE IF EXISTS \"" + t + "\"");
        }
    }

    /** «Nuova tabella», la conferma annullata, la creazione, poi una colonna dalla stessa scheda. */
    private void created(ConnectionProfile profile, DatabaseSession s) throws Exception {
        TableDesigner d = open(() -> newTable.accept(profile));
        name(d, "qa esempio");
        String script = fx(d::script);
        apply(d, ButtonType.CANCEL);
        prova.check(fx(d::isNewTable) && script.equals(fx(d::script)), "annullata la conferma, lo script è cambiato");
        prova.check(columns(s, "qa esempio").isEmpty(), "annullata la conferma, la tabella c'è lo stesso");
        apply(d, ButtonType.OK);
        prova.check(await(() -> !fx(d::isNewTable)), "creata la tabella, il progettista la crea ancora");
        settled(d, s, "qa esempio", List.of("id"));
        addColumn(d, s, "qa esempio", 2);
    }

    /** Due rinomine di fila, ognuna seguita da una colonna. */
    private void renamed(ConnectionProfile profile, DatabaseSession s) throws Exception {
        TableDesigner d = open(() -> editTable.accept(profile, table("qa esempio")));
        for (String next : List.of("qa archivio", "qa inizio")) {
            List<String> before = fx(() -> names(d));
            name(d, next);
            apply(d, ButtonType.OK);
            settled(d, s, next, before);
            addColumn(d, s, next, before.size() + 1);
        }
    }

    /** La rinomina riesce, la colonna no: resta da aggiungere solo la colonna, e non si perde. */
    private void stoppedHalfway(ConnectionProfile profile, DatabaseSession s) throws Exception {
        run(s, "INSERT INTO \"qa inizio\" (id) VALUES (1)");
        TableDesigner d = open(() -> editTable.accept(profile, table("qa inizio")));
        int before = fx(() -> names(d).size());
        name(d, "qa archivio");
        String added = pressAdd(d);
        fx(() -> {
            // Un valore predefinito non può leggere un'altra colonna, su nessuno dei due motori.
            row(d, added).defaultValue.set("(id + 1)");
            return null;
        });
        apply(d, ButtonType.OK);
        String title = I18n.t("tools.applyTitle");
        awaitWindow(title);
        prova.check(await(() -> onlyAdds(d, "qa archivio", added)), "dopo un errore a metà lo script è " + fx(d::script));
        press(title, ButtonType.OK);
        fx(() -> {
            row(d, added).defaultValue.set("");
            return null;
        });
        apply(d, ButtonType.OK);
        prova.check(await(() -> columns(s, "qa archivio").size() == before + 1), "la colonna corretta non si aggiunge: "
                + columns(s, "qa archivio"));
    }

    /** «Auto» su una tabella nuova, poi tolto e rimesso: il database genera il valore, e la spunta resta. */
    private void generated(ConnectionProfile profile, DatabaseSession s) throws Exception {
        TableDesigner d = open(() -> newTable.accept(profile));
        name(d, "qa_auto");
        for (boolean auto : List.of(true, false, true)) {
            fx(() -> {
                row(d, "id").autoIncrement.set(auto);
                return null;
            });
            prova.check(!fx(d::script).isEmpty() && fx(() -> d.problems().isEmpty()), "«Auto» " + auto + " propone "
                    + fx(d::script) + fx(d::problems));
            apply(d, ButtonType.OK);
            settled(d, s, "qa_auto", List.of("id"));
            prova.check(fx(() -> row(d, "id").autoIncrement.get()) == auto, "riletta la tabella «Auto» non è " + auto);
            if (auto) {
                run(s, "INSERT INTO qa_auto DEFAULT VALUES");
            }
        }
        ExecutionResult.Rows ids = (ExecutionResult.Rows) s.execute("SELECT id FROM qa_auto ORDER BY id",
                ExecutionOptions.DEFAULT).join();
        prova.check(ids.rows().toString().equals("[[1], [2]]"), "gli id generati sono " + ids.rows());
        fx(() -> {
            row(d, "id").defaultValue.set("7");
            row(d, "id").autoIncrement.set(false);
            return null;
        });
        prova.check(fx(() -> d.problems().isEmpty()), "un predefinito al posto di «Auto»: " + fx(d::problems));
    }

    /** Con il commit manuale un rollback toglie il DDL, e il progettista torna indietro con lui. */
    private void undone(ConnectionProfile profile, DatabaseSession s) throws Exception {
        TableDesigner d = open(() -> editTable.accept(profile, table("qa archivio")));
        List<String> before = fx(() -> names(d));
        name(d, "qa inizio");
        apply(d, ButtonType.OK);
        settled(d, s, "qa inizio", before);
        s.rollback().join();
        prova.check(await(() -> fx(() -> d.currentSpec().table().name()).equals("qa archivio")),
                "annullata la rinomina, il progettista lavora ancora su " + fx(() -> d.currentSpec().table()));
        prova.check(fx(d::script).isEmpty(), "annullata la rinomina resta da applicare " + fx(d::script));

        // Scritto dopo «Applica» e prima del rollback: non si perde.
        name(d, "qa inizio");
        apply(d, ButtonType.OK);
        settled(d, s, "qa inizio", before);
        name(d, "qa esempio");
        s.rollback().join();
        prova.check(await(() -> fx(() -> d.original().table().name()).equals("qa archivio")),
                "annullata la rinomina, il progettista parte ancora da " + fx(() -> d.original().table()));
        prova.check(fx(() -> d.currentSpec().table().name()).equals("qa esempio")
                && fx(d::script).contains("qa archivio") && fx(d::script).contains("qa esempio"),
                "il nome scritto dopo «Applica» è andato perso: " + fx(d::script));
        name(d, "qa archivio");
        columnUndone(profile, s);

        TableDesigner n = open(() -> newTable.accept(profile));
        name(n, "qa_nuova");
        apply(n, ButtonType.OK);
        settled(n, s, "qa_nuova", List.of("id"));
        s.rollback().join();
        prova.check(await(() -> fx(n::isNewTable) && fx(n::script).startsWith("CREATE TABLE")),
                "annullata la creazione, il progettista propone " + fx(n::script));
        apply(n, ButtonType.OK);
        settled(n, s, "qa_nuova", List.of("id"));
        s.commit().join();
        prova.check(!fx(n::isNewTable) && fx(n::script).isEmpty(), "dopo il commit resta " + fx(n::script));
    }

    /**
     * Due rinomine della stessa colonna, poi altro scritto nel progettista e il rollback: resta una rinomina, e i
     * valori della colonna non si perdono.
     */
    private void columnUndone(ConnectionProfile profile, DatabaseSession s) throws Exception {
        TableDesigner d = open(() -> editTable.accept(profile, table("qa archivio")));
        List<String> before = fx(() -> names(d));
        String first = before.getFirst();
        List<String> after = new ArrayList<>(before);
        String last = first;
        for (String next : List.of("qa_uno", "qa_due")) {
            String old = last;
            fx(() -> {
                row(d, old).name.set(next);
                return null;
            });
            after.set(0, next);
            apply(d, ButtonType.OK);
            settled(d, s, "qa archivio", after);
            last = next;
        }
        String added = pressAdd(d);
        s.rollback().join();
        prova.check(await(() -> fx(() -> d.original().columns().getFirst().name()).equals(first)),
                "annullata la rinomina di una colonna, il progettista parte ancora da " + fx(() -> names(d)));
        String script = fx(d::script);
        prova.check(!script.contains("DROP COLUMN") && script.contains("RENAME COLUMN \"" + first + "\" TO \"qa_due\"")
                && script.contains("ADD COLUMN \"" + added + "\""), "annullata la rinomina di una colonna: " + script);
        apply(d, ButtonType.OK);
        after.add(added);
        settled(d, s, "qa archivio", after);
        ExecutionResult.Rows kept = (ExecutionResult.Rows) s.execute("SELECT COUNT(\"qa_due\") FROM \"qa archivio\"",
                ExecutionOptions.DEFAULT).join();
        prova.check(((Number) kept.rows().getFirst().getFirst()).intValue() == 1,
                "la colonna rinominata ha perso i valori: ne restano " + kept.rows());
        s.rollback().join();
    }

    // ------------------------------------------------------------ attrezzi

    /** Lo script è riuscito: la tabella ha quelle colonne, e nel progettista non resta niente da applicare. */
    private void settled(TableDesigner d, DatabaseSession s, String table, List<String> columns) throws Exception {
        prova.check(await(() -> columns(s, table).equals(columns)), table + " ha " + columns(s, table));
        // La struttura letta arriva dopo l'esito: conta quella, non ciò che si era chiesto.
        prova.check(await(() -> fx(() -> names(d).equals(columns) && d.script().isEmpty()
                && d.original() != null && d.original().table().name().equals(table))),
                "applicato lo script resta da applicare " + fx(d::script));
        ProvaFile.sleep(0.3);
        prova.check(fx(d::script).isEmpty() && fx(() -> names(d)).equals(columns), "riletta la tabella, il progettista ha "
                + fx(() -> names(d)) + " e propone " + fx(d::script));
        prova.check(fx(() -> window(I18n.t("nav.editTable")) == null), "la rilettura della tabella dà un errore");
    }

    private void addColumn(TableDesigner d, DatabaseSession s, String table, int size) throws Exception {
        String added = pressAdd(d);
        // Una rilettura che arriva adesso non deve buttare ciò che si è scritto.
        fx(() -> {
            d.follow(d.original());
            d.follow(d.original());
            return null;
        });
        prova.check(onlyAdds(d, table, added), "con una colonna in più lo script è " + fx(d::script));
        apply(d, ButtonType.OK);
        prova.check(await(() -> columns(s, table).size() == size), "la colonna non si aggiunge: " + columns(s, table));
        prova.check(await(() -> fx(d::script).isEmpty()), "aggiunta la colonna, lo script è " + fx(d::script));
    }

    private static boolean onlyAdds(TableDesigner d, String table, String column) throws Exception {
        String script = fx(d::script);
        return script.startsWith("ALTER TABLE") && script.contains("\"" + table + "\" ADD COLUMN \"" + column + "\"")
                && script.indexOf(';') == script.lastIndexOf(';');
    }

    private TableDesigner open(Runnable action) throws Exception {
        List<TableDesigner> before = fx(this::designers);
        Platform.runLater(action);
        prova.check(await(() -> fx(() -> designers().stream().anyMatch(d -> !before.contains(d)))),
                "il progettista non si apre");
        return fx(() -> designers().stream().filter(d -> !before.contains(d)).findFirst().orElseThrow());
    }

    private List<TableDesigner> designers() {
        return nodes(root).filter(TableDesigner.class::isInstance).map(TableDesigner.class::cast).toList();
    }

    private void apply(TableDesigner d, ButtonType answer) throws Exception {
        Button apply = fx(() -> button(d, "features.designer.apply"));
        Platform.runLater(apply::fire);
        press(I18n.t("tools.applyTitle"), answer);
    }

    private static void press(String title, ButtonType answer) throws Exception {
        Stage dialog = awaitWindow(title);
        Button b = fx(() -> (Button) ((DialogPane) dialog.getScene().getRoot()).lookupButton(answer));
        Platform.runLater(b::fire);
        await(() -> fx(() -> !dialog.isShowing()));
    }

    /** Preme «Aggiungi colonna» e dice come si chiama quella nuova. */
    private static String pressAdd(TableDesigner d) throws Exception {
        List<String> before = fx(() -> names(d));
        return fx(() -> {
            button(d, "features.designer.addColumn").fire();
            return names(d).stream().filter(n -> !before.contains(n)).findFirst().orElseThrow();
        });
    }

    private static Button button(TableDesigner d, String key) {
        return nodes(d).filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> I18n.t(key).equals(b.getText())).findFirst().orElseThrow();
    }

    private static void name(TableDesigner d, String name) throws Exception {
        fx(() -> {
            nodes(d).filter(TextField.class::isInstance).map(TextField.class::cast).findFirst().orElseThrow()
                    .setText(name);
            return null;
        });
    }

    @SuppressWarnings("unchecked")
    private static TableDesigner.ColumnRow row(TableDesigner d, String column) {
        return ((TableView<TableDesigner.ColumnRow>) d.lookup(".designer-columns")).getItems().stream()
                .filter(r -> column.equals(r.name.get())).findFirst().orElseThrow();
    }

    private static List<String> names(TableDesigner d) {
        return d.currentSpec().columns().stream().map(ColumnSpec::name).toList();
    }

    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false);
    }

    /** Le colonne che la tabella ha davvero, vuoto se non c'è. */
    private static List<String> columns(DatabaseSession s, String table) {
        return s.tableInfo(table(table)).exceptionally(e -> java.util.Optional.empty()).join().map(TableInfo::columns)
                .orElse(List.of()).stream().map(c -> c.name()).toList();
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}
