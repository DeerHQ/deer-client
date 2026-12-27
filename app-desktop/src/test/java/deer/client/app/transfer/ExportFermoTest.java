package deer.client.app.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Un export in streaming non fa aspettare il file a chi lo chiede e non rovina quello che c'era. */
class ExportFermoTest {
    private static final String ROWS = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 500) "
            + "SELECT i FROM n";

    @TempDir
    Path dir;
    private DatabaseSession session;
    private final AtomicLong count = new AtomicLong();
    private final CountDownLatch opening = new CountDownLatch(1);
    private final CountDownLatch open = new CountDownLatch(1);

    @BeforeEach
    void connect() throws Exception {
        session = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers"))).open(
                new ConnectionProfile("s", "sqlite", "sqlite", "", 0, dir.resolve("a.db").toString(), "", "", Map.of(),
                        Environment.DEV, "", false, true, false), null);
    }

    @AfterEach
    void close() {
        open.countDown();
        session.close();
    }

    private static RowWriter csv(Path file) throws IOException {
        return Exporters.open(ExportFormat.CSV, file, ExportOptions.defaults().withBom(false));
    }

    private StreamedExport export(Path file, StreamedExport.Opener opener, boolean leave) {
        return new StreamedExport(file, opener, columns -> UnaryOperator.identity(), count, leave);
    }

    private CompletableFuture<Long> run(StreamedExport export, String sql) {
        return export.run(CompletableFuture.completedFuture(session), sql, ExecutionOptions.DEFAULT);
    }

    /** Un file che non si apre finché la prova non vuole. */
    private RowWriter stuck(Path file) throws IOException {
        opening.countDown();
        try {
            open.await();
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
        return csv(file);
    }

    private List<String> files() throws IOException {
        try (var s = Files.list(dir)) {
            return s.map(p -> p.getFileName().toString()).filter(n -> n.contains(".csv")).sorted().toList();
        }
    }

    @Test
    void conIlFileFermoChiLoChiedeProsegueEPoiLeRigheCiSonoTutte() throws Exception {
        Path file = dir.resolve("a.csv");
        // Aperto sul thread di chi chiede, run non tornerebbe: la pipe si apre solo dopo.
        CompletableFuture<Long> done = run(export(file, this::stuck, true), ROWS);
        assertTrue(opening.await(10, TimeUnit.SECONDS));
        assertFalse(done.isDone());
        open.countDown();
        assertEquals(500, done.get(10, TimeUnit.SECONDS));
        assertEquals(500, count.get());
        assertEquals(501, Files.readAllLines(file).size());
        assertEquals(List.of("a.csv"), files());
    }

    @Test
    void siAnnullaSubitoAncheConIlFileFermo() throws Exception {
        Path file = Files.writeString(dir.resolve("a.csv"), "buono");
        StreamedExport export = export(file, this::stuck, true);
        CompletableFuture<Long> done = run(export, ROWS);
        assertTrue(opening.await(10, TimeUnit.SECONDS));
        export.cancel();
        assertInstanceOf(CancellationException.class, assertThrows(CancellationException.class,
                () -> done.get(1, TimeUnit.SECONDS)));
        assertNull(export.incomplete());
        open.countDown();
        for (int i = 0; i < 100 && files().size() > 1; i++) {
            Thread.sleep(50);
        }
        assertEquals(List.of("a.csv"), files(), "ciò che si apre dopo l'annullamento si toglie");
        assertEquals("buono", Files.readString(file));
    }

    @Test
    void unaQuerySbagliataLasciaIlFileDiPrima() throws Exception {
        Path file = Files.writeString(dir.resolve("a.csv"), "buono");
        CompletableFuture<Long> done = run(export(file, ExportFermoTest::csv, true), "SELECT * FROM manca");
        assertThrows(ExecutionException.class, () -> done.get(10, TimeUnit.SECONDS));
        assertEquals("buono", Files.readString(file));
        assertEquals(List.of("a.csv"), files());
    }

    @Test
    void unExportAnnullatoAMetàLasciaLeRigheScritteAccantoAlFileDiPrima() throws Exception {
        Path good = Files.writeString(dir.resolve("a.csv"), "buono");
        StreamedExport export = cancelledAtRow(good, true);
        assertEquals("a.csv.part", export.incomplete().getFileName().toString());
        assertEquals("buono", Files.readString(good));
        assertTrue(Files.readAllLines(export.incomplete()).size() > 100);

        StreamedExport fresh = cancelledAtRow(dir.resolve("b.csv"), true);
        assertEquals(dir.resolve("b.csv"), fresh.incomplete());

        StreamedExport dropped = cancelledAtRow(dir.resolve("c.csv"), false);
        assertNull(dropped.incomplete());
        assertEquals(List.of("a.csv", "a.csv.part", "b.csv"), files());
    }

    /** Un export annullato mentre si scrive la centesima riga. */
    private StreamedExport cancelledAtRow(Path file, boolean leave) {
        count.set(0);
        StreamedExport[] export = new StreamedExport[1];
        export[0] = new StreamedExport(file, ExportFermoTest::csv, columns -> row -> {
            if (count.get() == 99) {
                export[0].cancel();
            }
            return row;
        }, count, leave);
        CompletableFuture<Long> done = run(export[0], ROWS);
        assertThrows(ExecutionException.class, () -> done.get(10, TimeUnit.SECONDS));
        return export[0];
    }

    @Test
    void unErroreAllUltimaScritturaNonDàUnFileIncompletoPerBuono() throws Exception {
        Path file = Files.writeString(dir.resolve("a.csv"), "buono");
        CompletableFuture<Long> done = run(export(file, part -> new FailingClose(csv(part)), true), ROWS);
        var e = assertThrows(ExecutionException.class, () -> done.get(10, TimeUnit.SECONDS));
        assertEquals("disco pieno", e.getCause().getMessage());
        assertEquals("buono", Files.readString(file));
        assertEquals(List.of("a.csv"), files());
    }

    private record FailingClose(RowWriter writer) implements RowWriter {
        @Override
        public void start(List<deer.client.db.ColumnInfo> columns) throws IOException {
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

        @Override
        public void close() throws IOException {
            writer.close();
            throw new IOException("disco pieno");
        }
    }
}
