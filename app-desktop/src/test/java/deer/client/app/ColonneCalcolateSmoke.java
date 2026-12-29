package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;

import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.grid.SqlGenerator;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.Exporters;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import javafx.scene.control.Tab;
import javafx.scene.control.TableView;

/**
 * «Genera SQL» e le righe copiate come {@code INSERT} non scrivono le colonne calcolate dal database:
 * dalla scheda Dati, dal risultato di un editor e da una connessione in sola lettura. Con un join, dove non si
 * sa quali siano, le istruzioni le hanno tutte e lo dicono.
 */
final class ColonneCalcolateSmoke {
    private static final String INSERT = "(\"id\", \"qta\") VALUES (41, 5);\n";

    private final AppContext app;
    private final MainWindow window;
    private final ProvaFile prova;
    private final Callable<Tab> selected;

    /** @param selected la scheda che si vede */
    ColonneCalcolateSmoke(AppContext app, MainWindow window, ProvaFile prova, Callable<Tab> selected) {
        this.app = app;
        this.window = window;
        this.prova = prova;
        this.selected = selected;
    }

    void steps() throws Exception {
        Path file = Files.createTempDirectory("deer-calcolate").resolve("cifre.db");
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + file); var st = c.createStatement()) {
            st.execute("CREATE TABLE cifre (id INTEGER PRIMARY KEY, qta INTEGER NOT NULL, doppio INTEGER"
                    + " GENERATED ALWAYS AS (qta * 2) STORED)");
            st.execute("INSERT INTO cifre (id, qta) VALUES (41, 5)");
        }
        for (boolean readOnly : List.of(false, true)) {
            String id = "calcolate-" + readOnly;
            ConnectionProfile p = new ConnectionProfile(id, id, "sqlite", "", 0, file.toString(), "", "", Map.of(),
                    Environment.DEV, "", readOnly, true, false, ConnectionOptions.DEFAULTS);
            app.connections().save(p);
            fx(() -> {
                window.openObject(p, new MetaNode(MetaKind.TABLE, "cifre", null, null, null, null, "", false),
                        ObjectEditorTab.Page.DATA);
                return null;
            });
            check(view(selected.call()), "\"cifre\"", !readOnly, id + ", scheda Dati");
            check(result(p, "SELECT * FROM cifre"), SqlGenerator.PLACEHOLDER_TABLE, !readOnly, id + ", editor");
        }
        joined();
        identity();
    }

    /**
     * Una chiave a cui il numero lo dà il database: l'{@code INSERT} chiede di scriverla, e l'{@code
     * UPDATE} la lascia stare anche senza una chiave primaria.
     */
    private void identity() throws Exception {
        Path file = Files.createTempDirectory("deer-identity").resolve("pezzi");
        ConnectionProfile p = new ConnectionProfile("identity-h2", "identity-h2", "h2", "", 0, file.toString(), "",
                "", Map.of(), Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS);
        app.connections().save(p);
        try (var c = DriverManager.getConnection("jdbc:h2:file:" + file); var st = c.createStatement()) {
            st.execute("CREATE TABLE pezzi (id INT GENERATED ALWAYS AS IDENTITY, nome VARCHAR(9))");
            st.execute("INSERT INTO pezzi (nome) VALUES ('vite')");
        }
        fx(() -> {
            window.openObject(p, new MetaNode(MetaKind.TABLE, "PEZZI", null, "PUBLIC", null, null, "", false),
                    ObjectEditorTab.Page.DATA);
            return null;
        });
        ResultsView data = view(selected.call());
        for (ResultsView view : List.of(data, result(p, "SELECT * FROM pezzi"))) {
            String where = "identity, " + (view == data ? "scheda Dati" : "editor");
            prova.check(await(() -> fx(() -> view.rowCount() == 1 && known(view))),
                    where + ": le colonne del server non arrivano");
            String values = " (\"ID\", \"NOME\") OVERRIDING SYSTEM VALUE VALUES (1, 'vite');\n";
            String insert = sql(view, SqlGenerator.Kind.INSERT);
            prova.check(insert.endsWith(values), where + ": " + insert);
            String copied = exported(view);
            String target = view == data ? insert.substring(0, insert.length() - values.length())
                    : "INSERT INTO \"risultato\"";
            prova.check(copied.equals(target + values), where + ", copia: " + copied);
            String update = sql(view, SqlGenerator.Kind.UPDATE);
            prova.check(update.endsWith(" SET \"NOME\" = 'vite' WHERE \"ID\" = 1 AND \"NOME\" = 'vite';\n"),
                    where + ": " + update);
        }
    }

    private void check(ResultsView view, String table, boolean key, String where) throws Exception {
        prova.check(await(() -> fx(() -> view.rowCount() == 1 && known(view) && view.isEditing() == key)),
                where + ": le colonne calcolate non arrivano");
        String insert = sql(view, SqlGenerator.Kind.INSERT);
        prova.check(insert.equals("INSERT INTO " + table + " " + INSERT), where + ": " + insert);
        String update = sql(view, SqlGenerator.Kind.UPDATE);
        // Senza le colonne chiave, che in sola lettura la griglia non ha, l'UPDATE le scrive e cerca con tutte.
        String expected = key ? " SET \"qta\" = 5 WHERE \"id\" = 41;\n"
                : " SET \"id\" = 41, \"qta\" = 5 WHERE \"id\" = 41 AND \"qta\" = 5 AND \"doppio\" = 10;\n";
        prova.check(update.equals("UPDATE " + table + expected), where + ": " + update);
        String copied = exported(view);
        // Le righe di una tabella restano sue anche nell'export; una query non ha una tabella.
        String target = table.equals(SqlGenerator.PLACEHOLDER_TABLE) ? "\"risultato\"" : table;
        prova.check(copied.equals("INSERT INTO " + target + " " + INSERT), where + ", copia: " + copied);
    }

    private void joined() throws Exception {
        ConnectionProfile p = app.connections().byId("calcolate-false").orElseThrow();
        ResultsView view = result(p, "SELECT a.id, a.doppio FROM cifre a JOIN cifre b ON a.id = b.id");
        prova.check(await(() -> fx(() -> view.rowCount() == 1)), "il join non ha righe");
        String copied = exported(view);
        prova.check(copied.equals("-- " + I18n.t("grid.sql.computedUnknown")
                + "\nINSERT INTO \"risultato\" (\"id\", \"doppio\") VALUES (41, 10);\n"), "join: " + copied);
    }

    private static boolean known(ResultsView view) {
        return view.exportOptions(ExportFormat.SQL_INSERT).computedColumns().in(view.columns()).isPresent();
    }

    private static String sql(ResultsView view, SqlGenerator.Kind kind) throws Exception {
        return fx(() -> {
            ((TableView<?>) view.lookup(".table-view")).getSelectionModel().select(0);
            return view.generateSql(kind);
        });
    }

    /** Come «Copia come INSERT» e «Righe caricate». */
    private static String exported(ResultsView view) throws Exception {
        return fx(() -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (var writer = Exporters.open(ExportFormat.SQL_INSERT, out, view.exportOptions(ExportFormat.SQL_INSERT).withBom(false))) {
                view.snapshotRows().writeTo(writer, () -> false);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return out.toString(StandardCharsets.UTF_8);
        });
    }

    private ResultsView result(ConnectionProfile p, String sql) throws Exception {
        fx(() -> {
            window.openEditor(p, sql, true);
            return null;
        });
        return fx(((SqlEditorTab) selected.call())::mainResults);
    }

    private ResultsView view(Tab tab) throws Exception {
        prova.check(await(() -> fx(() -> nodes(tab.getContent()).anyMatch(ResultsView.class::isInstance))),
                "la scheda Dati non si apre");
        return fx(() -> nodes(tab.getContent()).filter(ResultsView.class::isInstance).map(ResultsView.class::cast)
                .findFirst().orElseThrow());
    }
}
