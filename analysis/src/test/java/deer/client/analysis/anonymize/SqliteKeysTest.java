package deer.client.analysis.anonymize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.TestDb;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** In SQLite il confronto di una chiave esterna usa le regole della colonna puntata. */
class SqliteKeysTest {
    private static final TableId CLIENTS = new TableId(null, null, "clienti");
    private static final TableId ORDERS = new TableId(null, null, "ordini");

    @TempDir
    Path dir;

    private void prepare(String... statements) throws Exception {
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("origine.db"));
                var st = db.createStatement()) {
            st.execute("PRAGMA foreign_keys=ON");
            for (String sql : statements) {
                st.execute(sql);
            }
            try (var errors = st.executeQuery("PRAGMA foreign_key_check")) {
                assertFalse(errors.next());
            }
        }
    }

    private Subset extract(TableId start, String filter, int limit) throws Exception {
        return extract(start, filter, limit, 1);
    }

    private Subset extract(TableId start, String filter, int limit, int depth) throws Exception {
        try (var source = TestDb.factory(dir).open(TestDb.profile(dir.resolve("origine.db")), null)) {
            var spec = new SubsetSpec(start, filter, 0, true, depth, limit, 0);
            var plan = SubsetPlan.build(KeySource.of(source, List.of()), spec);
            return new SubsetExtractor(source.plugin(), plan).extract(source).join();
        }
    }

    private Path write(Subset subset, boolean mask) throws Exception {
        Path target = dir.resolve(mask ? "anonima.db" : "copia.db");
        try (var dst = TestDb.factory(dir).open(TestDb.profile(target), null);
                var anonymizer = Anonymizer.withRandomSecret()) {
            var masks = MaskPlan.build(subset.plan(), (t, c) -> mask && c.equals("email"), Map.of());
            var copy = new AnonymizedCopy(subset, masks);
            copy.write(dst, copy.prepare(dst, null, null), anonymizer, ExecutionOptions.DEFAULT);
        }
        return target;
    }

    private void copy(Subset subset, boolean mask, int orders) throws Exception {
        Path target = write(subset, mask);
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + target);
                var st = db.createStatement();
                var rows = st.executeQuery("SELECT o.email, c.email FROM ordini o LEFT JOIN clienti c"
                        + " ON c.email=o.email COLLATE NOCASE ORDER BY o.id")) {
            for (int i = 0; i < orders; i++) {
                assertTrue(rows.next());
                if (mask) {
                    assertEquals(rows.getString(1), rows.getString(2));
                    assertFalse("Ada@test.it".equalsIgnoreCase(rows.getString(1)));
                } else {
                    assertEquals(i == 0 ? "ada@test.it" : "Ada@test.it", rows.getString(1));
                    assertEquals("Ada@test.it", rows.getString(2));
                }
            }
            assertFalse(rows.next());
        }
    }

    @Test
    void segueLaChiaveNocaseEMascheraAlloStessoModoLeDueGrafie() throws Exception {
        prepare("CREATE TABLE clienti(email TEXT COLLATE NOCASE PRIMARY KEY)",
                "CREATE TABLE ordini(id INTEGER PRIMARY KEY, email TEXT REFERENCES clienti(email))",
                "INSERT INTO clienti VALUES ('Ada@test.it'), ('Max@test.it')",
                "INSERT INTO ordini VALUES (1,'ada@test.it'), (2,'Ada@test.it'), (3,'Max@test.it'), (4,NULL)");
        Subset subset = extract(CLIENTS, "email='Ada@test.it'", 0);
        assertEquals(1, subset.rows(CLIENTS).size());
        assertEquals(2, subset.rows(ORDERS).size());
        assertEquals(1, extract(CLIENTS, "email='Ada@test.it'", 1).rows(ORDERS).size());
        copy(subset, true, 2);
        copy(subset, false, 2);
    }

    @Test
    void laMascheraConservaIlLegameAnchePartendoDallOrdine() throws Exception {
        prepare("CREATE TABLE clienti(email TEXT COLLATE NOCASE PRIMARY KEY)",
                "CREATE TABLE ordini(id INTEGER PRIMARY KEY, email TEXT REFERENCES clienti(email))",
                "INSERT INTO clienti VALUES ('Ada@test.it')",
                "INSERT INTO ordini VALUES (1,'ada@test.it')");
        Subset subset = extract(ORDERS, "id=1", 0);
        assertEquals(2, subset.total());
        copy(subset, true, 1);
    }

    @Test
    void laCollazioneDellaFigliaNonAllargaIlFiltro() throws Exception {
        prepare("CREATE TABLE clienti(email TEXT PRIMARY KEY)",
                "CREATE TABLE ordini(id INTEGER PRIMARY KEY, email TEXT COLLATE NOCASE REFERENCES clienti(email))",
                "INSERT INTO clienti VALUES ('Ada@test.it'), ('ada@test.it')",
                "INSERT INTO ordini VALUES (1,'ada@test.it'), (2,'Ada@test.it')");
        Subset subset = extract(CLIENTS, "email='Ada@test.it'", 0);
        assertEquals(2, subset.total());
        assertEquals("Ada@test.it", subset.rows(ORDERS).getFirst().get(1));
    }

    @Test
    void laMascheraConservaIlLegameQuandoLaChiaveEAncheUnRiferimento() throws Exception {
        prepare("CREATE TABLE clienti(email TEXT COLLATE NOCASE PRIMARY KEY)",
                "CREATE TABLE iscrizioni(email TEXT COLLATE NOCASE PRIMARY KEY REFERENCES clienti(email))",
                "CREATE TABLE notifiche(id INTEGER PRIMARY KEY, email TEXT REFERENCES iscrizioni(email))",
                "INSERT INTO clienti VALUES ('Ada@test.it')",
                "INSERT INTO iscrizioni VALUES ('ada@test.it')",
                "INSERT INTO notifiche VALUES (1,'ada@test.it'),(2,'ADA@test.it')");
        Subset subset = extract(CLIENTS, "", 0, 2);
        assertEquals(4, subset.total());
        Path target = write(subset, true);
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + target);
                var st = db.createStatement();
                var rows = st.executeQuery("SELECT count(*) FROM clienti c JOIN iscrizioni i ON c.email=i.email"
                        + " JOIN notifiche n ON i.email=n.email")) {
            assertTrue(rows.next());
            assertEquals(2, rows.getInt(1));
        }
    }

    @Test
    void nellaChiaveCompostaCiascunaColonnaConservaLaSuaRegola() throws Exception {
        prepare("CREATE TABLE clienti(sede TEXT, codice TEXT COLLATE NOCASE, PRIMARY KEY(sede,codice))",
                "CREATE TABLE ordini(id INTEGER PRIMARY KEY, sede TEXT, codice TEXT,"
                        + " FOREIGN KEY(sede,codice) REFERENCES clienti(sede,codice))",
                "INSERT INTO clienti VALUES ('A','Roma'),('a','Roma')",
                "INSERT INTO ordini VALUES (1,'A','ROMA'),(2,'a','roma'),(3,'A',NULL)");
        Subset subset = extract(CLIENTS, "sede='A'", 0);
        assertEquals(2, subset.total());
        assertEquals("ROMA", subset.rows(ORDERS).getFirst().get(2));
    }

    @Test
    void conMolteChiaviNonSiPerdeLUnicaScrittaDiversamente() throws Exception {
        prepare("CREATE TABLE clienti(email TEXT COLLATE NOCASE PRIMARY KEY)",
                "CREATE TABLE ordini(id INTEGER PRIMARY KEY, email TEXT REFERENCES clienti(email))",
                "CREATE INDEX ordini_email ON ordini(email)",
                "INSERT INTO clienti WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i+1 FROM n WHERE i<1199)"
                        + " SELECT 'U'||i FROM n",
                "INSERT INTO ordini(email) SELECT email FROM clienti");
        assertEquals(2_400, extract(CLIENTS, "", 0).total());
        // Un solo ordine scritto diversamente, legato all'ultimo cliente: non si perde.
        prepare("INSERT INTO ordini(email) VALUES ('u1199')");
        assertEquals(2_401, extract(CLIENTS, "", 0).total());
    }

    @Test
    void ilNumeroScrittoComeTestoSegueLaColonnaPuntata() throws Exception {
        prepare("CREATE TABLE clienti(codice INTEGER PRIMARY KEY, nome TEXT)",
                "CREATE TABLE ordini(id INTEGER PRIMARY KEY, codice TEXT REFERENCES clienti(codice))",
                "INSERT INTO clienti VALUES (7,'Ada'),(8,'Max')",
                "INSERT INTO ordini VALUES (1,'7'),(2,'07'),(3,'8')");
        assertEquals(2, extract(CLIENTS, "codice=7", 0).rows(ORDERS).size());
    }
}
