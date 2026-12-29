package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitOk;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;
import static deer.client.app.ProvaFile.window;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.DataModel.Attribute;
import deer.client.analysis.model.DataModel.Entity;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.features.SchemaCompareView;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.model.ModelCompareWindow;
import deer.client.app.model.ModelDesignerWindow;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.LogicalType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.TextInputControl;
import javafx.stage.Stage;

/**
 * Un passo del modo «connessione-in-uso»: lo script di un confronto si apre e si esegue solo sul
 * database che è stato confrontato. Due database H2, A e B, hanno la stessa tabella UFFICIO.CLIENTI: dopo
 * ogni script si legge da fuori quale dei due è cambiato.
 */
final class DestinazioneScriptSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow main;
    private final ProvaFile prova;
    private final String base;
    /** Apre il confronto dal menu «Strumenti». */
    private final Runnable menu;
    private ConnectionProfile a;
    private ConnectionProfile b;

    DestinazioneScriptSmoke(Stage stage, AppContext app, MainWindow main, ProvaFile prova, String base,
            Runnable menu) {
        this.stage = stage;
        this.app = app;
        this.main = main;
        this.prova = prova;
        this.base = base;
        this.menu = menu;
    }

    void steps() throws Exception {
        Path folder = Files.createTempDirectory("deer-destinazione");
        a = database(folder, "a", "Archivio 666", "CREATE SCHEMA MODELLO",
                "CREATE TABLE MODELLO.CLIENTI (ID INT PRIMARY KEY)");
        b = database(folder, "b", "Ufficio 666");
        prova.check("NOTA".equals(note(a)) && "NOTA".equals(note(b)), "i database di prova non sono pronti");
        try {
            fromNavigator();
            fromMenu();
            sameDatabase();
            staleChoices();
            lostConnection();
            model();
        } finally {
            fx(() -> {
                app.connections().drop(a.id());
                app.connections().drop(b.id());
                return null;
            });
        }
    }

    // ------------------------------------------------------------ confronto di schemi

    /** Aperto da A, con B come destinazione. */
    private void fromNavigator() throws Exception {
        SchemaCompareView view = fx(() -> {
            main.compareSchemas(a, "MODELLO");
            return view();
        });
        compare(view, a, "MODELLO", b, "UFFICIO");
        prova.check(fx(view::script).contains("DROP COLUMN \"NOTA\""), "script inatteso: " + fx(view::script));
        prova.check(targetText(view).contains("Ufficio 666") && targetText(view).contains(b.database())
                && targetText(view).contains("UFFICIO"), "la destinazione non si legge: " + targetText(view));
        fx(() -> {
            UiSmoke.snapshot(stage, base + "-destinazione-script.png");
            return null;
        });
        SqlEditorTab editor = open(view, b);
        run(editor, b);
        prova.check("".equals(note(b)), "lo script non ha cambiato la destinazione");
        prova.check("NOTA".equals(note(a)), "lo script ha cambiato la sorgente");
    }

    /** Dal menu, con l'editor davanti su B e i lati scambiati: la destinazione è A. */
    private void fromMenu() throws Exception {
        update(b, "ALTER TABLE UFFICIO.CLIENTI ADD COLUMN NOTA VARCHAR(40)");
        update(b, "ALTER TABLE UFFICIO.CLIENTI ADD COLUMN EXTRA INT");
        SchemaCompareView view = fx(() -> {
            menu.run();
            return view();
        });
        compare(view, b, "UFFICIO", a, "UFFICIO");
        run(open(view, a), null);
        prova.check(await(() -> columns(a).contains("EXTRA")), "con i lati scambiati A non cambia: " + columns(a));
        prova.check(columns(b).equals(List.of("ID", "NOTA", "EXTRA")), "con i lati scambiati cambia B: " + columns(b));
        update(a, "ALTER TABLE UFFICIO.CLIENTI DROP COLUMN EXTRA");
        update(b, "ALTER TABLE UFFICIO.CLIENTI DROP COLUMN EXTRA");
    }

    /** Due schemi di A: cambia UFFICIO, non MODELLO né B. */
    private void sameDatabase() throws Exception {
        SchemaCompareView view = fx(() -> {
            main.compareSchemas(b, null);
            return view();
        });
        compare(view, a, "MODELLO", a, "UFFICIO");
        run(open(view, a), a);
        prova.check("".equals(note(a)) && "NOTA".equals(note(b)), "due schemi di A: A " + columns(a) + " B "
                + columns(b));
        update(a, "ALTER TABLE UFFICIO.CLIENTI ADD COLUMN NOTA VARCHAR(40)");
    }

    /** Una scelta cambiata toglie lo script; un confronto in corso con le scelte di prima si scarta. */
    private void staleChoices() throws Exception {
        SchemaCompareView view = fx(() -> {
            main.compareSchemas(a, "MODELLO");
            return view();
        });
        compare(view, a, "MODELLO", b, "UFFICIO");
        fx(() -> {
            view.setTarget(a, "UFFICIO");
            return null;
        });
        nothing(view, "destinazione cambiata");
        compare(view, a, "MODELLO", a, "UFFICIO");
        choose(view, 3, "PUBLIC");
        nothing(view, "schema cambiato");
        compare(view, a, "MODELLO", b, "UFFICIO");
        fx(() -> {
            CheckBox option = labelled(view, CheckBox.class, I18n.t("features.compare.ignoreCase"));
            option.setSelected(!option.isSelected());
            return null;
        });
        nothing(view, "opzione cambiata");

        // Il confronto parte per B e la destinazione diventa A prima dell'esito.
        try (LetturaFerma _ = new LetturaFerma(b)) {
            fx(() -> {
                view.compare();
                view.setTarget(a, "UFFICIO");
                return null;
            });
            ready(view, a, "UFFICIO");
        }
        ProvaFile.sleep(0.5);
        nothing(view, "destinazione cambiata durante il confronto");
    }

    /** La destinazione tolta dall'elenco, o portata altrove: lo script non si apre su un'altra connessione. */
    private void lostConnection() throws Exception {
        for (boolean removed : new boolean[] {true, false}) {
            SchemaCompareView view = fx(() -> {
                main.compareSchemas(a, "MODELLO");
                return view();
            });
            compare(view, a, "MODELLO", b, "UFFICIO");
            fx(() -> {
                if (removed) {
                    app.connections().drop(b.id());
                } else {
                    keep(new ConnectionProfile(b.id(), b.name(), "h2", "", 0, a.database(), "", "", Map.of(),
                            Environment.DEV, "Prove", false, true, false, ConnectionOptions.DEFAULTS));
                }
                return null;
            });
            Object before = fx(this::front);
            Platform.runLater(view::openScript);
            Button ok = awaitOk(I18n.t("features.compare.title"));
            String said = text(I18n.t("features.compare.title"));
            fx(() -> {
                ok.fire();
                return null;
            });
            prova.check(said.contains(I18n.t(removed ? "features.compare.targetGone" : "features.compare.targetMoved",
                    b.name())), "destinazione persa: l'avviso dice " + said);
            prova.check(fx(this::front) == before, "destinazione persa: si è aperto un editor");
            prova.check(fx(view::script).isEmpty(), "destinazione persa: lo script resta");
            fx(() -> {
                keep(b);
                return null;
            });
        }
        prova.check("NOTA".equals(note(a)) && "NOTA".equals(note(b)), "destinazione persa: un database è cambiato");
    }

    // ------------------------------------------------------------ confronto del modello

    /** Lo script del modello vale per la connessione, lo schema, le opzioni e il modello con cui è nato. */
    private void model() throws Exception {
        ModelDesignerWindow designer = fx(() -> ModelDesignerWindow.show(app));
        fx(() -> {
            designer.change(m -> m.withEntity(Entity.of("CLIENTI", List.of(
                    Attribute.of("ID", LogicalType.of(LogicalType.Kind.INTEGER), true)), List.of("ID"))));
            return null;
        });
        ModelCompareWindow window = fx(designer::openCompare);
        Scene scene = window.stage().getScene();
        compareModel(window, b, "UFFICIO");
        prova.check(targetText(scene.getRoot()).contains("Ufficio 666"), "modello: la destinazione non si legge");

        fx(() -> {
            window.choose(a);
            return null;
        });
        noScript(window, "connessione cambiata");
        compareModel(window, a, "UFFICIO");
        pickSchema(scene, "MODELLO");
        noScript(window, "schema cambiato");
        compareModel(window, b, "UFFICIO");
        DataModel before = fx(designer::model);
        fx(() -> {
            designer.change(m -> m.withName("Un altro nome"));
            return null;
        });
        noScript(window, "modello cambiato");
        fx(() -> {
            designer.replace(before, null, true);
            return null;
        });

        // Il confronto parte per B e la connessione diventa A prima dell'esito.
        CompletableFuture<?> late;
        try (LetturaFerma _ = new LetturaFerma(b)) {
            late = fx(() -> {
                var running = window.compare();
                window.choose(a);
                return running;
            });
        }
        prova.check(await(late::isDone) && late.isCompletedExceptionally(), "modello: l'esito vecchio è arrivato");
        noScript(window, "connessione cambiata durante il confronto");

        compareModel(window, b, "UFFICIO");
        fx(() -> {
            UiSmoke.snapshot(window.stage(), base + "-destinazione-modello.png");
            return null;
        });
        String title = I18n.t("model.compare.apply");
        Platform.runLater(() -> labelled(scene.getRoot(), Button.class, title).fire());
        prova.check(await(() -> fx(() -> window(title) != null)), "modello: la finestra dello script non si apre");
        Platform.runLater(() -> labelled(window(title).getScene().getRoot(), Button.class,
                I18n.t("objects.run")).fire());
        // La conferma ha lo stesso titolo: è quella con il testo della domanda.
        String question = I18n.t("objects.confirmRunIn", b.name(), b.environment(), b.database());
        prova.check(await(() -> fx(() -> confirmation(question) != null)), "modello: la conferma non dice «" + question
                + "»");
        fx(() -> {
            ((Button) confirmation(question).lookupButton(javafx.scene.control.ButtonType.OK)).fire();
            return null;
        });
        prova.check(await(() -> "".equals(note(b))), "modello: lo script non ha cambiato B");
        prova.check("NOTA".equals(note(a)), "modello: lo script ha cambiato A");
        prova.check(await(() -> fx(() -> window.last() != null && window.last().isEmpty())),
                "modello: il confronto dopo lo script non è vuoto");
        fx(() -> {
            window.stage().close();
            designer.replace(DataModel.empty(""), null, true);
            designer.stage().close();
            return null;
        });
    }

    private void compareModel(ModelCompareWindow window, ConnectionProfile profile, String schema) throws Exception {
        fx(() -> {
            window.choose(profile);
            return null;
        });
        pickSchema(window.stage().getScene(), schema);
        fx(window::compare).join();
        prova.check(fx(() -> window.last() != null && window.last().script().contains("\"NOTA\"")),
                "modello: script inatteso su " + profile.name());
    }

    private void noScript(ModelCompareWindow window, String step) throws Exception {
        prova.check(fx(() -> window.last() == null && labelled(window.stage().getScene().getRoot(), Button.class,
                I18n.t("model.compare.apply")).isDisabled()), "modello, " + step + ": lo script resta eseguibile");
    }

    private void pickSchema(Scene scene, String schema) throws Exception {
        prova.check(await(() -> fx(() -> pick(combos(scene.getRoot()).get(1), schema))), "modello: manca lo schema "
                + schema);
    }

    private static DialogPane confirmation(String question) {
        return javafx.stage.Window.getWindows().stream().filter(w -> w.getScene() != null
                && w.getScene().getRoot() instanceof DialogPane p && p.getContentText() != null
                && p.getContentText().startsWith(question)).map(w -> (DialogPane) w.getScene().getRoot()).findFirst()
                .orElse(null);
    }

    // ------------------------------------------------------------ passi comuni

    /** Sceglie i due lati, confronta e aspetta l'esito. */
    private void compare(SchemaCompareView view, ConnectionProfile source, String from, ConnectionProfile target,
            String to) throws Exception {
        fx(() -> {
            view.setSource(source, from);
            view.setTarget(target, to);
            return null;
        });
        prova.check(await(() -> fx(() -> chosen(view, 1, from) && chosen(view, 3, to))), "schemi non letti");
        choose(view, 1, from);
        choose(view, 3, to);
        fx(() -> {
            view.compare();
            return null;
        });
        prova.check(await(() -> fx(() -> view.result().isPresent())), "il confronto non arriva");
    }

    private void ready(SchemaCompareView view, ConnectionProfile target, String schema) throws Exception {
        prova.check(await(() -> fx(() -> target.equals(combos(view).get(2).getValue()) && chosen(view, 3, schema))),
                "schemi della nuova destinazione non letti");
    }

    private void nothing(SchemaCompareView view, String step) throws Exception {
        Object before = fx(this::front);
        fx(() -> {
            view.openScript();
            return null;
        });
        prova.check(fx(() -> view.script().isEmpty() && view.result().isEmpty() && view.migrationStatements().isEmpty()
                && view.sideNames().isEmpty()), step + ": lo script di prima resta");
        prova.check(targetText(view).isEmpty(), step + ": si legge ancora una destinazione");
        prova.check(fx(this::front) == before, step + ": lo script di prima si apre");
    }

    private SqlEditorTab open(SchemaCompareView view, ConnectionProfile expected) throws Exception {
        String script = fx(view::script);
        fx(() -> {
            labelled(view, Button.class, I18n.t("features.designer.openInEditor")).fire();
            return null;
        });
        if (!(fx(this::front) instanceof SqlEditorTab editor)) {
            throw new IllegalStateException("lo script non si apre in un editor");
        }
        prova.check(fx(() -> editor.profile().map(ConnectionProfile::id)).equals(
                java.util.Optional.of(expected.id())), "l'editor è su " + fx(editor::profile) + " e non su "
                        + expected.name());
        prova.check(fx(() -> editor.code().getText()).equals(script), "l'editor non ha lo script");
        System.out.println("SMOKE destinazione script: aperto su " + expected.name());
        return editor;
    }

    /**
     * Esegue lo script.
     *
     * @param asked la connessione che la conferma deve nominare, o {@code null} se non c'è niente da confermare
     */
    private void run(SqlEditorTab editor, ConnectionProfile asked) throws Exception {
        Platform.runLater(() -> editor.runText(editor.code().getText()));
        if (asked != null) {
            String title = I18n.t("editor.confirm.title");
            Button ok = awaitOk(title);
            String said = text(title);
            prova.check(said.contains("«" + asked.name() + "»") && said.contains("«" + asked.database() + "»"),
                    "la conferma non nomina connessione e database: " + said);
            fx(() -> {
                ok.fire();
                return null;
            });
        }
        prova.check(await(() -> fx(() -> !editor.isRunning())), "lo script non finisce");
    }

    private void choose(SchemaCompareView view, int combo, String schema) throws Exception {
        prova.check(fx(() -> pick(combos(view).get(combo), schema)), "manca lo schema " + schema);
    }

    private static boolean chosen(SchemaCompareView view, int combo, String schema) {
        return combos(view).get(combo).getItems().stream().anyMatch(named(schema));
    }

    @SuppressWarnings("unchecked")
    private static boolean pick(ComboBox<?> combo, String schema) {
        return combo.getItems().stream().filter(named(schema)).findFirst().map(ref -> {
            ((ComboBox<Object>) combo).setValue(ref);
            return true;
        }).orElse(false);
    }

    private static Predicate<Object> named(String schema) {
        return ref -> ref instanceof SchemaRef r && Objects.equals(schema, r.schema());
    }

    private static List<ComboBox<?>> combos(Node root) {
        return nodes(root).filter(ComboBox.class::isInstance).<ComboBox<?>>map(n -> (ComboBox<?>) n).toList();
    }

    private static <T extends Labeled> T labelled(Node root, Class<T> type, String text) {
        return nodes(root).filter(type::isInstance).map(type::cast).filter(n -> text.equals(n.getText())).findFirst()
                .orElseThrow(() -> new IllegalStateException("manca «" + text + "»"));
    }

    private static String targetText(Node root) throws Exception {
        return fx(() -> root.lookup("#script-target") instanceof Label l && l.isVisible() ? l.getText() : "");
    }

    private static String text(String title) throws Exception {
        return fx(() -> window(title).getScene().getRoot() instanceof DialogPane p
                ? p.getContent() instanceof TextInputControl area ? area.getText() : p.getContentText() : "");
    }

    private Object front() {
        return nodes(stage.getScene().getRoot()).filter(n -> n.getStyleClass().contains("editor-tabs"))
                .map(javafx.scene.control.TabPane.class::cast).findFirst().orElseThrow().getSelectionModel()
                .getSelectedItem();
    }

    private SchemaCompareView view() {
        return (SchemaCompareView) ((javafx.scene.control.Tab) front()).getContent();
    }

    // ------------------------------------------------------------ database

    private ConnectionProfile database(Path folder, String file, String name, String... more) throws Exception {
        Path db = folder.resolve(file);
        ConnectionProfile p = new ConnectionProfile("smoke-h2-666-" + file, name, "h2", "", 0, db.toString(), "", "",
                Map.of(), Environment.DEV, "Prove", false, true, false, ConnectionOptions.DEFAULTS);
        update(p, more);
        update(p, "CREATE SCHEMA UFFICIO",
                "CREATE TABLE UFFICIO.CLIENTI (ID INT PRIMARY KEY, NOTA VARCHAR(40))",
                "INSERT INTO UFFICIO.CLIENTI VALUES (2, 'DA TENERE')");
        fx(() -> {
            keep(p);
            return null;
        });
        return p;
    }

    private void keep(ConnectionProfile p) {
        try {
            app.connections().keep(p);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static void update(ConnectionProfile p, String... statements) throws SQLException {
        try (var c = DriverManager.getConnection("jdbc:h2:file:" + p.database()); var st = c.createStatement()) {
            for (String sql : statements) {
                st.execute(sql);
            }
        }
    }

    /** «NOTA» se la colonna c'è ancora, letta da un'altra connessione. */
    private static String note(ConnectionProfile p) throws SQLException {
        return columns(p).contains("NOTA") ? "NOTA" : "";
    }

    private static List<String> columns(ConnectionProfile p) throws SQLException {
        try (var c = DriverManager.getConnection("jdbc:h2:file:" + p.database()); var st = c.createStatement();
                var rs = st.executeQuery("SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA ="
                        + " 'UFFICIO' AND TABLE_NAME = 'CLIENTI' ORDER BY ORDINAL_POSITION")) {
            List<String> names = new java.util.ArrayList<>();
            while (rs.next()) {
                names.add(rs.getString(1));
            }
            return names;
        }
    }

    /**
     * Finché è aperta, i metadati di una connessione non si leggono. Una lettura finita prima che la prova cambi
     * scelta darebbe subito un esito giusto: succede quando il computer ferma per un attimo il thread JavaFX.
     */
    private final class LetturaFerma implements AutoCloseable {
        private final CompletableFuture<Void> free = new CompletableFuture<>();

        LetturaFerma(ConnectionProfile profile) throws Exception {
            CompletableFuture<Void> started = new CompletableFuture<>();
            app.sessions().session(profile.id()).orElseThrow().metadata().read(connection -> {
                started.complete(null);
                return free.join();
            });
            started.get(30, TimeUnit.SECONDS);
        }

        @Override
        public void close() {
            free.complete(null);
        }
    }
}
