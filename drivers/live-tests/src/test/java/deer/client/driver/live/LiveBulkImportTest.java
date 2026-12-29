package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * L'importazione con {@code COPY} su un PostgreSQL vero: stessi valori
 * dell'{@code INSERT}, i casi in cui si torna all'{@code INSERT},
 * l'annullamento e gli errori. Un trigger per istruzione annota il comando
 * che il server ha ricevuto; con {@code statement_timeout} impostato la
 * sessione usa sempre l'{@code INSERT}, e serve da confronto.
 */
@Tag(LiveEngine.TAG)
class LiveBulkImportTest {
    private static final String TABLE = "dc_bulk";

    private static LiveEngine postgres() {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "solo PostgreSQL carica con COPY");
        return engine;
    }

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static String one(DatabaseSession s, String sql) {
        return String.valueOf(LiveEngine.rows(s, sql).getFirst().getFirst());
    }

    /** Crea la tabella e il trigger che annota i comandi. */
    private static void create(DatabaseSession s, String columns) {
        drop(s);
        exec(s, "CREATE TABLE dc_bulk (" + columns + ")");
        watch(s, "dc_bulk");
    }

    private static void watch(DatabaseSession s, String table) {
        exec(s, "CREATE TABLE dc_bulk_log (n serial, comando text)");
        exec(s, "CREATE FUNCTION dc_bulk_nota() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "INSERT INTO dc_bulk_log (comando) VALUES (split_part(current_query(), ' ', 1)); "
                + "RETURN NULL; END $$");
        exec(s, "CREATE TRIGGER dc_bulk_nota AFTER INSERT ON " + table
                + " FOR EACH STATEMENT EXECUTE FUNCTION dc_bulk_nota()");
    }

    private static void drop(DatabaseSession s) {
        exec(s, "DROP VIEW IF EXISTS dc_bulk_vista");
        exec(s, "DROP TABLE IF EXISTS dc_bulk, dc_bulk_log, dc_bulk_madre CASCADE");
        exec(s, "DROP FUNCTION IF EXISTS dc_bulk_nota(), dc_bulk_lento() CASCADE");
        exec(s, "DROP DOMAIN IF EXISTS dc_bulk_dominio");
    }

    /** I comandi ricevuti dal server, senza ripetizioni consecutive. */
    private static List<String> commands(DatabaseSession s) {
        List<String> out = new ArrayList<>();
        for (List<Object> row : LiveEngine.rows(s, "SELECT comando FROM dc_bulk_log ORDER BY n")) {
            String c = String.valueOf(row.getFirst());
            if (out.isEmpty() || !out.getLast().equals(c)) {
                out.add(c);
            }
        }
        return out;
    }

    private static CompletableFuture<Long> insert(LiveEngine e, DatabaseSession s, List<String> columns,
            Iterator<List<Object>> rows) {
        return s.insertBatch(e.node(MetaKind.TABLE, TABLE), columns, rows, 500, ExecutionOptions.DEFAULT);
    }

    @Test
    void copyEInsertScrivonoGliStessiValori() throws Exception {
        LiveEngine engine = postgres();
        List<String> columns = List.of("id", "t", "v", "c", "i2", "i8", "n", "n2", "f4", "f8", "b", "d", "ts",
                "ts0", "tz", "u", "j", "jb");
        List<List<Object>> rows = new ArrayList<>();
        String[] texts = {"", "\\N", "\\", "\\.", "a\tb", "a\nb", "a\r\nb", "\\t", " spazi ", "città € 😀 \\ à\t",
                "\"virgolette\", 'apici'", "\b\f\u000b\u0001", null, "NULL", "x".repeat(70_000) + "è\\"};
        for (int i = 0; i < texts.length; i++) {
            String shortText = texts[i] != null && texts[i].length() > 30 ? "lungo" : texts[i];
            LocalDateTime ts = LocalDateTime.of(2026, 1 + i % 12, 1 + i, i, 30, i, i * 1000);
            rows.add(Arrays.asList(i, texts[i], shortText, shortText == null ? null : "c" + i, i, Long.MAX_VALUE - i,
                    new BigDecimal("12345678901234567890.0123456789").movePointLeft(i),
                    new BigDecimal("1.005").add(BigDecimal.valueOf(i)), 0.1 * i, i == 3 ? Double.NaN : Math.PI * i,
                    i % 2 == 0, LocalDate.of(1 + i * 700, 2, 28), ts, ts.withNano(500_000_000),
                    i % 2 == 0 ? ts : OffsetDateTime.of(ts, ZoneOffset.ofHoursMinutes(5, 30)),
                    "123e4567-e89b-12d3-a456-4266141740" + (10 + i), "{\"a\": \"\\n\\u00e8\", \"b\":  " + i + "}",
                    "{\"a\": \"\\n\", \"b\":  " + i + "}"));
        }
        // Zeri, esponenti, limiti e le ore che il cambio d'ora salta o ripete.
        rows.add(Arrays.asList(100, "a", "b   ", "c", -32768, BigInteger.valueOf(Long.MIN_VALUE),
                new BigDecimal("1E+5"), new BigDecimal("1E-7"), 1e-40, Double.MIN_VALUE, null,
                LocalDate.of(9999, 12, 31), LocalDateTime.of(1, 1, 1, 0, 0), LocalDateTime.of(2026, 1, 1, 0, 0),
                LocalDateTime.of(2026, 3, 29, 2, 30), null, "null", "null"));
        rows.add(Arrays.asList(101, "a", "b", "c", 32767, 0L, new BigDecimal("0.000"), new BigDecimal("-0.005"),
                16777217, Double.POSITIVE_INFINITY, null, null, null, null, LocalDateTime.of(2026, 10, 25, 2, 30),
                null, null, null));
        try (DatabaseSession s = engine.open()) {
            create(s, "id int PRIMARY KEY, t text, v varchar(30), c char(5), i2 smallint, i8 bigint, n numeric, "
                    + "n2 numeric(12,2), f4 real, f8 double precision, b boolean, d date, ts timestamp, "
                    + "ts0 timestamp(0), tz timestamptz, u uuid, j json, jb jsonb");
            try {
                exec(s, "SET TimeZone = 'Europe/Rome'");
                String dump = "SELECT md5(r::text), octet_length(t), r::text FROM dc_bulk r ORDER BY id";
                exec(s, "SET extra_float_digits = 3");
                exec(s, "SET statement_timeout = '1h'");
                assertEquals(rows.size(), insert(engine, s, columns, rows.iterator()).join());
                List<List<Object>> expected = LiveEngine.rows(s, dump);
                assertEquals(List.of("INSERT"), commands(s));
                exec(s, "TRUNCATE dc_bulk, dc_bulk_log");
                exec(s, "SET statement_timeout = 0");
                assertEquals(rows.size(), insert(engine, s, columns, rows.iterator()).join());
                assertEquals(List.of("COPY"), commands(s));
                List<List<Object>> actual = LiveEngine.rows(s, dump);
                assertEquals(expected.size(), actual.size());
                for (int i = 0; i < expected.size(); i++) {
                    assertEquals(expected.get(i), actual.get(i), "riga " + i);
                }
            } finally {
                drop(s);
            }
        }
    }

    @Test
    void unValoreCheCopyNonSaScriverePassaDallInsert() throws Exception {
        LiveEngine engine = postgres();
        try (DatabaseSession s = engine.open()) {
            create(s, "id int, n numeric");
            try {
                // Un Double in una colonna numeric il server lo arrotonda a 15 cifre solo se è un parametro.
                List<List<Object>> rows = List.of(List.of(1, BigDecimal.ONE), List.of(2, 0.1 + 0.2),
                        List.of(3, BigDecimal.TEN));
                assertEquals(3, insert(engine, s, List.of("id", "n"), rows.iterator()).join());
                assertEquals(List.of("COPY", "INSERT"), commands(s));
                assertEquals("1,0.3,10", one(s, "SELECT string_agg(n::text, ',' ORDER BY id) FROM dc_bulk"));
            } finally {
                drop(s);
            }
        }
    }

    @Test
    void doveCopyNonEUgualeAllInsertSiUsaLInsert() throws Exception {
        LiveEngine engine = postgres();
        List<List<Object>> rows = List.of(List.of(1, "a"), List.of(2, "b"));
        List<String> columns = List.of("id", "t");
        try (DatabaseSession s = engine.open()) {
            try {
                create(s, "id int, t text");
                exec(s, "CREATE RULE dc_bulk_regola AS ON INSERT TO dc_bulk WHERE NEW.id = 1 DO INSTEAD NOTHING");
                insert(engine, s, columns, rows.iterator()).join();
                assertEquals("1", one(s, "SELECT count(*) FROM dc_bulk"), "la regola vale");
                assertEquals(List.of("INSERT"), commands(s));

                create(s, "id int, t text");
                exec(s, "ALTER TABLE dc_bulk ENABLE ROW LEVEL SECURITY");
                insert(engine, s, columns, rows.iterator()).join();
                assertEquals(List.of("INSERT"), commands(s), "sicurezza per riga");

                create(s, "id int GENERATED ALWAYS AS IDENTITY, t text");
                assertThrows(CompletionException.class, () -> insert(engine, s, columns, rows.iterator()).join());
                assertEquals("0", one(s, "SELECT count(*) FROM dc_bulk"));

                exec(s, "DROP TABLE dc_bulk");
                exec(s, "CREATE DOMAIN dc_bulk_dominio AS text CHECK (VALUE <> 'z')");
                exec(s, "CREATE TABLE dc_bulk (id int, t dc_bulk_dominio)");
                exec(s, "TRUNCATE dc_bulk_log");
                exec(s, "CREATE TRIGGER dc_bulk_nota AFTER INSERT ON dc_bulk FOR EACH STATEMENT "
                        + "EXECUTE FUNCTION dc_bulk_nota()");
                insert(engine, s, columns, rows.iterator()).join();
                assertEquals(List.of("INSERT"), commands(s), "dominio");

                create(s, "id int, t text");
                exec(s, "CREATE VIEW dc_bulk_vista AS SELECT * FROM dc_bulk");
                MetaNode view = engine.node(MetaKind.VIEW, "dc_bulk_vista");
                assertEquals(2, s.insertBatch(view, columns, rows.iterator(), 500, ExecutionOptions.DEFAULT).join());
                assertEquals(List.of("INSERT"), commands(s), "vista aggiornabile");
            } finally {
                drop(s);
            }
        }
    }

    @Test
    void unaTabellaPartizionataSiCaricaConCopy() throws Exception {
        LiveEngine engine = postgres();
        try (DatabaseSession s = engine.open()) {
            try {
                drop(s);
                exec(s, "CREATE TABLE dc_bulk (id int, t text) PARTITION BY RANGE (id)");
                exec(s, "CREATE TABLE dc_bulk_a PARTITION OF dc_bulk FOR VALUES FROM (0) TO (10)");
                exec(s, "CREATE TABLE dc_bulk_b PARTITION OF dc_bulk FOR VALUES FROM (10) TO (20)");
                watch(s, "dc_bulk");
                insert(engine, s, List.of("id", "t"), List.of(List.<Object>of(1, "a"), List.<Object>of(11, "b"))
                        .iterator()).join();
                assertEquals(List.of("COPY"), commands(s));
                assertEquals("1", one(s, "SELECT count(*) FROM dc_bulk_b"));
            } finally {
                drop(s);
            }
        }
    }

    @Test
    void unErroreDelServerAnnullaTuttoELaSessioneResta() throws Exception {
        LiveEngine engine = postgres();
        try (DatabaseSession s = engine.open()) {
            create(s, "id int PRIMARY KEY, t varchar(5)");
            try {
                for (int bad : new int[] {3, 200_000}) {
                    Iterator<List<Object>> rows = LongStream.range(0, 200_010).mapToObj(i ->
                            List.<Object>of(i == bad ? 1L : i, "abc")).iterator();
                    var e = assertThrows(CompletionException.class,
                            () -> insert(engine, s, List.of("id", "t"), rows).join());
                    assertTrue(e.getMessage().contains("dc_bulk_pkey"), e.getMessage());
                    assertEquals("0", one(s, "SELECT count(*) FROM dc_bulk"));
                    assertTrue(s.isAutoCommit());
                }
                var tooLong = assertThrows(CompletionException.class, () -> insert(engine, s, List.of("id", "t"),
                        List.of(List.<Object>of(1, "a"), List.<Object>of(2, "troppo lungo")).iterator()).join());
                assertTrue(tooLong.getMessage().contains("line 2"), tooLong.getMessage());

                // L'errore di chi dà le righe: un file che si rompe a metà.
                Iterator<List<Object>> broken = LongStream.range(0, 100_000).mapToObj(i -> {
                    if (i == 90_000) {
                        throw new IllegalStateException("file rotto");
                    }
                    return List.<Object>of(i, "abc");
                }).iterator();
                var fromFile = assertThrows(CompletionException.class,
                        () -> insert(engine, s, List.of("id", "t"), broken).join());
                assertTrue(fromFile.getMessage().contains("file rotto"), fromFile.getMessage());
                assertEquals("0", one(s, "SELECT count(*) FROM dc_bulk"));
            } finally {
                drop(s);
            }
        }
    }

    @Test
    void inTransazioneManualeUnErroreAnnullaSoloLImportazione() throws Exception {
        LiveEngine engine = postgres();
        try (DatabaseSession s = engine.open()) {
            create(s, "id int PRIMARY KEY, t text");
            try {
                s.setAutoCommit(false).join();
                exec(s, "INSERT INTO dc_bulk VALUES (1, 'prima')");
                assertThrows(CompletionException.class, () -> insert(engine, s, List.of("id", "t"),
                        List.of(List.<Object>of(2, "a"), List.<Object>of(2, "b")).iterator()).join());
                assertEquals("1", one(s, "SELECT count(*) FROM dc_bulk"));
                insert(engine, s, List.of("id", "t"), List.of(List.<Object>of(5, "a")).iterator()).join();
                assertTrue(s.transactionPending());
                s.rollback().join();
                assertEquals("0", one(s, "SELECT count(*) FROM dc_bulk"));
                s.commit().join();
                s.setAutoCommit(true).join();
            } finally {
                drop(s);
            }
        }
    }

    /** Si annulla mentre le righe scorrono, mentre il server è in un trigger lento e mentre finisce. */
    @Test
    void lAnnullamentoFermaLImportazioneInOgniMomento() throws Exception {
        LiveEngine engine = postgres();
        try (DatabaseSession s = engine.open()) {
            create(s, "id bigint, t text");
            try {
                stop(engine, s, LongStream.iterate(0, i -> i + 1), "righe senza fine");

                exec(s, "CREATE FUNCTION dc_bulk_lento() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                        + "PERFORM pg_sleep(0.05); RETURN NEW; END $$");
                exec(s, "CREATE TRIGGER dc_bulk_lento BEFORE INSERT ON dc_bulk FOR EACH ROW "
                        + "EXECUTE FUNCTION dc_bulk_lento()");
                stop(engine, s, LongStream.iterate(0, i -> i + 1), "trigger lento a ogni riga");
                stop(engine, s, LongStream.range(0, 5_000), "tutte le righe mandate, il server lavora ancora");
            } finally {
                drop(s);
            }
        }
    }

    private static void stop(LiveEngine engine, DatabaseSession s, LongStream ids, String when) throws Exception {
        CompletableFuture<Long> running = insert(engine, s, List.of("id", "t"),
                ids.mapToObj(i -> List.<Object>of(i, "abc")).iterator());
        Thread.sleep(1500);
        assertFalse(running.isDone(), when + ": finita prima: " + running);
        long start = System.nanoTime();
        s.cancel();
        var e = assertThrows(ExecutionException.class, () -> running.get(30, TimeUnit.SECONDS), when);
        double ms = (System.nanoTime() - start) / 1e6;
        assertTrue(ms < 5_000, when + ": fermata dopo " + ms + " ms");
        assertTrue(e.getMessage().contains("Importazione annullata"), when + ": " + e.getMessage());
        assertEquals("0", one(s, "SELECT count(*) FROM dc_bulk"), when);
        assertTrue(s.isAutoCommit(), when);
    }

    @Test
    void siContanoSoloLeRigheCheIlServerHaInserito() throws Exception {
        LiveEngine engine = postgres();
        List<List<Object>> rows = List.of(List.of(1, "a"), List.of(2, "no"), List.of(3, "c"));
        try (DatabaseSession s = engine.open()) {
            create(s, "id int, t text");
            try {
                exec(s, "CREATE FUNCTION dc_bulk_lento() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                        + "IF NEW.t = 'no' THEN RETURN NULL; END IF; RETURN NEW; END $$");
                exec(s, "CREATE TRIGGER dc_bulk_scarta BEFORE INSERT ON dc_bulk FOR EACH ROW "
                        + "EXECUTE FUNCTION dc_bulk_lento()");
                assertEquals(2, insert(engine, s, List.of("id", "t"), rows.iterator()).join());
                assertEquals("2", one(s, "SELECT count(*) FROM dc_bulk"));
            } finally {
                drop(s);
            }
        }
    }
}
