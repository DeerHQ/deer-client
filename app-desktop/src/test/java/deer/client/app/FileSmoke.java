package deer.client.app;

import deer.client.app.transfer.ChangedValues;
import deer.client.app.transfer.ClipboardTables;
import deer.client.app.transfer.CopyTableDialog;
import deer.client.app.transfer.DataFilesDialog;
import deer.client.app.transfer.FederatedCopy;
import deer.client.app.transfer.FederationDialog;
import deer.client.app.transfer.LocalDataStore;
import deer.client.app.transfer.LocalEngine;
import deer.client.app.transfer.ParquetExport;
import deer.client.app.transfer.PasteTableDialog;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.TableCopy;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.PastedTable;
import deer.client.transfer.RecordReader;
import deer.client.transfer.RowWriter;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.PopupWindow;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «file» di {@link UiSmoke}: i dati in entrata e in uscita con il
 * motore locale, sulla connessione SQLite di prova. File di dati come tabelle
 * (CSV, TSV, JSON, JSON Lines, Parquet, Excel) con una JOIN tra file e i file
 * d'origine intatti; una query federata con due copie locali (SQLite e file),
 * commento e ora della copia, JOIN tra le due; export Parquet in streaming e
 * riletto con l'import; export DbUnit; tabella nuova dagli appunti HTML;
 * «Copia tabella in…»; copia della griglia come tabella HTML. Apre ogni
 * finestra nuova, ne salva uno screenshot e la chiude. Dove il motore locale
 * non ha la libreria nativa controlla che le voci siano spente con il motivo.
 *
 * <p>Il driver del motore arriva come dopo un download accettato: il jar di
 * Maven Central dei test si copia nella libreria dei driver.
 */
final class FileSmoke {
    private static final String JOIN = "SELECT c.nome, count(*) AS ordini, sum(o.totale) AS totale FROM clienti c "
            + "JOIN ordini o ON o.cliente = c.id GROUP BY c.nome ORDER BY c.nome";

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile sqlite;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private Path work;
    private LocalEngine.Engine engine;
    private ConnectionProfile files;
    private ConnectionProfile federation;
    private final Map<Path, byte[]> hashes = new HashMap<>();

    FileSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile sqlite, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.sqlite = sqlite;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        var reason = LocalEngine.unavailable(app);
        if (reason.isPresent()) {
            // macOS su Intel: il driver non ha la libreria nativa. Le voci ci sono, spente, con il motivo.
            System.out.println("SMOKE file: motore locale non disponibile: " + reason.get());
            List<MenuItem> items = menuItems();
            check(items.stream().anyMatch(i -> i.isDisable() && i.getText().contains(reason.get())),
                    "le voci dei file di dati non sono spente con il motivo");
            end();
            return;
        }
        try {
            String home = System.getenv("DEER_CLIENT_HOME");
            work = home == null ? Files.createTempDirectory("deer-file") : Files.createDirectories(Path.of(home,
                    "file-smoke"));
            engine = LocalEngine.find(app).orElseThrow();
            check(installDriver(app, engine), "driver del motore locale non pronto");
            writeFiles();
        } catch (Exception e) {
            fail("preparazione: " + e);
            end();
            return;
        }
        List<MenuItem> items = menuItems();
        check(items.stream().filter(i -> !i.isDisable()).count() >= 3, "voci del menu File: " + items.stream()
                .map(MenuItem::getText).toList());
        dataFiles();
    }

    /** Le voci del motore locale nel menu File. */
    private List<MenuItem> menuItems() {
        List<MenuItem> out = new ArrayList<>();
        if (stage.getScene().getRoot().lookup(".menu-bar") instanceof MenuBar bar) {
            for (MenuItem i : bar.getMenus().getFirst().getItems().stream()
                    .flatMap(m -> m instanceof javafx.scene.control.Menu sub ? sub.getItems().stream()
                            : java.util.stream.Stream.of(m)).toList()) {
                String t = i.getText() == null ? "" : i.getText();
                if (t.startsWith(I18n.t("datafiles.openFiles")) || t.startsWith(I18n.t("datafiles.openFolder"))
                        || t.startsWith(I18n.t("federation.new"))) {
                    out.add(i);
                }
            }
        }
        return out;
    }

    /** Il jar del driver nella libreria dei driver, come dopo un download accettato; falso se poi non è pronto. */
    static boolean installDriver(AppContext app, LocalEngine.Engine engine) throws Exception {
        var artifact = ((DriverSource.Download) engine.plugin().driverSource()).artifact();
        Path target = app.drivers().jarOf(artifact);
        if (!Files.exists(target)) {
            Path jar = Path.of(Class.forName("org.duckdb.DuckDBDriver", false, FileSmoke.class.getClassLoader())
                    .getProtectionDomain().getCodeSource().getLocation().toURI());
            Files.createDirectories(target.getParent());
            Files.copy(jar, target);
        }
        return app.drivers().isReady(engine.plugin().driverSource());
    }

    private Path data() {
        return work.resolve("dati");
    }

    private void writeFiles() throws Exception {
        Path dir = Files.createDirectories(data());
        try (var s = Files.list(dir)) {
            for (Path p : s.toList()) {
                Files.delete(p);
            }
        }
        Files.writeString(dir.resolve("clienti.csv"), "id;nome\n1;Ada\n2;Grace\n3;Alan\n");
        Files.writeString(dir.resolve("ordini.tsv"), "id\tcliente\ttotale\n1\t1\t10.5\n2\t1\t4.5\n3\t2\t7\n");
        Files.writeString(dir.resolve("note.json"), "[{\"cliente\": 1, \"nota\": \"vip\"}]");
        Files.writeString(dir.resolve("eventi.ndjson"), "{\"cliente\": 2, \"tipo\": \"login\"}\n");
        try (RowWriter w = Exporters.open(ExportFormat.XLSX, dir.resolve("listino.xlsx"), ExportOptions.defaults())) {
            w.start(List.of(new ColumnInfo("codice", "VARCHAR", Types.VARCHAR),
                    new ColumnInfo("prezzo", "DECIMAL", Types.DECIMAL)));
            w.row(List.of("A1", new BigDecimal("9.90")));
            w.row(List.of("B2", new BigDecimal("12")));
            w.end();
        }
        // La preparazione dei file non è un'azione dell'interfaccia: il motore locale scrive su un altro
        // thread, così la guardia JDBC della prova conta solo ciò che fa l'applicazione.
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                try (RowWriter w = ParquetExport.open(app, engine, dir.resolve("livelli.parquet"))) {
                    w.start(List.of(new ColumnInfo("cliente", "int", Types.INTEGER),
                            new ColumnInfo("livello", "text", Types.VARCHAR)));
                    w.row(List.of(1, "oro"));
                    w.row(List.of(2, "argento"));
                    w.end();
                }
            } catch (Exception e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }).join();
        try (var s = Files.list(dir)) {
            for (Path p : s.toList()) {
                hashes.put(p, sha(p));
            }
        }
    }

    private static byte[] sha(Path p) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p));
    }

    // ------------------------------------------------------------------ file di dati

    private void dataFiles() {
        List<Path> list;
        try {
            list = deer.client.transfer.DataFileTables.filesIn(data());
        } catch (Exception e) {
            fail("cartella: " + e);
            end();
            return;
        }
        DataFilesDialog.create(app, engine, "smoke", list, data()).whenComplete((r, e) -> Platform.runLater(() -> {
            if (e != null) {
                fail("file di dati: " + e);
                end();
                return;
            }
            files = r.profile();
            check(r.loaded().size() == 6 && r.loaded().stream().allMatch(l -> l.ok()), "file aperti: " + r.loaded());
            System.out.println("SMOKE file: " + r.loaded().stream().map(l -> l.source().table() + (l.view() ? "=vista"
                    : "=tabella")).toList());
            rows(files, JOIN, rows -> {
                check(rows.equals(List.of(List.of("Ada", "2", "15.0"), List.of("Grace", "1", "7.0"))),
                        "JOIN tra file: " + rows);
                rows(files, "SELECT c.nome, l.livello, p.prezzo, typeof(p.prezzo) FROM clienti c "
                        + "JOIN livelli l ON l.cliente = c.id "
                        + "CROSS JOIN listino p WHERE p.codice = 'A1' ORDER BY c.id", more -> {
                            check(more.equals(List.of(List.of("Ada", "oro", "9.90", "DECIMAL(18,2)"),
                                            List.of("Grace", "argento", "9.90", "DECIMAL(18,2)"))),
                                    "Parquet ed Excel: " + more);
                            window.openEditor(files, JOIN, true);
                            later(2.0, () -> {
                                UiSmoke.snapshot(stage, base + "-file-dati.png");
                                for (var h : hashes.entrySet()) {
                                    try {
                                        check(Arrays.equals(h.getValue(), sha(h.getKey())), "file cambiato: "
                                                + h.getKey().getFileName());
                                    } catch (Exception ex) {
                                        fail("hash: " + ex);
                                    }
                                }
                                gridCopy();
                            });
                        });
            });
        }));
    }

    /** La griglia del risultato si copia anche come tabella HTML. */
    private void gridCopy() {
        TableView<?> grid = null;
        for (var n : stage.getScene().getRoot().lookupAll(".table-view")) {
            if (n instanceof TableView<?> t && t.isVisible() && t.getItems().size() == 2) {
                grid = t;
            }
        }
        if (grid == null) {
            fail("griglia del risultato non trovata");
        } else {
            grid.getSelectionModel().selectAll();
            boolean mac = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("mac");
            grid.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.C, false, !mac, false, mac));
            Clipboard cb = Clipboard.getSystemClipboard();
            check(cb.hasHtml() && cb.getHtml().contains("<td>Ada</td>"), "copia HTML della griglia");
            check(cb.hasString() && cb.getString().contains("Ada\t"), "copia TSV della griglia");
        }
        federation();
    }

    // ------------------------------------------------------------------ query federata

    private void federation() {
        // Fuori dal thread JavaFX, come la finestra che la crea.
        app.inBackground(() -> FederationDialog.createProfile(app, engine, "smoke", List.of(sqlite, files)))
                .whenComplete((made, e) -> Platform.runLater(() -> {
                    if (e != null) {
                        fail("federata: " + e);
                        parquet();
                        return;
                    }
                    federation = made;
                    copies();
                }));
    }

    private void copies() {
        CompletableFuture<Long> first = new FederatedCopy().run(app, engine, federation, new FederatedCopy.Spec(
                sqlite, "SELECT * FROM clienti", "negozio", "clienti", 0));
        first.thenCompose(n -> new FederatedCopy().run(app, engine, federation, new FederatedCopy.Spec(files,
                "SELECT * FROM ordini", "file", "ordini", 2))).whenComplete((n, e) -> Platform.runLater(() -> {
                    if (e != null) {
                        fail("copie federate: " + e);
                        parquet();
                        return;
                    }
                    check(n == 2, "limite di righe: " + n);
                    var fed = LocalDataStore.load(app).federation(federation.id());
                    check(fed.isPresent() && fed.get().copies().size() == 2 && fed.get().copies().stream()
                            .allMatch(c -> !c.takenAt().isBlank()), "copie ricordate: " + fed);
                    rows(federation, "SELECT c.nome, o.totale FROM negozio.clienti c JOIN file.ordini o "
                            + "ON o.cliente = c.id ORDER BY o.id", joined -> {
                                check(joined.equals(List.of(List.of("Ada", "10.5"), List.of("Ada", "4.5"))),
                                        "JOIN federata: " + joined);
                                rows(federation, "SELECT comment FROM duckdb_tables() WHERE schema_name = 'negozio'"
                                        + " AND table_name = 'clienti'", comment -> {
                                            check(!comment.isEmpty() && comment.getFirst().getFirst()
                                                    .startsWith("Copia locale"), "commento della copia: " + comment);
                                            failedRefresh();
                                        });
                            });
                }));
    }

    /** Un aggiornamento che fallisce o si annulla lascia la copia di prima, nel database e nell'elenco. */
    private void failedRefresh() {
        var before = LocalDataStore.load(app).federation(federation.id()).orElseThrow().copies();
        FederatedCopy half = new FederatedCopy();
        CompletableFuture<String> run = new FederatedCopy().run(app, engine, federation, new FederatedCopy.Spec(
                sqlite, "SELECT * FROM clienti_spariti", "negozio", "clienti", 0)).handle((n, e) -> e)
                .thenCompose(error -> {
                    CompletableFuture<Throwable> stopped = new CompletableFuture<>();
                    Platform.runLater(() -> half.run(app, engine, federation, new FederatedCopy.Spec(sqlite,
                            "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n) SELECT i FROM n",
                            "negozio", "clienti", 0)).whenComplete((n, e) -> stopped.complete(e)));
                    Thread.ofVirtual().start(() -> {
                        try {
                            while (half.rows() < 3000 && !stopped.isDone()) {
                                Thread.sleep(5);
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        half.cancel();
                    });
                    return stopped.thenApply(e -> "errore=" + (error != null) + " annullata=" + (e != null));
                });
        run.whenComplete((said, e) -> Platform.runLater(() -> {
            System.out.println("SMOKE copia federata non riuscita: " + said + " dopo " + half.rows() + " righe");
            check("errore=true annullata=true".equals(said), "aggiornamenti falliti: " + said + " " + e);
            var after = LocalDataStore.load(app).federation(federation.id()).orElseThrow().copies();
            check(after.equals(before), "elenco delle copie cambiato: " + after);
            rows(federation, "SELECT count(*), (SELECT comment FROM duckdb_tables() WHERE schema_name = 'negozio' "
                    + "AND table_name = 'clienti') FROM negozio.clienti WHERE nome = 'Ada'", kept -> {
                        check(kept.size() == 1 && kept.getFirst().getFirst().equals("1")
                                && String.valueOf(kept.getFirst().get(1)).startsWith("Copia locale"),
                                "la copia di prima non c'è più: " + kept);
                        federationWindows();
                    });
        }));
    }

    private void federationWindows() {
        List<Runnable> opens = List.of(
                () -> FederationDialog.showCopies(app, federation, () -> { }),
                () -> FederationDialog.importInto(app, federation, () -> { }),
                () -> FederationDialog.create(app, new DataFilesDialog.Host(() -> { }, (p, s) -> { })));
        suggestedNames(() -> windows(opens, List.of("copie", "importa", "nuova"), 0, this::parquet));
    }

    /** Il nome proposto per una copia: senza virgolette, e mai quello della copia di un'altra origine. */
    private void suggestedNames(Runnable then) {
        Platform.runLater(() -> FederationDialog.importInto(app, federation, () -> { }));
        waitFor(() -> importField("federation.targetTable") != null, 60, () -> later(0.3, () -> {
            if (importField("federation.table") instanceof ComboBox<?> table
                    && importField("federation.schema") instanceof TextField schema
                    && importField("federation.targetTable") instanceof TextField target) {
                table.getEditor().setText("\"public\".\"clienti.oggi\"");
                check(target.getText().equals("clienti.oggi"), "nome proposto: " + target.getText());
                schema.setText("negozio");
                table.getEditor().setText("\"altro\".\"clienti\"");
                check(target.getText().equals("clienti_2"), "nome proposto per un'altra origine: "
                        + target.getText());
                System.out.println("SMOKE file nomi proposti: " + target.getText());
                UiSmoke.snapshot((Stage) table.getScene().getWindow(), base + "-file-nome-proposto.png");
                // Il nome mai toccato segue la modalità; uno scritto a mano resta.
                chooseMode(table, "federation.byQuery");
                check(target.getText().startsWith("query_"), "nome proposto passando a Query: " + target.getText());
                chooseMode(table, "federation.byTable");
                check(target.getText().equals("clienti_2"), "nome proposto tornando a Tabella: " + target.getText());
                target.setText("mio");
                chooseMode(table, "federation.byQuery");
                check(target.getText().equals("mio"), "nome scritto a mano sostituito: " + target.getText());
            } else {
                fail("campi dell'importazione");
            }
            closeDialogs();
            later(0.3, then);
        }));
    }

    /** Sceglie la modalità dell'importazione dal testo del suo pulsante. */
    private static void chooseMode(Node inDialog, String key) {
        inDialog.getScene().getRoot().lookupAll(".radio-button").stream().map(RadioButton.class::cast)
                .filter(r -> I18n.t(key).equals(r.getText())).findFirst().orElseThrow().setSelected(true);
    }

    /** Un campo della finestra «Importa tabella o query», per il nome che legge chi usa un lettore di schermo. */
    private static Node importField(String key) {
        return Window.getWindows().stream().filter(w -> w.getScene() != null).map(w -> w.getScene().getRoot())
                .flatMap(r -> r.lookupAll("*").stream())
                .filter(n -> (n instanceof TextField || n instanceof ComboBox<?>)
                        && I18n.t(key).equals(n.getAccessibleText()))
                .findFirst().orElse(null);
    }

    // ------------------------------------------------------------------ Parquet e DbUnit

    private void parquet() {
        Path out = work.resolve("ordini.parquet");
        try {
            Files.deleteIfExists(out);
        } catch (Exception e) {
            fail("parquet: " + e);
        }
        ParquetExport.exportQueryTo(app, sqlite, "SELECT * FROM ordini", out, false);
        waitFor(() -> Files.exists(out), 100, () -> {
                    later(1.5, () -> {
                        closeDialogs();
                        // Il file si rilegge fuori dal thread JavaFX, come fa l'import: la guardia JDBC
                        // della prova conta solo ciò che fa l'applicazione.
                        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                            try (RecordReader r = deer.client.app.transfer.ImportCsvDialogAccess.open(app, out)) {
                                List<String> header = r.next();
                                int n = 0;
                                while (r.next() != null) {
                                    n++;
                                }
                                return header.contains("importo") && n == 1000 ? ""
                                        : "Parquet riletto: " + header + " " + n;
                            } catch (Exception e) {
                                return "import Parquet: " + e;
                            }
                        }).thenAccept(problem -> javafx.application.Platform.runLater(() -> {
                            check(problem.isEmpty(), problem);
                            dbunit();
                        }));
                    });
                });
    }

    private void dbunit() {
        Path out = work.resolve("clienti-dbunit.xml");
        try (RowWriter w = Exporters.open(ExportFormat.DBUNIT, out, ExportOptions.defaults().withTableName(
                "clienti"))) {
            w.start(List.of(new ColumnInfo("id", "int", Types.INTEGER), new ColumnInfo("nome", "text",
                    Types.VARCHAR)));
            w.row(List.of(1, "Ada"));
            w.row(Arrays.asList(2, null));
            w.end();
            String xml = Files.readString(out);
            check(xml.contains("<clienti id=\"1\" nome=\"Ada\"/>") && xml.contains("<clienti id=\"2\"/>"),
                    "DbUnit: " + xml);
        } catch (Exception e) {
            fail("DbUnit: " + e);
        }
        paste();
    }

    // ------------------------------------------------------------------ appunti e copia di tabelle

    private void paste() {
        ClipboardContent content = new ClipboardContent();
        content.putHtml("<table><tr><td>Codice</td><td>Prezzo</td><td>Dal</td></tr><tr><td>007</td><td>9,90</td>"
                + "<td>2024-01-01</td></tr><tr><td>012</td><td>12</td><td></td></tr></table>");
        content.putString("ignorato");
        Clipboard.getSystemClipboard().setContent(content);
        List<List<String>> rows = ClipboardTables.read(Clipboard.getSystemClipboard());
        check(rows.size() == 3 && rows.get(1).equals(List.of("007", "9,90", "2024-01-01")), "appunti HTML: " + rows);
        windows(List.of(() -> PasteTableDialog.show(app, files, null, null, () -> { })), List.of("appunti"), 0,
                () -> {
                    MetaNode node = new MetaNode(MetaKind.TABLE, "appunti", null, null, null, null, "", false);
                    PasteTableDialog.execute(app, files, PastedTable.of(rows, true), node, false)
                            .whenComplete((n, e) -> Platform.runLater(() -> {
                                check(e == null && n == 2, "tabella dagli appunti: " + n + " " + e);
                                rows(files, "SELECT Codice, typeof(Prezzo), typeof(Dal) FROM appunti ORDER BY 1",
                                        r -> {
                                            check(r.size() == 2 && r.getFirst().getFirst().equals("007")
                                                    && r.getFirst().get(2).equals("DATE"), "tipi incollati: " + r);
                                            copyTable();
                                        });
                            }));
                });
    }

    private void copyTable() {
        MetaNode clienti = new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "", false);
        windows(List.of(() -> CopyTableDialog.show(app, sqlite, clienti, files, null, null, p -> { })),
                List.of("copia-tabella"), 0, () -> app.sessions().connect(sqlite).thenCompose(s -> {
                    try {
                        return s.metadata().tableInfo(clienti);
                    } catch (deer.client.db.DatabaseException e) {
                        return CompletableFuture.failedFuture(e);
                    }
                }).thenCompose(info -> CopyTableDialog.execute(app, sqlite, clienti, info,
                        new CopyTableDialog.Plan(files, TableCopy.tableNode(null, null, "clienti_copia"), true),
                        new TableCopy(), false)).whenComplete((n, e) -> Platform.runLater(() -> {
                            check(e == null && n == 3, "copia tabella: " + n + " " + e);
                            rows(files, "SELECT count(*) FROM clienti_copia", r -> {
                                check(r.equals(List.of(List.of("3"))), "righe copiate: " + r);
                                rows(files, "CREATE TABLE importi_esatti AS SELECT "
                                        + "1234567890123456789.0123456789::DECIMAL(38,10) AS importo",
                                        x -> changedValue(ButtonType.CANCEL, () -> changedValue(ButtonType.OK,
                                                this::commitAndEnd)));
                            });
                        })));
    }

    /** La destinazione è in commit manuale: senza una conferma, chiudere farebbe la domanda sulla transazione. */
    private void commitAndEnd() {
        app.sessions().connect(sqlite).thenCompose(s -> s.commit()).whenComplete((x, e) -> Platform.runLater(() -> {
            check(e == null, "conferma della copia: " + e);
            end();
        }));
    }

    /** SQLite non tiene tutte le cifre dell'importo: la copia lo chiede, e scrive solo con un sì. */
    private void changedValue(ButtonType answer, Runnable then) {
        MetaNode importi = new MetaNode(MetaKind.TABLE, "importi_esatti", null, "main", null, null, "", false);
        String name = "importi_" + answer.getButtonData().name().toLowerCase(java.util.Locale.ROOT);
        var copy = app.sessions().connect(files).thenCompose(s -> {
            try {
                return s.metadata().tableInfo(importi);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }).thenCompose(info -> CopyTableDialog.execute(app, files, importi, info,
                new CopyTableDialog.Plan(sqlite, TableCopy.tableNode(null, null, name), true),
                new TableCopy(ChangedValues.ask(app)), false));
        waitFor(() -> question() != null || copy.isDone(), 60, () -> {
            DialogPane question = question();
            check(question != null, "un importo che cambia si copia senza domanda");
            if (question != null) {
                UiSmoke.snapshot((Stage) question.getScene().getWindow(), base + "-file-valore-cambiato.png");
                check(question.getContentText().contains("1234567890123456789.0123456789"),
                        "la domanda non dice il valore: " + question.getContentText());
                check(question.getContentText().contains("DECIMAL(38,10)"),
                        "la domanda non dice il tipo: " + question.getContentText());
                ((Button) question.lookupButton(answer)).fire();
            }
            copy.whenComplete((n, e) -> Platform.runLater(() -> {
                boolean yes = answer == ButtonType.OK;
                check(yes ? e == null && n == 1 : e != null, "copia dopo " + answer + ": " + n + " " + e);
                then.run();
            }));
        });
    }

    private static DialogPane question() {
        for (Window w : Window.getWindows()) {
            if (w.isShowing() && w.getScene() != null && w.getScene().getRoot() instanceof DialogPane p
                    && p.getContentText() != null && p.getContentText().contains(I18n.t("copyTable.changes.question"))) {
                return p;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ attrezzi

    /** Esegue una query su una connessione e passa le righe come testo, sul thread dell'interfaccia. */
    private void rows(ConnectionProfile p, String sql, Consumer<List<List<String>>> then) {
        app.sessions().connect(p).thenCompose(s -> s.execute(sql, ExecutionOptions.DEFAULT))
                .whenComplete((r, e) -> Platform.runLater(() -> {
                    List<List<String>> out = new ArrayList<>();
                    if (e != null) {
                        fail(sql + ": " + e);
                    } else if (r instanceof ExecutionResult.Rows rs) {
                        for (List<Object> row : rs.rows()) {
                            out.add(row.stream().map(v -> v == null ? null : v.toString()).toList());
                        }
                    }
                    then.accept(out);
                }));
    }

    /** Apre ogni finestra, ne salva uno screenshot e la chiude; poi va avanti. */
    private void windows(List<Runnable> opens, List<String> names, int i, Runnable then) {
        if (i == opens.size()) {
            then.run();
            return;
        }
        Set<Window> before = new HashSet<>(Window.getWindows());
        later(0.3, () -> Platform.runLater(() -> {
            try {
                opens.get(i).run();
            } catch (RuntimeException e) {
                fail("finestra " + names.get(i) + ": " + e);
            }
        }));
        waitFor(() -> Window.getWindows().stream().anyMatch(w -> !before.contains(w) && !(w instanceof PopupWindow)
                && w.isShowing()), 60, () -> later(0.6, () -> {
                    List<Window> added = Window.getWindows().stream().filter(w -> !before.contains(w)
                            && !(w instanceof PopupWindow)).toList();
                    check(!added.isEmpty(), "finestra " + names.get(i) + " non aperta");
                    for (Window w : added) {
                        if (w instanceof Stage s && s.getScene() != null) {
                            UiSmoke.snapshot(s, base + "-file-" + names.get(i) + ".png");
                            System.out.println("SMOKE file finestra: " + names.get(i) + " «" + s.getTitle() + "»");
                            s.close();
                        }
                    }
                    windows(opens, names, i + 1, then);
                }));
    }

    private void closeDialogs() {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w != stage && w instanceof Stage s && !(w instanceof PopupWindow)) {
                s.close();
            }
        }
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE file problema: " + what);
    }

    private void waitFor(BooleanSupplier condition, int tries, Runnable then) {
        if (condition.getAsBoolean()) {
            then.run();
        } else if (tries <= 0) {
            fail("attesa scaduta");
            then.run();
        } else {
            later(0.1, () -> waitFor(condition, tries - 1, then));
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private void end() {
        System.out.println("SMOKE file: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }
}
