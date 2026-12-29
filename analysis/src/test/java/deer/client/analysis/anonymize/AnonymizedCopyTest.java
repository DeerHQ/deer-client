package deer.client.analysis.anonymize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.TestDb;
import deer.client.analysis.keys.VirtualKey;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AnonymizedCopyTest {
    private static final String[] FIRST = {"Marco", "Giulia", "Luca", "Sara", "Paolo", "Anna", "Matteo", "Chiara"};
    private static final String[] LAST = {"Bianchi", "Verdi", "Ferrari", "Russo", "Romano", "Colombo", "Ricci"};
    private static final String[] CITY = {"Milano", "Roma", "Torino"};
    /** Le colonne sensibili e la tabella dove stanno. */
    private static final Map<String, List<String>> SENSITIVE = Map.of(
            "clienti", List.of("nome", "cognome", "email", "telefono", "iban", "codice_fiscale", "data_nascita"),
            "contatti", List.of("email_cliente"));
    private static final BiPredicate<TableId, String> RULES = (t, c) -> SENSITIVE.getOrDefault(t.name(), List.of())
            .contains(c);
    private static final List<VirtualKey> VIRTUAL = List.of(new VirtualKey(null, "contatti",
            List.of("email_cliente"), null, "clienti", List.of("email")));

    @TempDir
    Path dir;

    /** Un database con dati personali (inventati), chiavi vere e una chiave virtuale sull'email. */
    private Path sample() throws Exception {
        Path db = dir.resolve("anagrafica.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE prodotti (id INTEGER PRIMARY KEY, nome_prodotto TEXT, prezzo REAL)");
            st.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT, cognome TEXT, email TEXT UNIQUE, "
                    + "telefono TEXT, iban TEXT, codice_fiscale TEXT, data_nascita TEXT, citta TEXT)");
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti(id), "
                    + "creato TEXT, totale REAL)");
            st.execute("CREATE TABLE righe (ordine_id INTEGER REFERENCES ordini(id), riga INTEGER, "
                    + "prodotto_id INTEGER REFERENCES prodotti(id), qta INTEGER, PRIMARY KEY (ordine_id, riga))");
            st.execute("CREATE TABLE referenze (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti(id), "
                    + "presentato_da INTEGER REFERENCES clienti(id))");
            st.execute("CREATE TABLE contatti (id INTEGER PRIMARY KEY, email_cliente TEXT, nota TEXT)");
            for (int i = 1; i <= 10; i++) {
                st.execute("INSERT INTO prodotti VALUES (" + i + ", 'Prodotto " + i + "', " + (i * 2.5) + ")");
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO clienti VALUES (?,?,?,?,?,?,?,?,?)")) {
                for (int i = 1; i <= 30; i++) {
                    String nome = FIRST[i % FIRST.length];
                    String cognome = LAST[i % LAST.length];
                    ps.setInt(1, i);
                    ps.setString(2, nome);
                    ps.setString(3, cognome);
                    ps.setString(4, nome.toLowerCase() + "." + cognome.toLowerCase() + i + "@posta.it");
                    ps.setString(5, String.format("+39 3%02d %07d", i, 1_000_000 + i * 7919));
                    ps.setString(6, String.format("IT%02dX05428%017d", 10 + i, 123_456L * i));
                    ps.setString(7, String.format("RSSMRA%02dA01F2%02dX", 60 + i, i));
                    ps.setString(8, String.format("19%02d-%02d-%02d", 50 + i, 1 + i % 12, 1 + i % 28));
                    ps.setString(9, CITY[i % CITY.length]);
                    ps.executeUpdate();
                }
            }
            for (int i = 1; i <= 90; i++) {
                st.execute("INSERT INTO ordini VALUES (" + i + ", " + (1 + i % 30) + ", '2026-0" + (1 + i % 9)
                        + "-10', " + (i * 3.25) + ")");
                st.execute("INSERT INTO righe VALUES (" + i + ", 1, " + (1 + i % 10) + ", 2)");
                st.execute("INSERT INTO righe VALUES (" + i + ", 2, " + (1 + (i + 3) % 10) + ", 1)");
            }
            for (int i = 1; i <= 30; i++) {
                // Presentato da un cliente di un'altra città: la tabella puntata porta righe fuori dal filtro.
                st.execute("INSERT INTO referenze VALUES (" + i + ", " + i + ", " + (1 + (i + 1) % 30) + ")");
                st.execute("INSERT INTO contatti VALUES (" + i + ", (SELECT email FROM clienti WHERE id = " + i
                        + "), 'chiamato')");
            }
        }
        return db;
    }

    private static Subset subset(DatabaseSession s, SubsetSpec spec) throws Exception {
        SubsetPlan plan = SubsetPlan.build(KeySource.of(s, VIRTUAL), spec);
        return new SubsetExtractor(s.plugin(), plan).extract(s).join();
    }

    private static byte[] hash(Path p) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p));
    }

    @Test
    void ilMotivoDiUnaLetturaNonRiuscitaArrivaSenzaGliInvolucriDelMotore() throws Exception {
        Path source = sample();
        try (DatabaseSession src = TestDb.factory(dir).open(TestDb.profile(source), null)) {
            SubsetSpec spec = new SubsetSpec(new TableId(null, null, "clienti"), "", 0, true, 2, 0, 3);
            SubsetExtractor x = new SubsetExtractor(src.plugin(), SubsetPlan.build(KeySource.of(src, VIRTUAL), spec));
            var failed = assertThrows(java.util.concurrent.CompletionException.class, () -> x.extract(src).join());
            assertTrue(failed.getCause() instanceof ExplainedDatabaseException, String.valueOf(failed.getCause()));
            assertEquals("Il sottoinsieme supera 3 righe: restringi il filtro o il limite delle righe figlie",
                    failed.getCause().getMessage());
        }
    }

    @Test
    void laDestinazioneCalcolaIlTotaleSenzaSpostareLaQuantita() throws Exception {
        Path source = dir.resolve("origine.db");
        Path target = dir.resolve("destinazione.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, prezzo INTEGER, totale INTEGER, "
                    + "qta INTEGER, nota TEXT)");
            st.execute("INSERT INTO ordini VALUES (1, 10, 99, 3, 'consegna')");
        }
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + target); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, prezzo INTEGER, "
                    + "totale INTEGER GENERATED ALWAYS AS (prezzo * qta), QTA INTEGER)");
        }
        var factory = TestDb.factory(dir);
        try (DatabaseSession src = factory.open(TestDb.profile(source), null);
                DatabaseSession dst = factory.open(TestDb.profile(target), null);
                Anonymizer anonymizer = Anonymizer.withRandomSecret()) {
            Subset subset = subset(src, new SubsetSpec(new TableId(null, null, "ordini"), "", 0, false, 0, 0, 0));
            AnonymizedCopy copy = new AnonymizedCopy(subset, MaskPlan.build(subset.plan(), RULES, Map.of()));
            var steps = copy.prepare(dst, null, null);
            var step = steps.getFirst();
            assertEquals(List.of("id", "prezzo", "qta"), step.columns());
            assertEquals(List.of("id", "prezzo", "QTA"), step.targetColumns());
            assertEquals(List.of("nota"), step.skipped());
            assertEquals(1, copy.write(dst, steps, anonymizer, ExecutionOptions.DEFAULT).total());
        }
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + target)) {
            assertEquals(List.of("1:10:3:30"), list(c, "SELECT id || ':' || prezzo || ':' || qta || ':' || totale "
                    + "FROM ordini"));
        }
    }

    /** La chiave, la chiave esterna corta e il riferimento virtuale devono ricevere lo stesso valore. */
    @Test
    void laChiaveEmailUsaLaLunghezzaPiuStrettaDiTuttoIlGruppo() throws Exception {
        Path source = dir.resolve("origine.db");
        Path target = dir.resolve("destinazione.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE clienti (email VARCHAR(128) PRIMARY KEY)");
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, email VARCHAR(16) REFERENCES clienti(email))");
            st.execute("CREATE TABLE contatti (id INTEGER PRIMARY KEY, email_cliente TEXT)");
            st.execute("INSERT INTO clienti VALUES ('ada@test.it'), ('ugo@test.it')");
            st.execute("INSERT INTO ordini VALUES (1,'ada@test.it'), (2,'ugo@test.it'), (3,'ada@test.it')");
            st.execute("INSERT INTO contatti VALUES (1,'ada@test.it'), (2,'ugo@test.it')");
        }
        var factory = TestDb.factory(dir);
        try (DatabaseSession src = factory.open(TestDb.profile(source), null);
                DatabaseSession dst = factory.open(TestDb.profile(target), null);
                Anonymizer anonymizer = Anonymizer.withRandomSecret()) {
            Subset subset = subset(src, new SubsetSpec(new TableId(null, null, "clienti"), "", 0, true, 1, 0, 0));
            MaskPlan masks = MaskPlan.build(subset.plan(), (t, c) -> c.startsWith("email"), Map.of());
            AnonymizedCopy copy = new AnonymizedCopy(subset, masks);
            var report = copy.write(dst, copy.prepare(dst, null, null), anonymizer, ExecutionOptions.DEFAULT);
            assertEquals(7, report.total());
        }
        try (Connection copy = DriverManager.getConnection("jdbc:sqlite:" + target)) {
            assertResolves(copy, "ordini", "email", "clienti", "email");
            assertResolves(copy, "contatti", "email_cliente", "clienti", "email");
            var emails = values(copy, "SELECT email FROM clienti");
            assertEquals(2, emails.size());
            assertTrue(emails.stream().allMatch(v -> v.length() <= 16));
            assertFalse(emails.contains("ada@test.it"));
            assertFalse(emails.contains("ugo@test.it"));
        }
    }

    @Test
    void laCopiaECoerenteESenzaValoriOriginaliNelleColonneSensibili() throws Exception {
        Path source = sample();
        byte[] before = hash(source);
        Path target = dir.resolve("copia.db");
        var factory = TestDb.factory(dir);
        try (DatabaseSession src = factory.open(TestDb.profile(source), null);
                DatabaseSession dst = factory.open(TestDb.profile(target), null);
                Anonymizer anonymizer = Anonymizer.withRandomSecret()) {
            Subset subset = subset(src, new SubsetSpec(new TableId(null, null, "clienti"), "citta = 'Milano'", 0,
                    true, 2, 0, 0));
            assertEquals(Set.of("clienti", "ordini", "righe", "prodotti", "referenze", "contatti"),
                    names(subset.rows().keySet()));
            // I clienti di Milano e quelli che li hanno presentati, di altre città.
            assertTrue(subset.rows(new TableId(null, null, "clienti")).size() > 10);
            MaskPlan masks = MaskPlan.build(subset.plan(), RULES, Map.of());
            assertTrue(masks.explicitClear().isEmpty());
            AnonymizedCopy copy = new AnonymizedCopy(subset, masks);
            var steps = copy.prepare(dst, null, null);
            assertTrue(steps.stream().allMatch(st -> st.create().startsWith("CREATE TABLE")));
            assertEquals("clienti", steps.stream().map(st -> st.source().name()).filter(n -> n.equals("clienti")
                    || n.equals("ordini")).findFirst().orElseThrow());
            var report = copy.write(dst, steps, anonymizer, ExecutionOptions.DEFAULT);
            assertEquals(subset.total(), report.total());
        }
        assertEquals(java.util.HexFormat.of().formatHex(before), java.util.HexFormat.of().formatHex(hash(source)),
                "l'origine non deve cambiare");
        try (Connection s = DriverManager.getConnection("jdbc:sqlite:" + source);
                Connection t = DriverManager.getConnection("jdbc:sqlite:" + target)) {
            for (var e : SENSITIVE.entrySet()) {
                for (String col : e.getValue()) {
                    Set<String> originals = values(s, "SELECT " + col + " FROM " + e.getKey());
                    List<String> copied = list(t, "SELECT " + col + " FROM " + e.getKey());
                    assertFalse(copied.isEmpty());
                    for (String v : copied) {
                        assertFalse(originals.contains(v), e.getKey() + "." + col + " ha un valore originale: " + v);
                    }
                }
            }
            // Tutte le chiavi esterne, anche quella virtuale sull'email mascherata, trovano la riga puntata.
            assertResolves(t, "ordini", "cliente_id", "clienti", "id");
            assertResolves(t, "righe", "ordine_id", "ordini", "id");
            assertResolves(t, "righe", "prodotto_id", "prodotti", "id");
            assertResolves(t, "referenze", "cliente_id", "clienti", "id");
            assertResolves(t, "referenze", "presentato_da", "clienti", "id");
            assertResolves(t, "contatti", "email_cliente", "clienti", "email");
            // Il formato resta.
            for (String email : list(t, "SELECT email FROM clienti")) {
                assertTrue(email.matches("[a-z]+\\.[a-z]+\\d+@example\\.(com|org|net)"), email);
            }
            for (String iban : list(t, "SELECT iban FROM clienti")) {
                assertTrue(iban.matches("IT\\d{2}[A-Z]\\d{22}"), iban);
                assertEquals(1, Anonymizer.mod97(iban.substring(4) + iban.substring(0, 4)), iban);
            }
            for (String phone : list(t, "SELECT telefono FROM clienti")) {
                assertTrue(phone.matches("\\+39 3\\d{2} \\d{7}"), phone);
            }
            for (String d : list(t, "SELECT data_nascita FROM clienti")) {
                assertTrue(d.matches("\\d{4}-\\d{2}-\\d{2}"), d);
            }
            for (String cf : list(t, "SELECT codice_fiscale FROM clienti")) {
                assertTrue(cf.matches("[A-Z]{6}\\d{2}[A-Z]\\d{2}[A-Z]\\d{3}[A-Z]"), cf);
            }
            // Le colonne non sensibili arrivano com'erano.
            assertEquals(values(s, "SELECT citta FROM clienti WHERE citta = 'Milano'"),
                    values(t, "SELECT citta FROM clienti WHERE citta = 'Milano'"));
        }
    }

    @Test
    void lePrimeRigheFiglieRispettanoIlLimiteELeTabellePuntateCiSonoSempre() throws Exception {
        Path source = sample();
        try (DatabaseSession src = TestDb.factory(dir).open(TestDb.profile(source), null)) {
            Subset subset = subset(src, new SubsetSpec(new TableId(null, null, "ordini"), "id <= 3", 0, true, 1, 4,
                    0));
            assertEquals(3, subset.rows(new TableId(null, null, "ordini")).size());
            // Due righe per ordine, ma il limite è 4.
            assertEquals(4, subset.rows(new TableId(null, null, "righe")).size());
            assertFalse(subset.rows(new TableId(null, null, "clienti")).isEmpty());
            assertFalse(subset.rows(new TableId(null, null, "prodotti")).isEmpty());
            Subset parentsOnly = subset(src, new SubsetSpec(new TableId(null, null, "ordini"), "id <= 3", 0, false,
                    0, 0, 0));
            assertFalse(names(parentsOnly.rows().keySet()).contains("righe"));
            assertEquals(3, parentsOnly.rows(new TableId(null, null, "clienti")).size());
        }
    }

    @Test
    void unaColonnaSensibileInChiaroSoloConLaSceltaEsplicita() throws Exception {
        Path source = sample();
        Path target = dir.resolve("chiaro.db");
        var factory = TestDb.factory(dir);
        try (DatabaseSession src = factory.open(TestDb.profile(source), null);
                DatabaseSession dst = factory.open(TestDb.profile(target), null);
                Anonymizer anonymizer = Anonymizer.withRandomSecret()) {
            Subset subset = subset(src, new SubsetSpec(new TableId(null, null, "clienti"), "id = 1", 0, false, 0, 0,
                    0));
            TableId clienti = new TableId(null, null, "clienti");
            MaskPlan masks = MaskPlan.build(subset.plan(), RULES, Map.of(new MaskPlan.ColumnId(clienti, "telefono"),
                    MaskStrategy.CLEAR));
            assertEquals(List.of("telefono"), masks.explicitClear().stream().map(d -> d.column().column()).toList());
            assertTrue(masks.decision(clienti, "email").masked());
            AnonymizedCopy copy = new AnonymizedCopy(subset, masks);
            copy.write(dst, copy.prepare(dst, null, null), anonymizer, ExecutionOptions.DEFAULT);
        }
        try (Connection s = DriverManager.getConnection("jdbc:sqlite:" + source);
                Connection t = DriverManager.getConnection("jdbc:sqlite:" + target)) {
            assertEquals(list(s, "SELECT telefono FROM clienti WHERE id = 1"), list(t, "SELECT telefono FROM clienti"));
            assertNotEquals(list(s, "SELECT email FROM clienti WHERE id = 1"), list(t, "SELECT email FROM clienti"));
        }
    }

    @Test
    void unaChiavePrimariaMascherataPortaConSeLeChiaviEsterneCheLaPuntano() throws Exception {
        Path source = sample();
        Path target = dir.resolve("chiavi.db");
        var factory = TestDb.factory(dir);
        TableId clienti = new TableId(null, null, "clienti");
        try (DatabaseSession src = factory.open(TestDb.profile(source), null);
                DatabaseSession dst = factory.open(TestDb.profile(target), null);
                Anonymizer anonymizer = Anonymizer.withRandomSecret()) {
            Subset subset = subset(src, new SubsetSpec(clienti, "citta = 'Roma'", 0, true, 1, 0, 0));
            MaskPlan masks = MaskPlan.build(subset.plan(), RULES, Map.of(new MaskPlan.ColumnId(clienti, "id"),
                    MaskStrategy.NUMBER));
            for (String[] c : new String[][] {{"ordini", "cliente_id"}, {"referenze", "cliente_id"},
                {"referenze", "presentato_da"}}) {
                MaskPlan.Decision d = masks.decision(new TableId(null, null, c[0]), c[1]);
                assertEquals(MaskStrategy.NUMBER, d.strategy(), c[0] + "." + c[1]);
                assertTrue(d.linked());
            }
            AnonymizedCopy copy = new AnonymizedCopy(subset, masks);
            copy.write(dst, copy.prepare(dst, null, null), anonymizer, ExecutionOptions.DEFAULT);
        }
        try (Connection s = DriverManager.getConnection("jdbc:sqlite:" + source);
                Connection t = DriverManager.getConnection("jdbc:sqlite:" + target)) {
            Set<String> ids = values(s, "SELECT id FROM clienti");
            for (String id : list(t, "SELECT id FROM clienti")) {
                assertFalse(ids.contains(id), "id originale: " + id);
            }
            assertResolves(t, "ordini", "cliente_id", "clienti", "id");
            assertResolves(t, "referenze", "cliente_id", "clienti", "id");
            assertResolves(t, "referenze", "presentato_da", "clienti", "id");
            assertEquals(list(t, "SELECT COUNT(DISTINCT id) FROM clienti"), list(t, "SELECT COUNT(*) FROM clienti"));
        }
    }

    @Test
    void unFiltroConPiuIstruzioniSiRifiuta() throws Exception {
        Path source = sample();
        try (DatabaseSession src = TestDb.factory(dir).open(TestDb.profile(source), null)) {
            SubsetPlan plan = SubsetPlan.build(KeySource.of(src, VIRTUAL), new SubsetSpec(new TableId(null, null,
                    "clienti"), "1 = 1; DELETE FROM clienti", 0, false, 0, 0, 0));
            assertThrows(DatabaseException.class, () -> new SubsetExtractor(src.plugin(), plan).checkFilter());
        }
        try (Connection s = DriverManager.getConnection("jdbc:sqlite:" + source)) {
            assertEquals(1, list(s, "SELECT COUNT(*) FROM clienti").size());
            assertEquals(List.of("30"), list(s, "SELECT COUNT(*) FROM clienti"));
        }
    }

    @Test
    void senzaChiaveSiCopianoAncheLeOccorrenzeUguali() throws Exception {
        Path source = dir.resolve("accessi.db");
        Path target = dir.resolve("copia.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE accessi (email TEXT, giorno TEXT)");
            st.execute("INSERT INTO accessi VALUES ('ada@test.it', '2026-01-02'), ('ada@test.it', '2026-01-03'), "
                    + "('ada@test.it', '2026-01-02')");
        }
        TableId events = new TableId(null, null, "accessi");
        var factory = TestDb.factory(dir);
        try (DatabaseSession src = factory.open(TestDb.profile(source), null);
                DatabaseSession dst = factory.open(TestDb.profile(target), null);
                Anonymizer anonymizer = Anonymizer.withRandomSecret()) {
            Subset subset = subset(src, new SubsetSpec(events, "", 0, false, 0, 0, 0));
            assertEquals(3, subset.rows(events).size());
            MaskPlan masks = MaskPlan.build(subset.plan(), (t, c) -> c.equals("email"), Map.of());
            AnonymizedCopy copy = new AnonymizedCopy(subset, masks);
            var steps = copy.prepare(dst, null, null);
            assertEquals(3, steps.getFirst().rows());
            assertEquals(3, copy.write(dst, steps, anonymizer, ExecutionOptions.DEFAULT).total());
            assertThrows(java.util.concurrent.CompletionException.class,
                    () -> subset(src, new SubsetSpec(events, "", 0, false, 0, 0, 2)));
        }
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + target)) {
            assertEquals(List.of("2", "1"), list(c, "SELECT COUNT(*) FROM accessi GROUP BY giorno ORDER BY giorno"));
            Set<String> emails = values(c, "SELECT email FROM accessi");
            assertEquals(1, emails.size());
            assertFalse(emails.contains("ada@test.it"));
        }
    }

    @Test
    void dueRelazioniNonMoltiplicanoLeRigheUgualiSenzaChiave() throws Exception {
        Path source = dir.resolve("passaggi.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE sedi (id INTEGER PRIMARY KEY)");
            st.execute("CREATE TABLE passaggi (partenza INTEGER REFERENCES sedi(id), "
                    + "arrivo INTEGER REFERENCES sedi(id))");
            st.execute("INSERT INTO sedi VALUES (1), (2)");
            st.execute("INSERT INTO passaggi VALUES (1, 2), (1, 2)");
        }
        try (DatabaseSession src = TestDb.factory(dir).open(TestDb.profile(source), null)) {
            Subset subset = subset(src, new SubsetSpec(new TableId(null, null, "sedi"), "", 0, true, 1, 0, 4));
            assertEquals(2, subset.rows(new TableId(null, null, "passaggi")).size());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void laCopiaMantieneLeRigheConChiavePrimariaNull(boolean composite) throws Exception {
        Path source = dir.resolve("origine.db");
        Path target = dir.resolve("copia.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + source); Statement st = c.createStatement()) {
            if (composite) {
                st.execute("CREATE TABLE lotti(sede INTEGER, codice TEXT, reparto TEXT, PRIMARY KEY (sede, codice))");
                st.execute("INSERT INTO lotti VALUES (1,NULL,'forno'),(1,NULL,'frutta'),(1,NULL,'frutta'),(1,'X','vino')");
            } else {
                st.execute("CREATE TABLE lotti(codice TEXT PRIMARY KEY, reparto TEXT)");
                st.execute("INSERT INTO lotti VALUES (NULL,'forno'),(NULL,'frutta'),('X','vino')");
            }
        }
        List<String> expected = composite ? List.of("forno", "frutta", "frutta", "vino")
                : List.of("forno", "frutta", "vino");
        TableId lotti = new TableId(null, null, "lotti");
        var factory = TestDb.factory(dir);
        try (DatabaseSession src = factory.open(TestDb.profile(source), null);
                DatabaseSession dst = factory.open(TestDb.profile(target), null);
                Anonymizer anonymizer = Anonymizer.withRandomSecret()) {
            Subset subset = subset(src, new SubsetSpec(lotti, "", 0, false, 0, 0, 0));
            assertEquals(expected.size(), subset.rows(lotti).size());
            AnonymizedCopy copy = new AnonymizedCopy(subset, MaskPlan.build(subset.plan(), RULES, Map.of()));
            var steps = copy.prepare(dst, null, null);
            assertEquals(expected.size(), steps.getFirst().rows());
            assertEquals(expected.size(), copy.write(dst, steps, anonymizer, ExecutionOptions.DEFAULT).total());
        }
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + target)) {
            assertEquals(expected, list(c, "SELECT reparto FROM lotti ORDER BY reparto"));
        }
    }

    @Test
    void ilTettoDelleRigheFermaUnSottoinsiemeTroppoGrande() throws Exception {
        Path source = sample();
        try (DatabaseSession src = TestDb.factory(dir).open(TestDb.profile(source), null)) {
            var ex = assertThrows(java.util.concurrent.CompletionException.class, () -> subset(src, new SubsetSpec(
                    new TableId(null, null, "clienti"), "", 0, true, 2, 0, 50)));
            assertTrue(String.valueOf(ex.getCause().getMessage()).contains("50"));
        }
    }

    private static Set<String> names(Set<TableId> ids) {
        Set<String> out = new HashSet<>();
        ids.forEach(t -> out.add(t.name()));
        return out;
    }

    private static void assertResolves(Connection c, String child, String col, String parent, String refCol)
            throws Exception {
        List<String> missing = list(c, "SELECT " + col + " FROM " + child + " WHERE " + col + " IS NOT NULL AND "
                + col + " NOT IN (SELECT " + refCol + " FROM " + parent + ")");
        assertTrue(missing.isEmpty(), child + "." + col + " senza riga puntata: " + missing);
        assertFalse(list(c, "SELECT " + col + " FROM " + child).isEmpty());
    }

    private static Set<String> values(Connection c, String sql) throws Exception {
        return new HashSet<>(list(c, sql));
    }

    private static List<String> list(Connection c, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }
}
