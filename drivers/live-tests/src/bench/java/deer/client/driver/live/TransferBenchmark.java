package deer.client.driver.live;

import deer.client.db.ColumnInfo;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.RowSink;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Export e import CSV di una tabella PostgreSQL senza finestra,
 * con le classi di «Esporta» e «Importa». La tabella la crea la prova. A ogni giro:
 * l'export, l'import con {@code COPY} e l'import con {@code INSERT}, che si
 * ottiene impostando {@code statement_timeout}. Il primo giro scalda la JVM e
 * non conta.
 *
 * <pre>
 *   scripts/live-engine.sh postgresql-17 -- ./gradlew :drivers:live-tests:transferBench \
 *       -PtransferArgs="1000000 5"        # righe, giri
 * </pre>
 */
public final class TransferBenchmark {
    private static final List<ImportType> TYPES = List.of(ImportType.INTEGER, ImportType.TEXT, ImportType.TEXT,
            ImportType.DECIMAL, ImportType.INTEGER, ImportType.TIMESTAMP, ImportType.TEXT, ImportType.BOOLEAN);

    private TransferBenchmark() {}

    public static void main(String[] args) throws Exception {
        long rows = args.length > 0 ? Long.parseLong(args[0]) : 1_000_000;
        int rounds = args.length > 1 ? Integer.parseInt(args[1]) : 5;
        LiveEngine engine = LiveEngine.fromEnvironment();
        Path csv = Files.createTempFile("deer-client-vendite", ".csv");
        List<Double> export = new ArrayList<>();
        List<Double> copy = new ArrayList<>();
        List<Double> insert = new ArrayList<>();
        try (DatabaseSession s = engine.open()) {
            exec(s, "DROP TABLE IF EXISTS dc_vendite, dc_vendite_import");
            exec(s, "CREATE TABLE dc_vendite (id integer PRIMARY KEY, cliente text, email text, "
                    + "importo numeric(12,2), quantita integer, creato timestamp, note text, attivo boolean)");
            exec(s, "INSERT INTO dc_vendite SELECT i, 'Cliente ' || (i % 9973), 'cliente' || (i % 9973) || "
                    + "'@esempio.it', (i % 100000) / 100.0, 1 + i % 50, timestamp '2026-01-01' + (i % 31536000) "
                    + "* interval '1 second', 'Nota della vendita numero ' || i, i % 3 <> 0 "
                    + "FROM generate_series(1, " + rows + ") i");
            exec(s, "CREATE TABLE dc_vendite_import (LIKE dc_vendite INCLUDING ALL)");
            for (int round = 0; round <= rounds; round++) {
                double e = export(s, csv, rows);
                double c = load(engine, s, csv, rows, "0");
                double i = load(engine, s, csv, rows, "1h");
                System.out.printf(Locale.ROOT, "GIRO %d export %.0f ms, import COPY %.0f ms, import INSERT %.0f ms%n",
                        round, e, c, i);
                if (round > 0) {
                    export.add(e);
                    copy.add(c);
                    insert.add(i);
                }
            }
            exec(s, "DROP TABLE dc_vendite, dc_vendite_import");
        } finally {
            Files.deleteIfExists(csv);
        }
        report("export", export);
        report("import COPY", copy);
        report("import INSERT", insert);
        System.exit(0);
    }

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static double export(DatabaseSession s, Path csv, long rows) throws IOException {
        long start = System.nanoTime();
        try (RowWriter writer = Exporters.open(ExportFormat.CSV, csv, ExportOptions.defaults())) {
            long n = s.stream("SELECT * FROM dc_vendite", ExecutionOptions.DEFAULT, new RowSink() {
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
            check(n == rows, "righe esportate: " + n);
        }
        return (System.nanoTime() - start) / 1e6;
    }

    private static double load(LiveEngine engine, DatabaseSession s, Path csv, long rows, String timeout)
            throws IOException {
        exec(s, "TRUNCATE dc_vendite_import");
        exec(s, "SET statement_timeout = '" + timeout + "'");
        MetaNode table = engine.node(MetaKind.TABLE, "dc_vendite_import");
        long start = System.nanoTime();
        double ms;
        try (CsvReader reader = CsvReader.open(csv, StandardCharsets.UTF_8, null)) {
            ConvertedRows converted = CsvImportPlan.identity(reader.next()).convert(reader, TYPES,
                    ImportOptions.defaults());
            long n = s.insertBatch(table, converted.columns(), converted, 500, ExecutionOptions.DEFAULT).join();
            ms = (System.nanoTime() - start) / 1e6;
            check(n == rows && converted.rejectedRows() == 0, "righe importate: " + n);
        }
        exec(s, "SET statement_timeout = 0");
        return ms;
    }

    private static void report(String what, List<Double> values) {
        Collections.sort(values);
        System.out.printf(Locale.ROOT, "MISURA %s: mediana %.0f ms (%.0f–%.0f), %d misure%n", what,
                values.get(values.size() / 2), values.getFirst(), values.getLast(), values.size());
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new IllegalStateException(message);
        }
    }
}
