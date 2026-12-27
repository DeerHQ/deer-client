package deer.client.app.transfer;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaNode;
import deer.client.db.RowSink;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.engine.TableCopy;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.ColumnRef;
import deer.client.sqltools.Completion;
import deer.client.sqltools.ForeignKeyRef;
import deer.client.sqltools.SqlCompleter;
import deer.client.sqltools.TableRef;
import deer.client.transfer.ConvertedRows;
import deer.client.transfer.CsvImportPlan;
import deer.client.transfer.CsvReader;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.ImportOptions;
import deer.client.transfer.ImportType;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Il banco di prova senza finestra: export CSV, import CSV e
 * completamento su uno schema grande, con le stesse classi che usa
 * l'applicazione. L'export passa da {@link DatabaseSession#stream} a
 * {@link Exporters} come {@code ExportTask}; l'import legge con
 * {@link CsvReader}, abbina le colonne con {@link CsvImportPlan}, sceglie i
 * tipi con {@link ImportCsvDialog#typeOf} e scrive con
 * {@link DatabaseSession#insertBatch} a blocchi da 500 come
 * {@code ImportCsvDialog}; il completamento carica il catalogo con
 * {@code schemaModel}, come {@code CatalogCache}, e chiede le proposte a
 * {@link SqlCompleter}.
 *
 * <p>Si lancia con {@code ./gradlew :app-desktop:bench -PbenchArgs="..."}.
 * Ogni misura esce su una riga {@code BENCH <metrica> <valore>}, da cui si
 * calcolano mediana e p95. Argomenti: {@code --dir <cartella>} (obbligatoria, si svuota),
 * {@code --csv-mb <MB>} (dimensione del CSV, predefinita 1024),
 * {@code --tables <n>} (tabelle dello schema, predefinita 5000),
 * {@code --runs <n>} (prove, predefinita 3), {@code --prepare-only true}
 * (prepara i dati e li lascia sul disco).
 */
public final class HeadlessBenchmark {
    private static final String TABLE = "vendite";
    private static final String DDL = "CREATE TABLE " + TABLE + " (id INTEGER PRIMARY KEY, cliente TEXT, "
            + "email TEXT, importo REAL, quantita INTEGER, creato TEXT, note TEXT, attivo INTEGER)";
    private static final int COMPLETION_CALLS = 100;

    private HeadlessBenchmark() {}

    public static void main(String[] args) throws Exception {
        Map<String, String> opts = options(args);
        Path dir = Path.of(require(opts, "--dir")).toAbsolutePath();
        long csvMb = Long.parseLong(opts.getOrDefault("--csv-mb", "1024"));
        int tables = Integer.parseInt(opts.getOrDefault("--tables", "5000"));
        int runs = Integer.parseInt(opts.getOrDefault("--runs", "3"));
        prepareDir(dir);
        info("jdk", System.getProperty("java.runtime.version"));
        info("jvm", System.getProperty("java.vm.name"));
        info("heap_max_mb", String.valueOf(Runtime.getRuntime().maxMemory() / (1024 * 1024)));

        Path source = dir.resolve("sorgente.db");
        Path catalog = dir.resolve("catalogo.db");
        long t = System.nanoTime();
        long rows = fillSales(source, csvMb * 1024 * 1024);
        createSchema(catalog, tables);
        System.out.printf(Locale.ROOT, "PERF preparazione: %d righe e %d tabelle in %.1f s%n", rows, tables,
                (System.nanoTime() - t) / 1e9);
        info("righe_csv", String.valueOf(rows));
        info("tabelle_schema", String.valueOf(tables));
        if (Boolean.parseBoolean(opts.getOrDefault("--prepare-only", "false"))) {
            // Solo i dati, lasciati sul disco.
            System.out.println("PERF dati pronti: " + source.getFileName() + " e " + catalog.getFileName()
                    + " nella cartella del banco");
            return;
        }

        PluginRegistry registry = PluginRegistry.load();
        ConnectionFactory factory = new ConnectionFactory(registry, new DriverLibrary(dir.resolve("drivers")));
        Path csv = dir.resolve("vendite.csv");
        for (int run = 1; run <= runs; run++) {
            exportCsv(factory, source, csv, rows);
            importCsv(factory, dir.resolve("destinazione.db"), csv, rows);
            completion(factory, catalog, tables);
            System.out.printf(Locale.ROOT, "PERF prova %d di %d finita%n", run, runs);
        }
        deleteTree(dir);
    }

    // ------------------------------------------------------------------ export

    private static void exportCsv(ConnectionFactory factory, Path db, Path csv, long expected) throws Exception {
        Files.deleteIfExists(csv);
        try (DatabaseSession s = factory.open(profile(db), null)) {
            long start = System.nanoTime();
            RowWriter writer = Exporters.open(ExportFormat.CSV, csv, ExportOptions.defaults());
            long n;
            try (writer) {
                n = s.stream("SELECT * FROM " + TABLE, ExecutionOptions.DEFAULT, new RowSink() {
                    @Override
                    public void start(List<ColumnInfo> columns) throws IOException {
                        writer.start(columns);
                    }

                    @Override
                    public void row(List<Object> values) throws IOException {
                        writer.row(values);
                    }

                    @Override
                    public void end() throws IOException {
                        writer.end();
                    }
                }).join();
            }
            double ms = ms(start);
            check(n == expected, "righe esportate " + n + " invece di " + expected);
            double mb = Files.size(csv) / (1024.0 * 1024.0);
            bench("export.csv_ms", ms);
            bench("export.csv_mb", mb);
            bench("export.mb_s", mb / (ms / 1000));
            System.out.printf(Locale.ROOT, "PERF export CSV: %d righe, %.0f MB in %.0f ms%n", n, mb, ms);
        }
    }

    // ------------------------------------------------------------------ import

    private static void importCsv(ConnectionFactory factory, Path db, Path csv, long expected) throws Exception {
        Files.deleteIfExists(db);
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute(DDL);
        }
        try (DatabaseSession s = factory.open(profile(db), null)) {
            DatabasePlugin plugin = s.plugin();
            MetaNode node = TableCopy.tableNode(null, null, TABLE);
            long start = System.nanoTime();
            TableInfo info = s.metadata().tableInfo(node).join();
            List<String> targets = info.columns().stream().map(ColumnDef::name).toList();
            List<ImportType> types = info.columns().stream().map(col -> ImportCsvDialog.typeOf(col, plugin))
                    .toList();
            long n;
            ConvertedRows rows;
            try (CsvReader reader = CsvReader.open(csv, StandardCharsets.UTF_8, null)) {
                List<String> header = reader.next();
                CsvImportPlan plan = CsvImportPlan.propose(header, targets);
                rows = plan.convert(reader, types, new ImportOptions(true, false));
                n = s.insertBatch(node, rows.columns(), rows, 500, ExecutionOptions.DEFAULT).join();
            }
            double ms = ms(start);
            check(n == expected, "righe importate " + n + " invece di " + expected);
            check(rows.errorCount() == 0, "errori di conversione: " + rows.errorCount());
            double mb = Files.size(csv) / (1024.0 * 1024.0);
            bench("import.csv_ms", ms);
            bench("import.mb_s", mb / (ms / 1000));
            System.out.printf(Locale.ROOT, "PERF import CSV: %d righe, %.0f MB in %.0f ms%n", n, mb, ms);
        }
        Files.deleteIfExists(db);
    }

    // ---------------------------------------------------------- completamento

    private static void completion(ConnectionFactory factory, Path db, int tables) throws Exception {
        try (DatabaseSession s = factory.open(profile(db), null)) {
            DatabasePlugin plugin = s.plugin();
            long start = System.nanoTime();
            List<TableInfo> infos = s.metadata().schemaModel(null, null).join();
            Catalog view = new Catalog(infos);
            double catalogMs = ms(start);
            check(view.tables.size() == tables, "tabelle nel catalogo: " + view.tables.size());
            bench("completamento.catalogo_ms", catalogMs);

            SqlCompleter completer = new SqlCompleter(deer.client.app.ExplanationTexts.texts(plugin.sqlFunctions()));
            String last = name(tables - 1);
            String prefix = last.substring(0, last.length() - 2);
            String fromText = "SELECT * FROM " + prefix;
            int lastTables = 0;
            for (int i = 0; i < COMPLETION_CALLS; i++) {
                long t = System.nanoTime();
                List<Completion> found = completer.complete(fromText, fromText.length(), plugin.flavor(), view);
                bench("completamento.tabelle_ms", ms(t));
                lastTables = (int) found.stream().filter(x -> x.label().startsWith(prefix)).count();
            }
            check(lastTables > 0, "nessuna tabella proposta per «" + prefix + "»");

            String middle = name(tables / 2);
            String columnsText = "SELECT x. FROM " + middle + " x";
            int caret = "SELECT x.".length();
            int lastColumns = 0;
            for (int i = 0; i < COMPLETION_CALLS; i++) {
                long t = System.nanoTime();
                List<Completion> found = completer.complete(columnsText, caret, plugin.flavor(), view);
                bench("completamento.colonne_ms", ms(t));
                lastColumns = found.size();
            }
            check(lastColumns >= 6, "colonne proposte: " + lastColumns);
            System.out.printf(Locale.ROOT, "PERF completamento: catalogo di %d tabelle in %.0f ms, %d tabelle e %d "
                    + "colonne proposte%n", tables, catalogMs, lastTables, lastColumns);
        }
    }

    /** Il catalogo per il completamento, costruito da {@code schemaModel} come fa {@code CatalogCache}. */
    private static final class Catalog implements CatalogView {
        private final List<TableRef> tables = new ArrayList<>();
        private final Map<String, List<ColumnRef>> columns = new HashMap<>();
        private final Map<String, List<ForeignKeyRef>> keys = new HashMap<>();

        Catalog(List<TableInfo> infos) {
            for (TableInfo info : infos) {
                String name = info.table().name();
                tables.add(new TableRef(null, name, TableRef.Kind.TABLE));
                columns.put(name, info.columns().stream()
                        .map(c -> new ColumnRef(c.name(), c.typeName().toLowerCase(Locale.ROOT))).toList());
                List<ForeignKeyRef> fks = new ArrayList<>();
                for (ForeignKeyDef fk : info.foreignKeys()) {
                    if (fk.columns().size() == fk.refColumns().size()) {
                        fks.add(new ForeignKeyRef(fk.columns(), fk.refSchema(), fk.refTable(), fk.refColumns()));
                    }
                }
                keys.put(name, List.copyOf(fks));
            }
        }

        @Override
        public List<String> schemas() {
            return List.of();
        }

        @Override
        public List<TableRef> tables(String schemaOrNull) {
            return schemaOrNull == null ? tables : List.of();
        }

        @Override
        public List<ColumnRef> columns(TableRef table) {
            return columns.getOrDefault(table.name(), List.of());
        }

        @Override
        public List<ForeignKeyRef> foreignKeys(TableRef table) {
            return keys.getOrDefault(table.name(), List.of());
        }

        @Override
        public Optional<List<TableRef>> loadedTables(String schemaOrNull) {
            return Optional.of(tables(schemaOrNull));
        }

        @Override
        public Optional<List<ColumnRef>> loadedColumns(TableRef table) {
            return Optional.ofNullable(columns.get(table.name()));
        }
    }

    // ------------------------------------------------------------ preparazione

    /** Riempie la tabella delle vendite finché il CSV stimato arriva a {@code bytes}; dà le righe scritte. */
    private static long fillSales(Path db, long bytes) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db)) {
            try (Statement st = c.createStatement()) {
                st.execute("PRAGMA journal_mode=OFF");
                st.execute("PRAGMA synchronous=OFF");
                st.execute(DDL);
            }
            c.setAutoCommit(false);
            long written = 0;
            long id = 0;
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + TABLE + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                while (written < bytes) {
                    id++;
                    String cliente = "cliente " + (id % 50_000);
                    String email = "c" + (id % 50_000) + "@esempio.test";
                    double importo = (id % 100_000) / 100.0;
                    int quantita = (int) (1 + id % 40);
                    String creato = String.format(Locale.ROOT, "2026-%02d-%02d %02d:%02d:%02d", 1 + id % 12,
                            1 + id % 28, id % 24, id % 60, (id * 7) % 60);
                    String note = id % 5 == 0 ? "consegna rapida, imballo doppio" : "ordine normale";
                    int attivo = (int) (id % 2);
                    ps.setLong(1, id);
                    ps.setString(2, cliente);
                    ps.setString(3, email);
                    ps.setDouble(4, importo);
                    ps.setInt(5, quantita);
                    ps.setString(6, creato);
                    ps.setString(7, note);
                    ps.setInt(8, attivo);
                    ps.addBatch();
                    // La riga come la scrive il CSV: valori, sette virgole e CRLF.
                    written += Long.toString(id).length() + cliente.length() + email.length()
                            + Double.toString(importo).length() + Integer.toString(quantita).length()
                            + creato.length() + note.length() + 1 + 7 + 2;
                    if (id % 20_000 == 0) {
                        ps.executeBatch();
                    }
                }
                ps.executeBatch();
            }
            c.commit();
            return id;
        }
    }

    /** Uno schema con {@code count} tabelle da 6 colonne; ognuna punta alla precedente. */
    private static void createSchema(Path db, int count) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            c.setAutoCommit(false);
            for (int i = 0; i < count; i++) {
                String ref = i == 0 ? "" : ", precedente_id INTEGER REFERENCES " + name(i - 1) + "(id)";
                st.addBatch("CREATE TABLE " + name(i) + " (id INTEGER PRIMARY KEY, codice TEXT NOT NULL, "
                        + "descrizione TEXT, importo REAL, creato TEXT, stato INTEGER" + ref + ")");
            }
            st.executeBatch();
            c.commit();
        }
    }

    private static String name(int i) {
        return String.format(Locale.ROOT, "t%05d", i);
    }

    // ------------------------------------------------------------------ utilità

    private static ConnectionProfile profile(Path file) {
        return new ConnectionProfile("bench", "bench", "sqlite", "", 0, file.toString(), "", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    private static void bench(String metric, double value) {
        System.out.printf(Locale.ROOT, "BENCH %s %.3f%n", metric, value);
    }

    private static void info(String key, String value) {
        System.out.println("BENCH-INFO " + key + " " + value);
    }

    private static double ms(long start) {
        return (System.nanoTime() - start) / 1e6;
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new IllegalStateException(message);
        }
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            out.put(args[i], args[i + 1]);
        }
        return out;
    }

    private static String require(Map<String, String> opts, String key) {
        String v = opts.get(key);
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("manca " + key);
        }
        return v;
    }

    /** Svuota la cartella del banco; una cartella non vuota senza il segno del banco non si tocca. */
    private static void prepareDir(Path dir) throws IOException {
        Path marker = dir.resolve(".deer-bench");
        if (Files.isDirectory(dir) && !Files.exists(marker)) {
            try (var entries = Files.list(dir)) {
                if (entries.findAny().isPresent()) {
                    throw new IllegalArgumentException("la cartella del banco non è vuota e non è del banco");
                }
            }
        }
        deleteTree(dir);
        Files.createDirectories(dir);
        Files.createFile(marker);
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var paths = Files.walk(dir)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
