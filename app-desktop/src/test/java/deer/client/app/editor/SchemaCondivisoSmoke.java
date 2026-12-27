package deer.client.app.editor;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.ProvaFile;
import deer.client.app.grid.BulkEdit;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import javafx.scene.control.Button;

/**
 * Due schede sulla connessione condivisa e tre tabelle omonime, su H2: tornando alla prima scheda il
 * selettore dice lo schema che la sessione ha davvero, e «Salva» cambia solo la tabella letta. Poi lo stesso
 * dopo una riconnessione, con F5. Le tabelle si controllano ogni volta da un'altra connessione.
 */
public final class SchemaCondivisoSmoke {
    private static final String QUERY = "SELECT \"ID\", \"NOME\" FROM \"PERSONE\" ORDER BY \"ID\"";
    private static final List<String> SCHEMAS = List.of("FILIALE", "UFFICIO", "PUBLIC");

    private final AppContext app;
    private final ProvaFile prova;
    private final Function<ConnectionProfile, SqlEditorTab> openEditor;
    private String url;

    /** @param openEditor apre un editor vuoto su una connessione, sul thread JavaFX, e lo rende */
    public SchemaCondivisoSmoke(AppContext app, ProvaFile prova,
            Function<ConnectionProfile, SqlEditorTab> openEditor) {
        this.app = app;
        this.prova = prova;
        this.openEditor = openEditor;
    }

    public void steps() throws Exception {
        ConnectionProfile h2 = database();
        app.connections().save(h2);
        SqlEditorTab first = fx(() -> openEditor.apply(h2));
        SqlEditorTab second = null;
        try {
            choose(first, "FILIALE");
            second = fx(() -> openEditor.apply(h2));
            choose(second, "UFFICIO");

            fx(() -> {
                first.getTabPane().getSelectionModel().select(first);
                return null;
            });
            prova.check(await(() -> "UFFICIO".equals(schema(first))),
                    "tornando alla prima scheda il selettore dice " + schema(first));
            fx(() -> {
                first.runText(QUERY);
                return null;
            });
            reads(first, "ufficio");
            save(first, "[ufficio]");
            saved("dalla prima scheda", List.of("filiale", "[ufficio]", "public"));

            choose(first, "FILIALE");
            app.sessions().session(h2.id()).orElseThrow().forceClose().join();
            fx(() -> {
                first.refreshResult();
                return null;
            });
            reads(first, "filiale");
            prova.check("FILIALE".equals(schema(first)), "dopo la riconnessione il selettore dice " + schema(first));
            save(first, "[filiale]");
            saved("dopo la riconnessione e F5", List.of("[filiale]", "[ufficio]", "public"));
        } finally {
            SqlEditorTab other = second;
            fx(() -> {
                first.getTabPane().getTabs().remove(first);
                if (other != null) {
                    other.getTabPane().getTabs().remove(other);
                }
                return app.sessions().disconnect(h2.id());
            });
            app.connections().delete(h2.id());
        }
    }

    private ConnectionProfile database() throws Exception {
        Path db = Files.createTempDirectory("deer-schemi-condivisi").resolve("schemi");
        url = "jdbc:h2:file:" + db;
        try (var c = DriverManager.getConnection(url); var st = c.createStatement()) {
            for (String schema : SCHEMAS) {
                st.execute("CREATE SCHEMA IF NOT EXISTS " + schema);
                st.execute("CREATE TABLE " + schema + ".PERSONE (ID INT PRIMARY KEY, NOME VARCHAR(40))");
                st.execute("INSERT INTO " + schema + ".PERSONE VALUES (1, LOWER('" + schema + "'))");
            }
        }
        return new ConnectionProfile("smoke-h2-655", "Omonime (H2)", "h2", "", 0, db.toString(), "", "", Map.of(),
                Environment.DEV, "Prove", false, true, false, ConnectionOptions.DEFAULTS);
    }

    private void choose(SqlEditorTab tab, String schema) throws Exception {
        fx(() -> {
            tab.setActiveSchema(schema);
            return null;
        });
        prova.check(await(() -> schema.equals(schema(tab))), "lo schema " + schema + " non si sceglie: "
                + fx(tab::outputText));
    }

    private static String schema(SqlEditorTab tab) throws Exception {
        return fx(() -> tab.activeSchema().orElse(""));
    }

    private void reads(SqlEditorTab tab, String name) throws Exception {
        prova.check(await(() -> fx(() -> name.equals(shown(tab)) && tab.mainResults().isEditable())),
                "si aspettava «" + name + "» modificabile, la griglia mostra " + fx(() -> shown(tab)) + ": "
                        + fx(tab::outputText));
    }

    private static String shown(SqlEditorTab tab) {
        List<List<Object>> rows = tab.mainResults().shown();
        return rows.isEmpty() ? null : String.valueOf(rows.getFirst().get(1));
    }

    /** Mette il nome tra parentesi quadre e preme «Salva»; poi la griglia rilegge il nome nuovo. */
    private void save(SqlEditorTab tab, String expected) throws Exception {
        fx(() -> {
            tab.mainResults().selectCell(0, 1);
            tab.mainResults().features().bulkEdit(BulkEdit.affix("[", "]"));
            return null;
        });
        prova.check(await(() -> fx(() -> !saveButton(tab).isDisabled())), "«Salva» resta spento");
        fx(() -> {
            saveButton(tab).fire();
            return null;
        });
        prova.check(await(() -> fx(() -> !tab.mainResults().hasChanges() && expected.equals(shown(tab)))),
                "dopo il salvataggio la griglia mostra " + fx(() -> shown(tab)));
    }

    private static Button saveButton(SqlEditorTab tab) {
        String text = "✓ " + I18n.t("data.save");
        return nodes(tab.getContent()).filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> text.equals(b.getText())).findFirst()
                .orElseThrow(() -> new IllegalStateException("manca il pulsante " + text));
    }

    private void saved(String when, List<String> expected) throws Exception {
        List<String> names = new ArrayList<>();
        try (var c = DriverManager.getConnection(url); var st = c.createStatement()) {
            for (String schema : SCHEMAS) {
                try (var rs = st.executeQuery("SELECT NOME FROM " + schema + ".PERSONE")) {
                    names.add(rs.next() ? rs.getString(1) : null);
                }
            }
        }
        System.out.println("SMOKE schema condiviso: " + when + " " + SCHEMAS + "=" + names);
        prova.check(names.equals(expected), when + ": nelle tre tabelle c'è " + names + " e non " + expected);
    }
}
