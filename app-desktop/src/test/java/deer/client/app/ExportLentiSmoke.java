package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.sleep;

import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.grid.AnalysisPanels;
import deer.client.app.grid.ChartKind;
import deer.client.app.save.FileFermo;
import deer.client.app.tools.TransferJobs;
import deer.client.app.transfer.ExportTask;
import deer.client.app.transfer.ImportCsvDialog;
import deer.client.app.transfer.LocalEngine;
import deer.client.app.transfer.ParquetExport;
import deer.client.app.widgets.ErColumn;
import deer.client.app.widgets.DiagrammaGrande;
import deer.client.app.widgets.ErDiagramPane;
import deer.client.app.widgets.ErModel;
import deer.client.app.widgets.ErTable;
import deer.client.app.widgets.ValueViewer;
import deer.client.core.ConnectionProfile;
import deer.client.db.Aggregation;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * I modi «export-lenti» ed «export-fermi»: gli export, gli import e i
 * file del pannello del valore non fermano il thread JavaFX. «export-lenti»
 * misura prima quanto si ferma per ogni azione, con un {@code runLater} ripetuto
 * ogni 5 ms; la lentezza la mette {@code scripts/slow-open.c} in
 * {@code LD_PRELOAD}, con {@code DEER_SLOW=lento,clienti.csv,appoggio}; senza,
 * dà i tempi di confronto. Tutti e due usano poi, per ogni azione, una pipe che
 * nessuno legge o scrive finché l'interfaccia non ha risposto: quando la pipe si
 * muove il contenuto è quello del clic. Serve {@code mkfifo}.
 */
final class ExportLentiSmoke {
    private static final double WINDOW = 5;
    private static final int ROWS = 300_000;

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final boolean measures;
    private final Consumer<Boolean> done;
    private final ProvaFile prova = new ProvaFile("export-lenti");
    private final MetaNode imported = table("prova_import");
    private volatile Path chosen;
    private ResultsView view;

    ExportLentiSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, boolean measures,
            Consumer<Boolean> done) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.measures = measures;
        this.done = done;
    }

    void run() {
        prova.run(this::steps, ok -> {
            ResultsView.useExportChooser(null);
            done.accept(ok);
        });
    }

    private void steps() throws Exception {
        Path dir = Files.createTempDirectory("deer-export");
        ResultsView.useExportChooser((format, base) -> chosen);
        DatabaseSession session = app.sessions().connect(profile).get(30, TimeUnit.SECONDS);
        execute(session, "DROP TABLE IF EXISTS prova_scorte");
        execute(session, "CREATE TABLE prova_scorte (id INTEGER PRIMARY KEY ON CONFLICT IGNORE, qta INTEGER)");
        execute(session, "DROP TABLE IF EXISTS prova_import");
        execute(session, "CREATE TABLE prova_import (id INTEGER, nome TEXT)");
        // La connessione di prova non conferma da sola, e l'import legge la struttura con un'altra.
        session.commit().get(30, TimeUnit.SECONDS);
        fx(() -> {
            window.openEditor(profile, "SELECT 1", false);
            view = ((SqlEditorTab) window.editorTabs().getSelectionModel().getSelectedItem()).mainResults();
            return null;
        });
        show(measures ? ROWS : 1000);
        check(await(() -> fx(() -> exportItem() != null)), "la voce «Righe caricate come CSV…» non c'è");
        LocalEngine.Engine engine = LocalEngine.unavailable(app).isPresent() ? null
                : LocalEngine.find(app).orElseThrow();
        if (engine != null) {
            check(FileSmoke.installDriver(app, engine), "driver del motore locale non pronto");
        }
        if (measures) {
            slowdown(dir);
            measured(dir, session, engine != null);
        }
        show(1000);
        stuck(dir, session);
        // Una transazione aperta farebbe una domanda alla chiusura.
        session.commit().get(30, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------------ misure

    private void measured(Path dir, DatabaseSession session, boolean parquet) throws Exception {
        chosen = dir.resolve("lento-caricate.csv");
        measure("esporta " + ROWS + " righe caricate, CSV", () -> exportItem().fire());
        expect("results.exported", ROWS);
        check(lines(chosen) == ROWS + 1, "righe caricate: " + lines(chosen));

        chosen = dir.resolve("lento-tutte.csv");
        measure("esporta tutte le righe, CSV", () -> ExportTask.exportQuery(app, profile, "SELECT * FROM ordini",
                ExportFormat.CSV, "ordini", null));
        expect("results.exported", 1000);
        check(lines(chosen) == 1001, "tutte le righe: " + lines(chosen));

        if (parquet) {
            Path file = dir.resolve("ordini.parquet");
            measure("esporta tutte le righe, Parquet", () -> ParquetExport.exportQueryTo(app, profile,
                    "SELECT * FROM ordini", file, false));
            expect("results.exported", 1000);
            check(Files.size(file) > 0, "Parquet vuoto");
        }

        Path folder = Files.createDirectory(dir.resolve("tabelle"));
        AtomicReference<CompletableFuture<List<Path>>> tables = new AtomicReference<>();
        measure("esporta più tabelle, la prima", () -> tables.set(exportTables(session, folder)));
        check(tables.get().get(30, TimeUnit.SECONDS).size() == 1 && lines(folder.resolve("clienti.csv")) > 1,
                "export di più tabelle");

        Path csv = Files.writeString(dir.resolve("lento.csv"), "id;nome\n1;Ada\n2;Bea\n");
        imported(csv, "CSV", session, 2, 2);
        Path xml = Files.writeString(dir.resolve("lento.xml"),
                "<righe><riga id=\"3\" nome=\"Carla\"/><riga id=\"4\" nome=\"Dora\"/></righe>");
        imported(xml, "XML", session, 2, 4);
        if (parquet) {
            Path file = dir.resolve("lento.parquet");
            fx(() -> {
                ParquetExport.exportQueryTo(app, profile, "SELECT 5 AS id, 'Eva' AS nome", file, false);
                return null;
            });
            expect("results.exported", 1);
            imported(file, "Parquet", session, 1, 5);
        }

        ValueViewer viewer = viewer(new AtomicReference<>());
        Path value = dir.resolve("lento-valore.txt");
        measure("salva un valore su file", () -> viewer.saveTo(value));
        check(await(() -> Files.exists(value) && Files.readString(value).startsWith("nome ")), "valore non salvato");
        AtomicReference<String> loaded = new AtomicReference<>();
        ValueViewer editable = viewer(loaded);
        measure("carica un valore da file", () -> editable.loadFrom(value));
        check(await(() -> loaded.get() != null && loaded.get().startsWith("nome ")), "valore non caricato");
    }

    /** Importa {@code rows} righe da un file; poi la tabella ne ha {@code total}. */
    private void imported(Path file, String format, DatabaseSession session, int rows, long total) throws Exception {
        measure("importa: lettura del file, " + format, () -> ImportCsvDialog.importFile(app, profile, imported, file));
        preview(format);
        measure("importa: inserimento, " + format, () -> importButton().fire());
        expect("import.done", rows, imported.qualifiedName());
        check(count(session) == total, format + ": righe importate " + count(session));
    }

    private void measure(String name, Runnable action) throws Exception {
        prova.measure(name, action, WINDOW);
    }

    /** Con la libreria in LD_PRELOAD l'open rallentata si deve vedere, o la misura non vale. */
    private void slowdown(Path dir) throws IOException {
        Path probe = Files.writeString(dir.resolve("lento-prova.txt"), "x");
        long start = System.nanoTime();
        Files.readString(probe);
        long open = (System.nanoTime() - start) / 1_000_000;
        System.out.println("SMOKE export-lenti: lettura di prova " + open + " ms");
        if (System.getenv("LD_PRELOAD") != null && System.getenv("DEER_SLOW") != null) {
            check(open >= 900, "LD_PRELOAD c'è ma i file non sono rallentati");
        }
    }

    // ------------------------------------------------------------------ file fermi

    private void stuck(Path dir, DatabaseSession session) throws Exception {
        chosen = pipe(dir, "caricate.csv");
        List<String> written = output(chosen, "righe caricate", () -> {
            exportItem().fire();
            // Un altro risultato, dopo il clic: nel file non deve entrare.
            Platform.runLater(() -> view.showSnapshot(columns(), rows(3, "dopo "), ""));
        });
        expect("results.exported", 1000);
        check(written.size() == 1001 && written.stream().noneMatch(l -> l.contains("dopo")),
                "le righe caricate non sono quelle del clic: " + written.size());

        chosen = pipe(dir, "tutte.csv");
        written = output(chosen, "tutte le righe", () -> ExportTask.exportQuery(app, profile, "SELECT * FROM clienti",
                ExportFormat.CSV, "clienti", null));
        expect("results.exported", written.size() - 1);

        Path folder = Files.createDirectory(dir.resolve("ferme"));
        AtomicReference<CompletableFuture<List<Path>>> tables = new AtomicReference<>();
        written = output(pipe(folder, "clienti.csv"), "più tabelle", () -> tables.set(exportTables(session, folder)));
        check(tables.get().get(30, TimeUnit.SECONDS).size() == 1 && written.size() > 1, "più tabelle, dalla pipe");

        execute(session, "DELETE FROM prova_import");
        stuckImport(pipe(dir, "righe.csv"), "id;nome\n1;Ada\n2;Bea\n", 1, 1);
        // Un XML si legge una volta per sapere quale elemento è una riga, una per le colonne e una per i valori.
        stuckImport(pipe(dir, "righe.xml"), "<righe><riga id=\"3\" nome=\"Carla\"/><riga id=\"4\" nome=\"Dora\"/></righe>",
                3, 2);
        check(count(session) == 4, "righe importate dalle pipe: " + count(session));
        otherEncoding(dir, session);

        value(dir);
        ignoredRows(dir);
        panels(dir);
    }

    /** Una riga che la tabella ignora non conta come inserita, e il riepilogo lo dice. */
    private void ignoredRows(Path dir) throws Exception {
        Path file = dir.resolve("scorte.csv");
        Files.writeString(file, "\"id\";\"qta\"\r\n1;5\r\n1;9\r\n2;7\r\n");
        fx(() -> {
            ImportCsvDialog.importFile(app, profile, table("prova_scorte"), file);
            return null;
        });
        check(await(() -> fx(() -> importButton() != null)), "nessuna anteprima delle scorte");
        fx(() -> {
            importButton().fire();
            return null;
        });
        String ignored = I18n.t("import.ignored", 1);
        check(await(() -> fx(() -> dialog() != null && text(dialog()).contains(ignored))),
                "il riepilogo non dice la riga ignorata");
        expect("import.done", 2, table("prova_scorte").qualifiedName());
    }

    /** Grafico, pivot e diagramma: il file aspetta il suo turno, la finestra no. */
    private void panels(Path dir) throws Exception {
        AnalysisPanels analysis = view.analysisPanels();
        fx(() -> {
            analysis.setOpen(AnalysisPanels.Kind.CHART, true);
            analysis.chart().configure(ChartKind.BAR, "nome", List.of("id"), Aggregation.SUM);
            analysis.setOpen(AnalysisPanels.Kind.PIVOT, true);
            analysis.pivot().configure(List.of("nome"), List.of("nota"), "id", Aggregation.SUM);
            return null;
        });
        queued(dir.resolve("grafico.png"), "grafico in PNG", analysis.chart()::exportPng);
        queued(dir.resolve("pivot.csv"), "pivot in CSV", analysis.pivot()::writeCsv);
        ErDiagramPane diagram = fx(() -> {
            ErDiagramPane pane = new ErDiagramPane(app.fileWork());
            pane.setModel(new ErModel(List.of(new ErTable("clienti", "clienti", null,
                    List.of(new ErColumn("id", "INTEGER", true, false, false)))), List.of()));
            return pane;
        });
        queued(dir.resolve("diagramma.png"), "diagramma in PNG", diagram::exportPngTo);
        DiagrammaGrande.verify(prova, stage.getScene(), app.fileWork(), dir.resolve("diagramma grande.png"),
                () -> MainWindow.windows().getFirst().waitedOrLeft(new HashSet<>()));
    }

    private void queued(Path file, String name, Consumer<Path> export) throws Exception {
        try (FileFermo fermo = new FileFermo(app.writes(), file)) {
            prova.responsive(name, () -> export.accept(file));
            check(!Files.exists(file), name + ": non ha aspettato il turno del file");
            fermo.sblocca();
            check(app.writes().drain(Duration.ofSeconds(30)) && Files.exists(file), name + ": il file non c'è");
        }
    }

    /** Importa due righe da una pipe, che si apre {@code before} volte per l'anteprima e {@code after} per l'import. */
    private void stuckImport(Path pipe, String text, int before, int after) throws Exception {
        String name = pipe.getFileName().toString();
        input(pipe, "lettura di " + name, text, before, () -> ImportCsvDialog.importFile(app, profile, imported, pipe));
        preview(name);
        input(pipe, "import di " + name, text, after, () -> importButton().fire());
        expect("import.done", 2, imported.qualifiedName());
    }

    /** Un CSV in Windows-1252: si sceglie la codifica, e nel database arrivano gli accenti giusti. */
    private void otherEncoding(Path dir, DatabaseSession session) throws Exception {
        Path file = dir.resolve("prezzi.csv");
        Files.write(file, ("id;nome\n" + "5;Roma\n".repeat(20) + "21;Caffè €\n").getBytes("windows-1252"));
        fx(() -> {
            ImportCsvDialog.importFile(app, profile, imported, file);
            return null;
        });
        String question = I18n.t("import.encoding", file.getFileName());
        check(await(() -> fx(() -> dialog() != null && question.equals(dialog().getHeaderText()))),
                "la codifica non si chiede");
        fx(() -> {
            ((Button) dialog().lookupButton(ButtonType.OK)).fire();
            return null;
        });
        check(await(() -> fx(() -> importButton() != null)), "nessuna anteprima dopo la codifica");
        check(fx(() -> dialog().getHeaderText().endsWith(" · windows-1252")), "l'anteprima non dice la codifica");
        fx(() -> {
            importButton().fire();
            return null;
        });
        expect("import.done", 21, imported.qualifiedName());
        var read = (ExecutionResult.Rows) session.execute("SELECT nome FROM prova_import WHERE id = 21",
                ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS);
        check(read.rows().equals(List.of(List.of("Caffè €"))), "testo importato: " + read.rows());
    }

    private void value(Path dir) throws Exception {
        show(10);
        ValueViewer viewer = viewer(new AtomicReference<>());
        Path saved = pipe(dir, "valore.txt");
        check(output(saved, "salva un valore", () -> viewer.saveTo(saved)).equals(List.of("nome 0")),
                "valore salvato nella pipe");

        AtomicReference<String> loaded = new AtomicReference<>();
        ValueViewer editable = viewer(loaded);
        Path source = pipe(dir, "nuovo.txt");
        input(source, "carica un valore", "letto", 1, () -> editable.loadFrom(source));
        check(await(() -> "letto".equals(loaded.get())), "il valore letto non è arrivato: " + loaded.get());

        loaded.set(null);
        ValueViewer moved = viewer(loaded);
        input(source, "carica un valore e cambia cella", "tardi", 1, () -> {
            moved.loadFrom(source);
            select(1);
        });
        expect("grid.value.loadStale", source.getFileName());
        check(loaded.get() == null, "il file è finito in un'altra cella: " + loaded.get());
    }

    /** L'azione scrive nella pipe, che nessuno legge finché l'interfaccia non ha risposto; dà le righe scritte. */
    private List<String> output(Path pipe, String name, Runnable action) throws Exception {
        return moved(name, action, () -> Files.readAllLines(pipe));
    }

    /** L'azione legge dalla pipe, in cui nessuno scrive finché l'interfaccia non ha risposto. */
    private void input(Path pipe, String name, String text, int readings, Runnable action) throws Exception {
        moved(name, action, () -> {
            for (int i = 0; i < readings; i++) {
                Files.writeString(pipe, text);
                // La lettura che segue è un'altra apertura: chi ha appena letto deve prima chiudere.
                sleep(0.5);
            }
            return null;
        });
    }

    /** L'azione con la pipe ferma; poi l'altro capo della pipe, che parte prima solo se l'interfaccia lo aspetta. */
    private <T> T moved(String name, Runnable action, Callable<T> otherEnd) throws Exception {
        FutureTask<T> end = new FutureTask<>(otherEnd);
        // Un secondo avvio dello stesso compito non fa niente.
        ProvaFile.Steps free = () -> Thread.ofPlatform().daemon().start(end);
        try {
            prova.responsive(name, action, free);
        } finally {
            free.run();
        }
        return end.get(60, TimeUnit.SECONDS);
    }

    private static Path pipe(Path dir, String name) throws Exception {
        Path pipe = dir.resolve(name);
        if (new ProcessBuilder("mkfifo", pipe.toString()).inheritIO().start().waitFor() != 0) {
            throw new IOException("mkfifo " + pipe);
        }
        return pipe;
    }

    // ------------------------------------------------------------------ interfaccia

    private void show(int rows) throws Exception {
        fx(() -> {
            view.showSnapshot(columns(), rows(rows, "nome "), "");
            return null;
        });
    }

    private static List<ColumnInfo> columns() {
        return List.of(new ColumnInfo("id", "INTEGER", Types.INTEGER), new ColumnInfo("nome", "TEXT", Types.VARCHAR),
                new ColumnInfo("nota", "TEXT", Types.VARCHAR));
    }

    private static List<List<Object>> rows(int count, String name) {
        List<List<Object>> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rows.add(List.of(i, name + i, "una nota lunga come quelle vere, per la riga " + i));
        }
        return rows;
    }

    /** La voce «Righe caricate come CSV…» del menu «Esporta» della griglia. */
    private MenuItem exportItem() {
        String loaded = I18n.t("results.exportLoaded");
        String text = ExportFormat.CSV.displayName() + "…";
        return view.lookupAll(".menu-button").stream().filter(MenuButton.class::isInstance)
                .flatMap(n -> ((MenuButton) n).getItems().stream()).filter(i -> loaded.equals(i.getText()))
                .flatMap(i -> ((javafx.scene.control.Menu) i).getItems().stream())
                .filter(i -> text.equals(i.getText()))
                .findFirst().orElse(null);
    }

    private CompletableFuture<List<Path>> exportTables(DatabaseSession session, Path folder) {
        return new TransferJobs().exportTables(session, List.of(table("clienti")), ExportFormat.CSV, folder,
                ExportOptions.defaults(), ExecutionOptions.DEFAULT, name -> { });
    }

    /** Il pannello del valore sulla prima riga, modificabile; ciò che passa alla griglia finisce in {@code committed}. */
    private ValueViewer viewer(AtomicReference<String> committed) throws Exception {
        fx(() -> {
            view.showPanel(ResultsView.Panel.VALUE, true);
            select(0);
            return null;
        });
        check(await(() -> fx(() -> UiSmoke.findNode(view, ValueViewer.class) != null)), "pannello del valore");
        return fx(() -> {
            ValueViewer viewer = UiSmoke.findNode(view, ValueViewer.class);
            viewer.setEditable(true);
            viewer.setOnCommit(committed::set);
            return viewer;
        });
    }

    @SuppressWarnings("unchecked")
    private void select(int row) {
        TableView<List<Object>> grid = (TableView<List<Object>>) view.lookup(".table-view");
        grid.getSelectionModel().clearAndSelect(row, grid.getColumns().stream()
                .filter(c -> Integer.valueOf(1).equals(c.getUserData())).findFirst().orElseThrow());
    }

    /** La finestra di dialogo aperta, o {@code null}. */
    private DialogPane dialog() {
        for (Window w : Window.getWindows()) {
            Scene scene = w == stage ? null : w.getScene();
            if (scene != null && scene.getRoot() instanceof DialogPane pane) {
                return pane;
            }
        }
        return null;
    }

    /** «Importa» nella finestra dell'anteprima, o {@code null} se la finestra aperta è un'altra. */
    private Button importButton() {
        DialogPane pane = dialog();
        return pane == null ? null : pane.getButtonTypes().stream()
                .filter(t -> t.getText().equals(I18n.t("import.run"))).map(pane::lookupButton).map(Button.class::cast)
                .findFirst().orElse(null);
    }

    /** L'anteprima del file, con le colonne abbinate; un messaggio al suo posto è un errore. */
    private void preview(String name) throws Exception {
        check(await(() -> fx(() -> dialog() != null)), "nessuna anteprima di " + name);
        String other = fx(() -> dialog() == null || importButton() != null ? "" : text(dialog()));
        check(other.isEmpty(), "anteprima di " + name + ": " + other);
    }

    private static String text(DialogPane pane) {
        return pane.getContent() instanceof TextArea area ? area.getText() : String.valueOf(pane.getContentText());
    }

    /** Aspetta il messaggio dell'esito, lo confronta e lo chiude. */
    private void expect(String key, Object... args) throws Exception {
        String expected = I18n.t(key, args);
        if (!await(() -> fx(() -> dialog() != null))) {
            check(false, "nessun messaggio: " + expected);
            return;
        }
        String text = fx(() -> {
            DialogPane pane = dialog();
            String shown = text(pane);
            if ("results.exported".equals(key)) {
                List<String> buttons = pane.getButtonTypes().stream().map(ButtonType::getText).toList();
                check(buttons.containsAll(List.of(I18n.t("export.openFile"), I18n.t("export.openFolder"))),
                        "alla fine dell'export i pulsanti sono " + buttons);
                String title = ((Stage) pane.getScene().getWindow()).getTitle();
                check(List.of(I18n.t("results.exportMenu"), I18n.t("parquet.title")).contains(title),
                        "la conferma dell'export si intitola «" + title + "»");
            }
            // «Chiudi» o «OK»: gli altri pulsanti aprirebbero file e cartelle.
            ((Button) pane.lookupButton(pane.getButtonTypes().contains(ButtonType.OK) ? ButtonType.OK
                    : pane.getButtonTypes().contains(ButtonType.CLOSE) ? ButtonType.CLOSE
                    : pane.getButtonTypes().getFirst())).fire();
            return shown;
        });
        check(text.startsWith(expected), "messaggio «" + text + "» invece di «" + expected + "»");
    }

    // ------------------------------------------------------------------ attrezzi

    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false);
    }

    private static ExecutionResult execute(DatabaseSession session, String sql) throws Exception {
        return session.execute(sql, new ExecutionOptions(500, 200, true)).get(30, TimeUnit.SECONDS);
    }

    private static long count(DatabaseSession session) throws Exception {
        var rows = (ExecutionResult.Rows) execute(session, "SELECT count(*) FROM prova_import");
        return ((Number) rows.rows().getFirst().getFirst()).longValue();
    }

    private static long lines(Path file) throws IOException {
        try (var lines = Files.lines(file)) {
            return lines.count();
        }
    }

    private void check(boolean ok, String problem) {
        prova.check(ok, problem);
    }
}
