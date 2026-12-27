package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.BoundStatement;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.KeysetPaging;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Le pagine per chiave primaria della scheda Dati sul motore vero:
 * nessuna riga persa o ripetuta con 0, 199, 200, 201, 5.000 e 100.000 righe,
 * con una chiave composta e con una chiave di testo con maiuscole e accenti
 * (l'ordine e il confronto {@code >} del motore devono essere gli stessi);
 * la prima richiesta trasferisce al più {@code pageSize + 1} righe, con i
 * dialetti del limite di ogni motore ({@code LIMIT}, {@code TOP (n)},
 * {@code FETCH FIRST}) e i parametri. Con un ordine scelto (anche
 * discendente, anche su una colonna con NULL) o senza chiave si resta al
 * modo di prima, che deve dare ancora tutte le righe.
 *
 * <p>Misura anche «Applica → prima pagina» prima (la query con
 * {@code LIMIT 5000} che la scheda Dati usa ancora senza chiave o con un
 * ordine scelto) e dopo (la prima pagina per chiave), su righe da circa
 * 1 KB, in locale e dietro {@link CountingLatencyProxy} con 20 ms di andata
 * e ritorno: righe {@code MISURA keyset}.
 *
 * <pre>scripts/live-engine.sh postgresql-17 --tests '*LiveKeysetPaging*'</pre>
 *
 * Gira su PostgreSQL, CockroachDB, MySQL, MariaDB, SQL Server e Oracle;
 * altrove (motori senza chiavi o in un file) si salta.
 */
@Tag(LiveEngine.TAG)
class LiveKeysetPagingTest {
    private static final int ROWS = 100_000;
    private static final int WIDE_ROWS = 10_000;
    private static final int PAGE = 200;
    /** Il limite della scheda Dati senza chiave ({@code ObjectEditorTab.MAX_DATA_ROWS}). */
    private static final int OLD_LIMIT = 5_000;
    private static final int RUNS = Integer.getInteger("keyset.prove", 15);
    private static final Set<String> ENGINES =
            Set.of("postgresql", "cockroachdb", "mysql", "mariadb", "sqlserver", "oracle");

    /**
     * Parole con maiuscole, accenti, spazi, cifre e segni. Con le collation
     * che non distinguono maiuscole o accenti (MySQL, SQL Server) alcune sono
     * uguali tra loro: la chiave le rifiuta e restano fuori.
     */
    private static final List<String> WORDS = List.of("alfa", "Alfa", "ALFA", "àlfa", "Àlfa", "alfà", "beta",
            "Beta", "bèta", "béta", "zeta", "Zeta", "éclair", "eclair", "Eclair", "Ölfa", "olfa", "Olfa", "oz",
            "Oz", "ñandu", "nandu", "Ñandu", "straße", "strasse", "a b", "a", "A", "ab", "Ab", "aB", "a-b", "a_b",
            "_x", "1", "10", "9", "09", "ä", "Ä", "z", "Z", "æther", "aether", "ça", "ca", "Ça", "ő", "œuvre",
            "oeuvre", "x y z", "x", "xy", "XY", "über", "uber", "Über", "ü", "u", "~", "!", "Ø", "ø", "å", "Å");

    private static LiveEngine engine;
    private static String label;

    @BeforeAll
    static void prepara() throws Exception {
        engine = LiveEngine.require();
        assumeTrue(ENGINES.contains(engine.id()), engine.id() + ": niente pagine per chiave da provare");
        label = System.getenv().getOrDefault("DEER_CLIENT_TEST_ENGINE_LABEL", engine.id());
        try (DatabaseSession s = engine.open()) {
            for (String t : List.of("ks_righe", "ks_senza", "ks_composta", "ks_composta_num", "ks_parole", "ks_parole_n", "ks_larga",
                    "ks_cifre")) {
                LiveEngine.attempt(s, "DROP TABLE \"" + t + "\"");
            }
            List<String> setup = new ArrayList<>();
            setup.add("CREATE TABLE \"ks_cifre\" (\"d\" INTEGER)");
            for (int d = 0; d < 10; d++) {
                setup.add("INSERT INTO \"ks_cifre\" (\"d\") VALUES (" + d + ")");
            }
            String digits = "FROM \"ks_cifre\" a CROSS JOIN \"ks_cifre\" b CROSS JOIN \"ks_cifre\" c "
                    + "CROSS JOIN \"ks_cifre\" e CROSS JOIN \"ks_cifre\" f";
            String n = "a.\"d\" + 10 * b.\"d\" + 100 * c.\"d\" + 1000 * e.\"d\" + 10000 * f.\"d\" + 1";
            // Un decimo delle righe con «v» NULL: serve all'ordine scelto su una colonna con NULL.
            String v = "CASE WHEN a.\"d\" = 0 THEN NULL ELSE b.\"d\" END";
            setup.add("CREATE TABLE \"ks_righe\" (\"id\" INTEGER PRIMARY KEY, \"testo\" VARCHAR(60), \"v\" INTEGER)");
            setup.add("INSERT INTO \"ks_righe\" (\"id\", \"testo\", \"v\") SELECT " + n + ", '" + LiveEngine.FETCH_TEXT
                    + "', " + v + " " + digits);
            setup.add("CREATE TABLE \"ks_senza\" (\"id\" INTEGER, \"testo\" VARCHAR(60), \"v\" INTEGER)");
            setup.add("INSERT INTO \"ks_senza\" (\"id\", \"testo\", \"v\") SELECT " + n + ", '"
                    + LiveEngine.FETCH_TEXT + "', " + v + " FROM \"ks_cifre\" a CROSS JOIN \"ks_cifre\" b "
                    + "CROSS JOIN \"ks_cifre\" c CROSS JOIN \"ks_cifre\" e CROSS JOIN \"ks_cifre\" f "
                    + "WHERE f.\"d\" = 0 AND e.\"d\" < 5");
            // La chiave composta: testo, poi intero; 1.000 righe, 100 per ogni valore di «a».
            setup.add("CREATE TABLE \"ks_composta\" (\"a\" VARCHAR(20) NOT NULL, \"b\" INTEGER NOT NULL, "
                    + "\"v\" VARCHAR(20), PRIMARY KEY (\"a\", \"b\"))");
            setup.add("INSERT INTO \"ks_composta\" (\"a\", \"b\", \"v\") SELECT CONCAT('k', c.\"d\"), "
                    + "a.\"d\" + 10 * b.\"d\", CONCAT('v', a.\"d\") FROM \"ks_cifre\" a CROSS JOIN \"ks_cifre\" b "
                    + "CROSS JOIN \"ks_cifre\" c");
            // La chiave composta di soli interi, con la colonna più a destra prima nella chiave.
            setup.add("CREATE TABLE \"ks_composta_num\" (\"x\" INTEGER NOT NULL, \"y\" INTEGER NOT NULL, "
                    + "\"v\" VARCHAR(20), PRIMARY KEY (\"y\", \"x\"))");
            setup.add("INSERT INTO \"ks_composta_num\" (\"x\", \"y\", \"v\") SELECT a.\"d\" + 10 * b.\"d\", "
                    + "c.\"d\", CONCAT('v', a.\"d\") FROM \"ks_cifre\" a CROSS JOIN \"ks_cifre\" b "
                    + "CROSS JOIN \"ks_cifre\" c");
            setup.add("CREATE TABLE \"ks_parole\" (\"nome\" VARCHAR(40) PRIMARY KEY, \"n\" INTEGER)");
            if (engine.id().equals("sqlserver")) {
                // Il testo Unicode: il driver manda il parametro come nvarchar, lo stesso tipo della colonna.
                setup.add("CREATE TABLE \"ks_parole_n\" (\"nome\" NVARCHAR(40) PRIMARY KEY, \"n\" INTEGER)");
            }
            // Righe da circa 1 KB, diverse una dall'altra (Oracle comprime i valori uguali alla riga prima).
            setup.add("CREATE TABLE \"ks_larga\" (\"id\" INTEGER PRIMARY KEY, \"testo\" VARCHAR(1000))");
            setup.add("INSERT INTO \"ks_larga\" (\"id\", \"testo\") SELECT " + n.replace(" + 10000 * f.\"d\"", "")
                    + ", " + padded(n.replace(" + 10000 * f.\"d\"", "")) + " FROM \"ks_cifre\" a CROSS JOIN "
                    + "\"ks_cifre\" b CROSS JOIN \"ks_cifre\" c CROSS JOIN \"ks_cifre\" e");
            for (String sql : setup) {
                s.execute(sql, ExecutionOptions.DEFAULT.confirm()).get(600, TimeUnit.SECONDS);
            }
            int i = 0;
            for (String w : WORDS) {
                // Una parola uguale a un'altra per la collation del motore viene rifiutata: si va avanti.
                LiveEngine.attempt(s, "INSERT INTO \"ks_parole\" (\"nome\", \"n\") VALUES ('" + w + "', " + i + ")");
                if (engine.id().equals("sqlserver")) {
                    LiveEngine.attempt(s, "INSERT INTO \"ks_parole_n\" (\"nome\", \"n\") VALUES (N'" + w + "', " + i
                            + ")");
                }
                i++;
            }
            if (!s.isAutoCommit()) {
                s.commit().join();
            }
            assertEquals(ROWS, count(s, "ks_righe"));
            assertEquals(WIDE_ROWS, count(s, "ks_larga"));
        }
    }

    /** Il testo di 1.000 caratteri che comincia con il numero {@code expr}. */
    private static String padded(String expr) {
        return switch (engine.id()) {
            case "sqlserver" -> "LEFT(CONCAT(" + expr + ", REPLICATE('x', 1000)), 1000)";
            case "oracle" -> "RPAD(TO_CHAR(" + expr + "), 1000, 'x')";
            case "postgresql", "cockroachdb" -> "RPAD(CAST(" + expr + " AS VARCHAR), 1000, 'x')";
            default -> "RPAD(" + expr + ", 1000, 'x')";
        };
    }

    private static long count(DatabaseSession s, String table) {
        return ((Number) LiveEngine.rows(s, "SELECT COUNT(*) FROM \"" + table + "\"").getFirst().getFirst())
                .longValue();
    }

    private static MetaNode table(String name) {
        return engine.node(MetaKind.TABLE, name);
    }

    private static TableInfo info(DatabaseSession s, String name) throws Exception {
        return s.metadata().tableInfo(table(name)).join();
    }

    /** Le pagine per chiave della tabella: la struttura letta dal plugin deve permetterle. */
    private static KeysetPaging paging(DatabaseSession s, String name, String where) throws Exception {
        TableInfo info = info(s, name);
        return s.keysetPaging(info, where, "").join().orElseThrow(() -> new AssertionError(
                name + ": niente pagine per chiave; chiave " + info.primaryKey() + ", colonne " + info.columns()));
    }

    /** Il risultato di una scorsa: le righe e quante richieste sono servite. */
    private record Scan(List<List<Object>> rows, int requests) {}

    /** Legge tutte le pagine come «Carica altre righe» della scheda Dati. */
    private static Scan scanByKey(DatabaseSession s, KeysetPaging paging, int size) throws Exception {
        List<List<Object>> out = new ArrayList<>();
        ExecutionResult.Rows page = s.query(paging.first(size), size).get(120, TimeUnit.SECONDS);
        assertTrue(page.rows().size() <= size, "la prima pagina non supera la pagina");
        out.addAll(page.rows());
        int requests = 1;
        while (page.hasMore()) {
            page = s.query(paging.after(page.columns(), out.getLast(), size), size).get(120, TimeUnit.SECONDS);
            assertFalse(page.rows().isEmpty(), "una pagina annunciata non è mai vuota");
            assertTrue(page.rows().size() <= size);
            out.addAll(page.rows());
            requests++;
        }
        assertEquals(Math.max(1, (out.size() + size - 1) / size), requests, "nessuna richiesta in più");
        return new Scan(out, requests);
    }

    /** Il modo di prima: la query con il limite di 5.000 e il cursore letto a pagine. */
    private static List<List<Object>> scanOldWay(DatabaseSession s, String sql) throws Exception {
        var page = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).get(120, TimeUnit.SECONDS);
        List<List<Object>> out = new ArrayList<>(page.rows());
        while (page.hasMore()) {
            page = s.fetchMore(PAGE).get(120, TimeUnit.SECONDS);
            assertFalse(page.rows().isEmpty(), "una pagina annunciata non è mai vuota");
            out.addAll(page.rows());
        }
        return out;
    }

    private static long id(List<Object> row) {
        return ((Number) row.getFirst()).longValue();
    }

    private static int column(ExecutionResult.Rows rows, String name) {
        for (int i = 0; i < rows.columns().size(); i++) {
            if (rows.columns().get(i).label().equalsIgnoreCase(name)) {
                return i;
            }
        }
        throw new AssertionError("colonna " + name + " assente");
    }

    @Test
    void lePaginePerChiaveDannoTutteLeRigheUnaVoltaNellOrdineDellaChiave() throws Exception {
        for (boolean autoCommit : engine.hasManualCommit() ? new boolean[] {true, false} : new boolean[] {true}) {
            try (DatabaseSession s = engine.open(engine.profile(autoCommit))) {
                for (int count : new int[] {0, 1, 199, 200, 201, 5000, ROWS}) {
                    String what = "auto-commit " + autoCommit + ", " + count + " righe";
                    // Il filtro dell'utente sceglie quante righe: vale su ogni pagina.
                    KeysetPaging paging = paging(s, "ks_righe", "\"id\" <= " + count);
                    Scan scan = scanByKey(s, paging, PAGE);
                    assertEquals(count, scan.rows().size(), what);
                    for (int i = 0; i < count; i++) {
                        long got = id(scan.rows().get(i));
                        if (got != i + 1) {
                            throw new AssertionError(what + ": alla posizione " + i + " c'è " + got + " invece di "
                                    + (i + 1) + " (riga persa o ripetuta)");
                        }
                    }
                    System.out.println("MISURA keyset scorsa motore=" + label + " autocommit=" + autoCommit
                            + " righe=" + count + " richieste=" + scan.requests());
                }
                if (!autoCommit) {
                    s.rollback().join();
                }
            }
        }
    }

    @Test
    void laPrimaRichiestaTrasferisceAlPiuUnaPaginaPiuUnaRiga() throws Exception {
        try (DatabaseSession s = engine.open()) {
            KeysetPaging paging = paging(s, "ks_righe", "");
            BoundStatement first = paging.first(PAGE);
            // La query della prima pagina eseguita con una pagina enorme: è il server a fermarsi a 201.
            var all = (ExecutionResult.Rows) s.execute(first.sql(), new ExecutionOptions(500, ROWS, false))
                    .get(120, TimeUnit.SECONDS);
            assertEquals(PAGE + 1, all.rows().size(), first.sql());
            assertFalse(all.hasMore());
            // E così la pagina dopo, con i parametri della chiave nel dialetto del limite del motore.
            var page = s.query(first, PAGE).get(60, TimeUnit.SECONDS);
            BoundStatement next = paging.after(page.columns(), page.rows().getLast(), PAGE);
            assertFalse(next.params().isEmpty(), next.sql());
            var second = s.query(next, ROWS).get(60, TimeUnit.SECONDS);
            assertEquals(PAGE + 1, second.rows().size(), next.sql());
            assertEquals(PAGE + 1, id(second.rows().getFirst()));
            System.out.println("MISURA keyset sql motore=" + label + " prima=" + first.sql().replace('\n', ' ')
                    + " | dopo=" + next.sql().replace('\n', ' '));
        }
    }

    /**
     * Vero dove una chiave di testo usa le pagine per chiave. Oracle solo con
     * {@code NLS_SORT = BINARY}: altrimenti il suo ordine segue la lingua
     * della JVM e il confronto no ({@code OraclePlugin.keysetOrders}).
     */
    private static boolean textKeys(DatabaseSession s) throws Exception {
        return !engine.id().equals("oracle") || "BINARY".equals(nlsSort(s));
    }

    private static String nlsSort(DatabaseSession s) throws Exception {
        return String.valueOf(LiveEngine.rows(s,
                "SELECT value FROM nls_session_parameters WHERE parameter = 'NLS_SORT'").getFirst().getFirst());
    }

    @Test
    void unaChiaveCompostaScorreSenzaBuchiNeRipetizioni() throws Exception {
        try (DatabaseSession s = engine.open()) {
            // Testo poi intero.
            if (textKeys(s)) {
                KeysetPaging paging = paging(s, "ks_composta", "");
                assertEquals(2, paging.key().size());
                checkComposite(s, paging, r -> String.valueOf(r.get(0)), r -> ((Number) r.get(1)).longValue());
                // Un filtro con OR: senza parentesi la condizione della chiave lo romperebbe.
                KeysetPaging filtered = paging(s, "ks_composta", "WHERE \"a\" = 'k3' OR \"b\" < 5");
                assertEquals(100 + 9 * 5, scanByKey(s, filtered, 10).rows().size());
            } else {
                assertTrue(KeysetPaging.of(s.plugin(), info(s, "ks_composta"), "", "").isEmpty());
            }
            // Due interi, la chiave nell'ordine (y, x), diverso da quello delle colonne.
            KeysetPaging paging = paging(s, "ks_composta_num", "");
            assertEquals(List.of("y", "x"), paging.key().stream().map(c -> c.name().toLowerCase(Locale.ROOT))
                    .toList());
            checkComposite(s, paging, r -> String.format(Locale.ROOT, "%03d", ((Number) r.get(1)).longValue()),
                    r -> ((Number) r.get(0)).longValue());
            KeysetPaging filtered = paging(s, "ks_composta_num", "\"y\" = 3 OR \"x\" < 5");
            assertEquals(100 + 9 * 5, scanByKey(s, filtered, 10).rows().size());
        }
    }

    /** Scorre la tabella di 1.000 righe a pagine di varie misure: ordine (first, second), nessun buco. */
    private static void checkComposite(DatabaseSession s, KeysetPaging paging, Function<List<Object>, String> first,
            Function<List<Object>, Long> second) throws Exception {
        for (int size : new int[] {1, 7, 100, 200, 999, 1000}) {
            Scan scan = scanByKey(s, paging, size);
            assertEquals(1000, scan.rows().size(), "pagine da " + size);
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < scan.rows().size(); i++) {
                List<Object> r = scan.rows().get(i);
                String a = first.apply(r);
                long b = second.apply(r);
                assertTrue(seen.add(a + "/" + b), "riga ripetuta " + a + "/" + b);
                if (i > 0) {
                    List<Object> p = scan.rows().get(i - 1);
                    String a0 = first.apply(p);
                    long b0 = second.apply(p);
                    assertTrue(a0.compareTo(a) < 0 || a0.equals(a) && b0 < b,
                            "ordine della chiave alla riga " + i + ": " + a0 + "/" + b0 + " poi " + a + "/" + b);
                }
            }
        }
    }

    /**
     * Una chiave di testo con maiuscole, accenti e segni: l'ordine della
     * query e il confronto della pagina dopo devono seguire la stessa
     * collation, altrimenti qualche riga si perde o si ripete.
     */
    @Test
    void unaChiaveDiTestoSegueLaCollationDelMotore() throws Exception {
        try (DatabaseSession s = engine.open()) {
            checkWords(s, "ks_parole", "collation del motore");
            if (engine.id().equals("sqlserver")) {
                checkWords(s, "ks_parole_n", "nvarchar");
            }
        }
    }

    /**
     * Oracle: il driver imposta la lingua della sessione da quella della
     * JVM, e con l'italiano l'ordinamento delle stringhe ({@code NLS_SORT})
     * non è più binario. L'ordine delle pagine e il confronto con l'ultima
     * chiave devono restare d'accordo anche così.
     */
    @Test
    void unaChiaveDiTestoScorreAncheConUnaLinguaDiversaDallInglese() throws Exception {
        Locale before = Locale.getDefault();
        try {
            for (Locale locale : List.of(Locale.ITALY, Locale.GERMANY, Locale.US)) {
                Locale.setDefault(locale);
                try (DatabaseSession s = engine.open()) {
                    String nls = engine.id().equals("oracle") ? " NLS_SORT=" + nlsSort(s) : "";
                    checkWords(s, "ks_parole", "lingua " + locale + nls);
                }
            }
        } finally {
            Locale.setDefault(before);
        }
    }

    /**
     * Oracle con {@code NLS_SORT = BINARY} anche se la lingua della JVM è
     * l'italiano: la chiave di testo usa le pagine per chiave, e
     * ordine e confronto restano d'accordo.
     */
    @Test
    void oracleConNlsSortBinaryUsaLePaginePerChiaveDiTesto() throws Exception {
        assumeTrue(engine.id().equals("oracle"), "solo Oracle");
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.ITALY);
            try (DatabaseSession s = engine.open()) {
                s.execute("ALTER SESSION SET NLS_SORT = BINARY", ExecutionOptions.DEFAULT.confirm())
                        .get(60, TimeUnit.SECONDS);
                assertEquals("BINARY", nlsSort(s));
                assertTrue(s.keysetPaging(info(s, "ks_parole"), "", "").join().isPresent());
                checkWords(s, "ks_parole", "lingua it_IT NLS_SORT=BINARY");
                s.execute("ALTER SESSION SET NLS_SORT = WEST_EUROPEAN", ExecutionOptions.DEFAULT.confirm())
                        .get(60, TimeUnit.SECONDS);
                assertTrue(s.keysetPaging(info(s, "ks_parole"), "", "").join().isEmpty());
            }
        } finally {
            Locale.setDefault(before);
        }
    }

    /**
     * Le chiavi {@code uuid} di PostgreSQL e {@code uniqueidentifier} di SQL
     * Server: ordine e confronto {@code >} del motore restano d'accordo
     * (SQL Server ordina i {@code uniqueidentifier} per gruppi di byte, non
     * come il testo), nessuna riga persa o ripetuta.
     */
    @Test
    void unaChiaveUuidScorreSenzaBuchiNeRipetizioni() throws Exception {
        String type = switch (engine.id()) {
            case "postgresql" -> "uuid";
            case "sqlserver" -> "UNIQUEIDENTIFIER";
            default -> null;
        };
        assumeTrue(type != null, engine.id() + ": niente uuid da provare");
        String random = engine.id().equals("postgresql") ? "gen_random_uuid()" : "NEWID()";
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE \"ks_uuid\"");
            s.execute("CREATE TABLE \"ks_uuid\" (\"id\" " + type + " PRIMARY KEY, \"n\" INTEGER)",
                    ExecutionOptions.DEFAULT.confirm()).get(60, TimeUnit.SECONDS);
            s.execute("INSERT INTO \"ks_uuid\" (\"id\", \"n\") SELECT " + random + ", a.\"d\" + 10 * b.\"d\" "
                    + "+ 100 * c.\"d\" FROM \"ks_cifre\" a CROSS JOIN \"ks_cifre\" b CROSS JOIN \"ks_cifre\" c",
                    ExecutionOptions.DEFAULT.confirm()).get(60, TimeUnit.SECONDS);
            if (!s.isAutoCommit()) {
                s.commit().join();
            }
            // Tutte le 1.000 in una pagina: LiveEngine.rows ne dà solo la prima, di 200.
            var all = (ExecutionResult.Rows) s.execute("SELECT \"id\" FROM \"ks_uuid\" ORDER BY \"id\"",
                    new ExecutionOptions(500, 2000, false)).get(60, TimeUnit.SECONDS);
            assertFalse(all.hasMore());
            List<String> expected = all.rows().stream().map(r -> String.valueOf(r.getFirst())).toList();
            assertEquals(1000, expected.size());
            KeysetPaging paging = paging(s, "ks_uuid", "");
            for (int size : new int[] {1, 7, 200, 999, 1000}) {
                List<String> got = scanByKey(s, paging, size).rows().stream()
                        .map(r -> String.valueOf(r.getFirst())).toList();
                assertEquals(expected, got, type + ", pagine da " + size + ": righe perse, ripetute o fuori ordine");
            }
            LiveEngine.attempt(s, "DROP TABLE \"ks_uuid\"");
        }
    }

    private static void checkWords(DatabaseSession s, String table, String what) throws Exception {
        List<Object> expected = LiveEngine.rows(s, "SELECT \"nome\" FROM \"" + table + "\"").stream()
                .map(r -> r.getFirst()).sorted(java.util.Comparator.comparing(String::valueOf)).toList();
        assertTrue(expected.size() >= 30, what + ": parole inserite " + expected.size());
        if (!textKeys(s)) {
            // Resta il modo di prima, che dà tutte le parole.
            TableInfo info = info(s, table);
            assertTrue(s.keysetPaging(info, "", "").join().isEmpty(), what);
            List<Object> got = scanOldWay(s, s.plugin().dataQuery(table(table), "", "", OLD_LIMIT)).stream()
                    .map(r -> r.getFirst()).sorted(java.util.Comparator.comparing(String::valueOf)).toList();
            assertEquals(expected, got, what + ": modo di prima");
            return;
        }
        KeysetPaging paging = paging(s, table, "");
        for (int size : new int[] {1, 2, 3, 5, 200}) {
            Scan scan = scanByKey(s, paging, size);
            List<Object> got = scan.rows().stream().map(r -> r.getFirst()).toList();
            assertEquals(expected.size(), got.size(), what + ", pagine da " + size + ": " + got);
            assertEquals(expected, got.stream().sorted(java.util.Comparator.comparing(String::valueOf)).toList(),
                    what + ", pagine da " + size + ": righe perse o ripetute");
            if (size == 3) {
                System.out.println("MISURA keyset parole motore=" + label + " " + what + " ordine=" + got);
            }
        }
    }

    /**
     * Con un ordine scelto (dalle intestazioni o scritto: crescente,
     * discendente, su una colonna con NULL) le pagine per chiave non si
     * usano, e il modo di prima, con il limite del dialetto, dà tutte le
     * righe fino al limite una volta sola.
     */
    @Test
    void conUnOrdineSceltoSiRestaAlModoDiPrimaConTutteLeRighe() throws Exception {
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            TableInfo info = info(s, "ks_righe");
            String id = p.quoteIdentifier("id");
            String v = p.quoteIdentifier("v");
            for (String order : List.of(id + " DESC", v + ", " + id, v + " DESC, " + id + " DESC")) {
                assertTrue(KeysetPaging.of(p, info, "", order).isEmpty(), order);
                String sql = p.dataQuery(table("ks_righe"), "", order, OLD_LIMIT);
                List<List<Object>> rows = scanOldWay(s, sql);
                assertEquals(OLD_LIMIT, rows.size(), sql);
                assertEquals(OLD_LIMIT, rows.stream().map(LiveKeysetPagingTest::id).distinct().count(),
                        sql + ": righe ripetute");
                if (order.equals(id + " DESC")) {
                    for (int i = 0; i < rows.size(); i++) {
                        assertEquals(ROWS - i, id(rows.get(i)), sql);
                    }
                }
            }
            // Con un filtro che lascia meno righe del limite: tutte, NULL compresi.
            String order = v + " DESC, " + id;
            String sql = p.dataQuery(table("ks_righe"), "\"id\" <= 3000", order, OLD_LIMIT);
            var first = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).get(60, TimeUnit.SECONDS);
            int vi = column(first, "v");
            List<List<Object>> rows = scanOldWay(s, sql);
            assertEquals(3000, rows.size(), sql);
            assertEquals(300, rows.stream().filter(r -> r.get(vi) == null).count(), sql + ": righe con NULL");
            assertEquals(3000, rows.stream().map(LiveKeysetPagingTest::id).distinct().count(), sql);
        }
    }

    @Test
    void senzaChiaveSiRestaAlModoDiPrimaConTutteLeRighe() throws Exception {
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            TableInfo info = info(s, "ks_senza");
            assertTrue(info.primaryKey().isEmpty(), "ks_senza: chiave " + info.primaryKey());
            assertTrue(KeysetPaging.of(p, info, "", "").isEmpty());
            for (int count : new int[] {0, 199, 200, 201, OLD_LIMIT}) {
                String sql = p.dataQuery(table("ks_senza"), "\"id\" <= " + count, "", OLD_LIMIT);
                List<List<Object>> rows = scanOldWay(s, sql);
                assertEquals(count, rows.size(), sql);
                assertEquals(count, rows.stream().map(LiveKeysetPagingTest::id).distinct().count(), sql);
            }
        }
    }

    /** Una misura: viaggi, byte verso il client e tempo. */
    private record Sample(long trips, long bytes, double ms) {}

    private static double median(double[] values) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    private static void report(String mode, boolean autoCommit, int rtt, List<Sample> samples) {
        double[] ms = samples.stream().mapToDouble(Sample::ms).toArray();
        System.out.println(String.format(Locale.ROOT,
                "MISURA keyset prima-pagina motore=%s modo=%s autocommit=%s rtt=%d n=%d viaggi=%.0f byte=%.0f "
                        + "ms_p50=%.1f ms_min=%.1f ms_max=%.1f",
                label, mode, autoCommit, rtt, samples.size(),
                median(samples.stream().mapToDouble(Sample::trips).toArray()),
                median(samples.stream().mapToDouble(Sample::bytes).toArray()), median(ms),
                Arrays.stream(ms).min().orElse(0), Arrays.stream(ms).max().orElse(0)));
    }

    /**
     * «Applica → prima pagina» sulla tabella di 10.000 righe da circa 1 KB:
     * prima, la query della scheda Dati con {@code LIMIT 5000} e le opzioni
     * predefinite (500 righe per viaggio, pagine da 200); dopo, la prima
     * pagina per chiave. In locale (il proxy senza ritardo, per contare
     * viaggi e byte) e con 20 ms di andata e ritorno. I due modi si
     * alternano, dopo un giro di riscaldamento fuori dalla misura.
     */
    @Test
    void primaPaginaPrimaEDopoInLocaleEConLaLatenzaSimulata() throws Exception {
        assumeTrue(engine.networked(), "un motore in un file non ha rete");
        int rtt = Integer.parseInt(System.getenv().getOrDefault("DEER_CLIENT_TEST_FETCH_RTT", "20").strip());
        for (int delay : new int[] {0, rtt}) {
            try (var proxy = new CountingLatencyProxy(engine.host(), engine.port(), delay)) {
                for (boolean autoCommit : engine.hasManualCommit() ? new boolean[] {true, false}
                        : new boolean[] {true}) {
                    ConnectionProfile profile = engine.profile(autoCommit).withEndpoint("127.0.0.1", proxy.port());
                    try (DatabaseSession s = engine.open(profile)) {
                        DatabasePlugin p = s.plugin();
                        String old = p.dataQuery(table("ks_larga"), "", "", OLD_LIMIT);
                        KeysetPaging paging = paging(s, "ks_larga", "");
                        Function<Boolean, Sample> run = byKey -> {
                            var before = proxy.counters();
                            long start = System.nanoTime();
                            ExecutionResult.Rows page;
                            if (byKey) {
                                page = s.query(paging.first(PAGE), PAGE).join();
                            } else {
                                page = (ExecutionResult.Rows) s.execute(old, ExecutionOptions.DEFAULT).join();
                            }
                            double ms = (System.nanoTime() - start) / 1e6;
                            var diff = proxy.counters().minus(before);
                            assertEquals(PAGE, page.rows().size());
                            assertTrue(page.hasMore());
                            // Fuori dalla misura: il risultato a metà del modo di prima si chiude qui.
                            LiveEngine.rows(s, engine.quickQuery());
                            return new Sample(diff.trips(), diff.bytesDown(), ms);
                        };
                        List<Sample> before = new ArrayList<>();
                        List<Sample> after = new ArrayList<>();
                        run.apply(false);
                        run.apply(true);
                        for (int i = 0; i < RUNS; i++) {
                            boolean keyFirst = i % 2 == 1;
                            Sample a = run.apply(keyFirst);
                            Sample b = run.apply(!keyFirst);
                            (keyFirst ? after : before).add(a);
                            (keyFirst ? before : after).add(b);
                        }
                        report("limite-5000", autoCommit, delay, before);
                        report("chiave", autoCommit, delay, after);
                        if (!autoCommit) {
                            s.rollback().join();
                        }
                    }
                }
            }
        }
    }
}
