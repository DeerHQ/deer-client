package deer.client.app.cli;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.composite.CompositeStore;
import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.composite.RunHistory;
import deer.client.analysis.composite.RunRecord;
import deer.client.analysis.quality.QualityHistory;
import deer.client.analysis.quality.QualityRule;
import deer.client.analysis.quality.QualityRuleSet;
import deer.client.analysis.quality.QualityRun;
import deer.client.analysis.quality.QualitySettings;
import deer.client.app.tools.SavedTasks;
import deer.client.connections.ConnectionStore;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.platform.AppDirectories;
import deer.client.platform.common.SessionCredentialStore;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CliTest {
    @TempDir
    Path dir;
    private AppDirectories dirs;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private static ConnectionProfile sqlite(String id, String name, Path db, Environment env, boolean readOnly) {
        return new ConnectionProfile(id, name, "sqlite", "", 0, db.toString(), "", "", Map.of(), env, "", readOnly,
                true, false, ConnectionOptions.DEFAULTS);
    }

    @BeforeEach
    void prepara() throws Exception {
        dirs = new AppDirectories(dir.resolve("config"), dir.resolve("data"), dir.resolve("cache"),
                dir.resolve("logs"), false);
        Path db = dir.resolve("negozio.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT, citta TEXT)");
            st.execute("INSERT INTO clienti (nome, citta) VALUES ('Ada', 'Londra'), ('Grace', 'New York')");
        }
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(sqlite("dev", "Negozio", db, Environment.DEV, false));
        store.save(sqlite("prod", "Negozio PROD", db, Environment.PROD, false));
        store.save(sqlite("ro", "Negozio sola lettura", db, Environment.DEV, true));
    }

    private int cli(String... args) {
        out.reset();
        err.reset();
        return new Cli(() -> new CliContext(dirs, new SessionCredentialStore(), null),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8))
                .run(List.of(args));
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    private long count(String where) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("negozio.db"));
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM clienti WHERE " + where)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Test
    void gliArgomentiSiLeggonoESiControllano() throws Exception {
        assertEquals(new CliArgs.RunTask("Notte", Optional.empty(), true), CliArgs.parse(List.of("--cli", "run",
                "--task", "Notte", "--yes-i-know")));
        assertEquals(new CliArgs.RunTask("Notte", Optional.of(CliArgs.TaskType.COMPOSITE), false),
                CliArgs.parse(List.of("run", "--task", "Notte", "--type", "composite")));
        assertThrows(CliArgs.UsageException.class, () -> CliArgs.parse(List.of("run", "--task", "a", "--type", "b")));
        assertThrows(CliArgs.UsageException.class, () -> CliArgs.parse(List.of("run", "--quality", "a", "--type",
                "saved")));
        CliArgs.RunScript r = (CliArgs.RunScript) CliArgs.parse(List.of("run", "--connection", "Negozio",
                "--script", "a.sql", "--export", "out.csv"));
        assertEquals(Path.of("out.csv"), r.export().orElseThrow());
        assertFalse(r.yesIKnow());
        assertEquals(new CliArgs.ListItems(CliArgs.What.TASKS), CliArgs.parse(List.of("list", "tasks")));
        assertInstanceOf(CliArgs.Help.class, CliArgs.parse(List.of()));
        assertThrows(CliArgs.UsageException.class, () -> CliArgs.parse(List.of("run", "--task")));
        assertThrows(CliArgs.UsageException.class, () -> CliArgs.parse(List.of("run", "--task", "a", "--script", "b")));
        assertThrows(CliArgs.UsageException.class, () -> CliArgs.parse(List.of("run", "--connection", "a")));
        assertThrows(CliArgs.UsageException.class, () -> CliArgs.parse(List.of("run", "--task", "a", "--task", "b")));
        assertEquals(new CliArgs.RunQuality("Negozio"), CliArgs.parse(List.of("run", "--quality", "Negozio")));
        assertThrows(CliArgs.UsageException.class, () -> CliArgs.parse(List.of("run", "--quality", "a", "--task",
                "b")));
        assertThrows(CliArgs.UsageException.class, () -> CliArgs.parse(List.of("run", "--quality", "a",
                "--yes-i-know")));
        assertThrows(CliArgs.UsageException.class, () -> CliArgs.parse(List.of("list", "tutto")));
        assertThrows(CliArgs.UsageException.class, () -> CliArgs.parse(List.of("cancella")));
        assertEquals(Cli.USAGE, cli("run", "--boh"));
        assertTrue(err().contains("Opzione sconosciuta"));
        assertEquals(Cli.OK, cli("help"));
    }

    @Test
    void unaCopiaSalvataConUnaConnessioneRimossaRestituisceQuattro() throws Exception {
        Path removed = dir.resolve("rimossa.db");
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(sqlite("rimossa", "Filiale", removed, Environment.DEV, false));
        var tables = List.of(new SavedTasks.TableRef(null, null, "clienti"));
        SavedTasks tasks = new SavedTasks(dirs.config());
        tasks.save(new SavedTasks.Task("Invia", SavedTasks.Kind.COPY, "dev", tables, "", "", "rimossa",
                "", "", true, 500));
        tasks.save(new SavedTasks.Task("Ricevi", SavedTasks.Kind.COPY, "rimossa", tables, "", "", "dev",
                "", "", true, 500));
        store.delete("rimossa");

        for (String name : List.of("Invia", "Ricevi")) {
            assertEquals(Cli.MISSING, cli("run", "--task", name), err());
            assertTrue(err().contains("rimossa"), err());
        }
        assertFalse(Files.exists(removed));
    }

    @Test
    void elencaLeConnessioniELeAttivita() throws Exception {
        new SavedTasks(dirs.config()).save(new SavedTasks.Task("Export clienti", SavedTasks.Kind.EXPORT, "dev",
                List.of(new SavedTasks.TableRef(null, null, "clienti")), "CSV", dir.resolve("export").toString(), "",
                "", "", false, 0));
        new CompositeStore(dirs.config()).save(new CompositeTask("Notte", List.of(CompositeTask.Step.waitFor(0))));
        assertEquals(Cli.OK, cli("list", "connections"));
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("Negozio\tsqlite\tDEV"), text);
        assertTrue(text.contains("Negozio sola lettura\tsqlite\tDEV\tsola lettura"), text);
        assertEquals(Cli.OK, cli("list", "tasks"));
        text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("Export clienti\texport") && text.contains("Notte\tcomposta (1 passo)"), text);
    }

    /** Con due «Mare» lo script non sceglie da solo in quale scrivere. */
    @Test
    void unNomeDiPiuConnessioniFermaLoScriptEConLIdSiSceglie() throws Exception {
        Path other = Files.copy(dir.resolve("negozio.db"), dir.resolve("altro.db"));
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(sqlite("uno", "Mare", other, Environment.DEV, false));
        store.save(sqlite("due", "Mare", dir.resolve("negozio.db"), Environment.DEV, false));
        Path script = Files.writeString(dir.resolve("cambia.sql"), "UPDATE clienti SET citta = 'Napoli' WHERE id = 1;");

        for (String name : List.of("Mare", "MARE")) {
            assertEquals(Cli.USAGE, cli("run", "--connection", name, "--script", script.toString()), err());
            assertTrue(err().contains("uno\tMare\tDEV\t" + other) && err().contains("due\tMare\tDEV\t"), err());
        }
        assertEquals(0, count("citta = 'Napoli'"));

        assertEquals(Cli.OK, cli("list", "connections"));
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("Mare\tsqlite\tDEV\tid uno\t" + other), text);
        assertTrue(text.lines().anyMatch("Negozio\tsqlite\tDEV"::equals), text);

        assertEquals(Cli.OK, cli("run", "--connection", "due", "--script", script.toString()), err());
        assertEquals(1, count("citta = 'Napoli'"));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + other); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT citta FROM clienti WHERE id = 1")) {
            assertEquals("Londra", rs.getString(1));
        }
    }

    /** Un indirizzo scritto nel campo del database può avere una password: non si mostra. */
    @Test
    void lElencoDelleOmonimeNonMostraISegretiDegliIndirizzi() throws Exception {
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(sqlite("a", "Lago", Path.of("x.db;chiave=SEGRETO"), Environment.DEV, false));
        store.save(sqlite("b", "Lago", Path.of("y.db"), Environment.DEV, false));
        assertEquals(Cli.OK, cli("list", "connections"));
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("id a\tx.db") && !text.contains("SEGRETO"), text);
    }

    private String esportaSql(String query) throws Exception {
        return esportaSql("Negozio", query);
    }

    private String esportaSql(String connection, String query) throws Exception {
        Path script = Files.writeString(dir.resolve("prova.sql"), query);
        Path file = dir.resolve("righe.sql");
        assertEquals(Cli.OK, cli("run", "--connection", connection, "--script", script.toString(), "--export",
                file.toString()), err());
        return Files.readString(file).replace("\uFEFF", "");
    }

    /** Il database rifiuta un valore per una colonna calcolata: il file non si ricaricherebbe. */
    @Test
    void gliInsertEsportatiNonScrivonoLeColonneCalcolate() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("negozio.db"));
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE cifre (id INTEGER PRIMARY KEY, qta INTEGER, doppio INTEGER "
                    + "GENERATED ALWAYS AS (qta * 2) STORED)");
            st.execute("INSERT INTO cifre (id, qta) VALUES (41, 5)");
        }
        assertEquals("INSERT INTO \"risultato\" (\"id\", \"qta\") VALUES (41, 5);\n",
                esportaSql("SELECT * FROM cifre;"));
        // Con un altro nome va in un'altra colonna: resta.
        assertEquals("INSERT INTO \"risultato\" (\"id\", \"totale\") VALUES (41, 10);\n",
                esportaSql("SELECT id, doppio AS totale FROM cifre;"));
        // Creata dallo script e non ancora vista da altre connessioni.
        assertEquals("INSERT INTO \"risultato\" (\"n\") VALUES (3);\n",
                esportaSql("CREATE TABLE nuova (n INTEGER, q INTEGER GENERATED ALWAYS AS (n * n) STORED);"
                        + "INSERT INTO nuova (n) VALUES (3); SELECT * FROM nuova;"));
        // Da più tabelle non si sa: le colonne ci sono tutte e il file lo dice.
        String joined = esportaSql("SELECT c.id, c.doppio FROM cifre c JOIN clienti k ON k.id = 1;");
        assertEquals("-- " + deer.client.app.I18n.t("grid.sql.computedUnknown")
                + "\nINSERT INTO \"risultato\" (\"id\", \"doppio\") VALUES (41, 10);\n", joined);
    }

    /** Una chiave che assegna sempre il database si ricarica con il suo numero, se l'istruzione lo chiede. */
    @Test
    void gliInsertEsportatiTengonoIlNumeroDelleChiaviIdentity() throws Exception {
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(new ConnectionProfile("h2", "Magazzino", "h2", "", 0, dir.resolve("magazzino").toString(), "", "",
                Map.of(), Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS));
        String crea = "CREATE TABLE pezzi (id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY, nome VARCHAR(9));"
                + "INSERT INTO pezzi (nome) VALUES ('via'), ('vite'); DELETE FROM pezzi WHERE id = 1;";
        String righe = "INSERT INTO \"risultato\" (\"ID\", \"NOME\") OVERRIDING SYSTEM VALUE VALUES (2, 'vite');\n";
        assertEquals(righe, esportaSql("Magazzino", crea + "SELECT * FROM pezzi;"));
        assertEquals(righe, esportaSql("Magazzino", "DELETE FROM pezzi WHERE id = 2; "
                + righe.replace("\"risultato\"", "pezzi") + "SELECT * FROM pezzi;"));
        // Con un altro nome va in un'altra colonna; senza la chiave non serve niente.
        assertEquals("INSERT INTO \"risultato\" (\"CODICE\") VALUES (2);\n",
                esportaSql("Magazzino", "SELECT id AS codice FROM pezzi;"));
        assertEquals("INSERT INTO \"risultato\" (\"NOME\") VALUES ('vite');\n",
                esportaSql("Magazzino", "SELECT nome FROM pezzi;"));
    }

    @Test
    void leRegoleDiQualitaSiEseguonoAncheInProduzioneEUnaViolazioneDaUno() throws Exception {
        QualitySettings settings = new QualitySettings(dirs.config());
        // Le regole stanno in una cartella condivisa, come quella di un progetto in Git.
        settings.setFolder(dir.resolve("progetto/qualita"));
        settings.store().save(QualityRuleSet.of("Clienti", "prod", List.of(
                QualityRule.notNull("citta", "clienti", "citta"), QualityRule.unique("nome", "clienti", "nome"))));
        assertTrue(Files.exists(dir.resolve("progetto/qualita/clienti.quality.json")));
        assertEquals(Cli.OK, cli("list", "tasks"));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("Clienti\tqualità (2 regole)"));
        assertEquals(Cli.OK, cli("run", "--quality", "Clienti"), err());
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("negozio.db"));
                Statement st = c.createStatement()) {
            st.execute("INSERT INTO clienti (nome, citta) VALUES ('Ada', NULL)");
        }
        assertEquals(Cli.FAILED, cli("run", "--quality", "Clienti"), err());
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("VIOLATED\tclienti.citta non è mai nullo\t1 valore nullo"), text);
        assertTrue(text.contains("VIOLATED\tclienti.nome non ha duplicati\t1 valore ripetuto"), text);
        List<QualityRun> runs = new QualityHistory(dirs.data()).all();
        assertEquals(2, runs.size());
        assertEquals(QualityRun.Status.VIOLATED, runs.getFirst().status());
        assertEquals("cli", runs.getFirst().trigger());
        assertEquals(QualityRun.Status.OK, runs.getLast().status());
        // Le regole non hanno scritto niente.
        assertEquals(3, count("1 = 1"));
        assertEquals(Cli.MISSING, cli("run", "--quality", "Non c'è"));
        settings.store().save(QualityRuleSet.of("Sola", "prod", List.of(QualityRule.notNull("nome", "clienti", "nome"))));
        cli("list", "tasks");
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("Sola\tqualità (1 regola)"));
        assertEquals(Cli.OK, cli("run", "--quality", "Sola"), err());
        assertTrue(err().contains("«Sola», 1 regola"), err());
        settings.store().save(QualityRuleSet.of("Orfane", "sparita", List.of(
                QualityRule.notNull("citta", "clienti", "citta"))));
        assertEquals(Cli.MISSING, cli("run", "--quality", "Orfane"));
        assertTrue(err().contains("Connessione non trovata"), err());
    }

    @Test
    void unoScriptSuSqliteEsportaLUltimaQuery() throws Exception {
        Path script = dir.resolve("report.sql");
        Files.writeString(script, "INSERT INTO clienti (nome, citta) VALUES ('Alan', 'Manchester');\n"
                + "SELECT nome, citta FROM clienti ORDER BY id;\n");
        Path csv = dir.resolve("uscita/clienti.csv");
        assertEquals(Cli.OK, cli("run", "--connection", "Negozio", "--script", script.toString(), "--export",
                csv.toString()), err());
        List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        assertEquals(4, lines.size(), lines.toString());
        assertTrue(lines.getFirst().contains("nome"));
        assertTrue(lines.getLast().contains("Alan"));
        assertEquals(1, count("nome = 'Alan'"));
        assertTrue(err().contains("Esportate 3 righe"), err());
    }

    @Test
    void unExportFallitoLasciaIlFileDiPrima() throws Exception {
        Path script = dir.resolve("export.sql");
        for (String name : List.of("valori.csv", "valori.json", "valori.xlsx")) {
            Path file = dir.resolve(name);
            Files.writeString(script, "SELECT id, nome FROM clienti ORDER BY id;");
            assertEquals(Cli.OK, export(script, file), err());
            byte[] good = Files.readAllBytes(file);
            assertTrue(good.length > 0);
            Files.writeString(script, "SELECT id, nome FROM tabella_assente ORDER BY id;");
            assertEquals(Cli.FAILED, export(script, file), err());
            assertArrayEquals(good, Files.readAllBytes(file), name);
        }
        // Errore a metà scrittura: una cella più lunga del limite di Excel, dopo righe già scritte.
        Path xlsx = dir.resolve("valori.xlsx");
        byte[] good = Files.readAllBytes(xlsx);
        Files.writeString(script, "SELECT nome FROM clienti UNION ALL SELECT hex(zeroblob(20000));");
        assertEquals(Cli.FAILED, export(script, xlsx), err());
        assertArrayEquals(good, Files.readAllBytes(xlsx));
        // Senza un file di prima non resta niente.
        assertEquals(Cli.FAILED, export(script, dir.resolve("mai.xlsx")), err());
        assertFalse(Files.exists(dir.resolve("mai.xlsx")));
        try (var files = Files.list(dir)) {
            assertEquals(List.of(), files.filter(f -> f.toString().endsWith(".part")).toList());
        }
    }

    @Test
    void unExportVuotoSostituisceIlFileDiPrima() throws Exception {
        Path script = dir.resolve("export.sql");
        Path csv = Files.writeString(dir.resolve("valori.csv"), "righe di ieri\n");
        Files.writeString(script, "SELECT id, nome FROM clienti WHERE id < 0;");
        assertEquals(Cli.OK, export(script, csv), err());
        List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        assertEquals(1, lines.size(), lines.toString());
        assertTrue(lines.getFirst().contains("nome"), lines.toString());
    }

    /** Chi legge solo il codice d'uscita userebbe il file di un'altra volta. */
    @Test
    void unExportSenzaIstruzioniNonERiuscito() throws Exception {
        Path script = dir.resolve("export.sql");
        Path csv = Files.writeString(dir.resolve("valori.csv"), "righe di ieri\n");
        for (String empty : List.of("", " \n\t\n", "-- SELECT 42 AS x", "/* SELECT 42 */;", ";;")) {
            Files.writeString(script, empty);
            assertEquals(Cli.FAILED, export(script, csv), empty);
            assertTrue(err().contains("Nessuna istruzione dello script restituisce righe da esportare"), err());
            assertEquals("righe di ieri\n", Files.readString(csv), empty);
            assertEquals(Cli.FAILED, export(script, dir.resolve("mai.json")), empty);
            assertFalse(Files.exists(dir.resolve("mai.json")), empty);
            assertEquals(Cli.OK, cli("run", "--connection", "Negozio", "--script", script.toString()), empty);
        }
    }

    @Test
    void unPassoDiExportFallitoLasciaIlFileDiPrima() throws Exception {
        Path csv = dir.resolve("valori.csv");
        CompositeStore store = new CompositeStore(dirs.config());
        store.save(new CompositeTask("Buona", List.of(
                CompositeTask.Step.queryExport("dev", "SELECT id, nome FROM clienti", csv.toString(), false))));
        store.save(new CompositeTask("Rotta", List.of(
                CompositeTask.Step.queryExport("dev", "SELECT id FROM tabella_assente", csv.toString(), false))));
        assertEquals(Cli.OK, cli("run", "--task", "Buona"), err());
        byte[] good = Files.readAllBytes(csv);
        assertEquals(Cli.FAILED, cli("run", "--task", "Rotta"), err());
        assertArrayEquals(good, Files.readAllBytes(csv));
    }

    @Test
    void unaCompostaConEstensioneSconosciutaConservaIlFile() throws Exception {
        byte[] previous = "contenuto precedente".getBytes(StandardCharsets.UTF_8);
        Path file = Files.write(dir.resolve("report.pdf"), previous);
        new CompositeStore(dirs.config()).save(new CompositeTask("Report", List.of(
                CompositeTask.Step.queryExport("dev", "SELECT 1 AS id, 'Caffè' AS nome", file.toString(), false))));

        assertEquals(Cli.FAILED, cli("run", "--task", "Report"), err());
        assertTrue(err().contains("«report.pdf»: l'estensione non è un formato dell'export"), err());
        assertArrayEquals(previous, Files.readAllBytes(file));
    }

    private int export(Path script, Path file) {
        return cli("run", "--connection", "Negozio", "--script", script.toString(), "--export", file.toString());
    }

    @Test
    void inProduzioneSiScriveSoloConYesIKnow() throws Exception {
        Path script = dir.resolve("modifica.sql");
        Files.writeString(script, "UPDATE clienti SET citta = 'Parigi' WHERE id = 1;");
        assertEquals(Cli.REFUSED, cli("run", "--connection", "Negozio PROD", "--script", script.toString()));
        assertTrue(err().contains("--yes-i-know"), err());
        assertEquals(0, count("citta = 'Parigi'"));
        assertEquals(Cli.OK, cli("run", "--connection", "Negozio PROD", "--script", script.toString(),
                "--yes-i-know"), err());
        assertEquals(1, count("citta = 'Parigi'"));
        // Una lettura in produzione non ha bisogno di conferme.
        Files.writeString(script, "SELECT * FROM clienti");
        assertEquals(Cli.OK, cli("run", "--connection", "Negozio PROD", "--script", script.toString()), err());
    }

    @Test
    void leIstruzioniDistruttiveVoglionoYesIKnowAncheInSviluppo() throws Exception {
        Path script = dir.resolve("svuota.sql");
        Files.writeString(script, "DELETE FROM clienti;");
        assertEquals(Cli.REFUSED, cli("run", "--connection", "Negozio", "--script", script.toString()));
        assertEquals(2, count("1 = 1"));
    }

    @Test
    void unaConnessioneInSolaLetturaNonSiModificaMai() throws Exception {
        Path script = dir.resolve("modifica.sql");
        Files.writeString(script, "UPDATE clienti SET citta = 'Roma' WHERE id = 2;");
        assertEquals(Cli.REFUSED, cli("run", "--connection", "Negozio sola lettura", "--script", script.toString(),
                "--yes-i-know"));
        assertTrue(err().contains("sola lettura"), err());
        assertEquals(0, count("citta = 'Roma'"));
    }

    @Test
    void unoScriptCheFallisceDaUnoEAnnullaLeModifiche() throws Exception {
        manual();
        Path script = dir.resolve("rotto.sql");
        Files.writeString(script, "INSERT INTO clienti (nome) VALUES ('Linus');\nINSERT INTO manca VALUES (1);");
        assertEquals(Cli.FAILED, cli("run", "--connection", "Manuale", "--script", script.toString()), err());
        assertTrue(err().contains("errore") && err().contains("le modifiche sono state annullate"), err());
        assertEquals(0, count("nome = 'Linus'"));
    }

    @Test
    void unParametroSenzaValoreNonCancellaLaCitta() throws Exception {
        Path script = Files.writeString(dir.resolve("aggiorna.sql"), "UPDATE clienti SET citta=:citta WHERE id=1;");
        assertEquals(Cli.FAILED, cli("run", "--connection", "Negozio", "--script", script.toString()), err());
        assertTrue(err().contains("Manca il valore del parametro «:citta»"), err());
        assertEquals(1, count("id = 1 AND citta = 'Londra'"));
    }

    @Test
    void unErroreDopoUnaConfermaNonDiceCheETuttoAnnullato() throws Exception {
        manual();
        Path script = dir.resolve("rotto.sql");
        // Auto-commit: la prima istruzione è già salvata.
        Files.writeString(script, "INSERT INTO clienti (nome) VALUES ('Linus');\nSELECT * FROM tabella_assente;");
        assertEquals(Cli.FAILED, cli("run", "--connection", "Negozio", "--script", script.toString()));
        assertTrue(err().contains("potrebbero essere già state salvate") && !err().contains("annullate"), err());
        assertEquals(1, count("nome = 'Linus'"));
        // Commit manuale con un COMMIT nello script.
        Files.writeString(script, "INSERT INTO clienti (nome) VALUES ('Barbara');\nCOMMIT;\n"
                + "SELECT * FROM tabella_assente;");
        assertEquals(Cli.FAILED, cli("run", "--connection", "Manuale", "--script", script.toString()));
        assertTrue(err().contains("potrebbero essere già state salvate") && !err().contains("annullate"), err());
        assertEquals(1, count("nome = 'Barbara'"));
        // Senza modifiche non si parla di modifiche.
        Files.writeString(script, "SELECT * FROM tabella_assente;");
        assertEquals(Cli.FAILED, cli("run", "--connection", "Manuale", "--script", script.toString()));
        assertFalse(err().contains("modifiche"), err());
    }

    @Test
    void conExportLoScriptSiEsegueTuttoENellOrdine() throws Exception {
        manual();
        Path script = dir.resolve("prova.sql");
        Path csv = dir.resolve("prova.csv");
        Files.writeString(script, "UPDATE clienti SET citta = 'Oslo' WHERE id = 1;\n"
                + "SELECT citta FROM clienti WHERE id = 1;\nROLLBACK;");
        assertEquals(Cli.OK, cli("run", "--connection", "Manuale", "--script", script.toString(), "--export",
                csv.toString()), err());
        assertTrue(Files.readString(csv).contains("Oslo"));
        assertEquals(0, count("citta = 'Oslo'"));
        assertTrue(err().contains("[3/3] ok"), err());

        Files.writeString(script, "SELECT citta FROM clienti WHERE id = 1;\n"
                + "UPDATE clienti SET citta = 'Oslo' WHERE id = 1;");
        assertEquals(Cli.OK, cli("run", "--connection", "Manuale", "--script", script.toString(), "--export",
                csv.toString()), err());
        assertTrue(Files.readString(csv).contains("Londra"));
        assertEquals(1, count("citta = 'Oslo'"));
    }

    @Test
    void unErroreDopoLaQueryEsportataAnnullaTuttoELasciaIlFile() throws Exception {
        manual();
        Path script = dir.resolve("prova.sql");
        Path csv = Files.writeString(dir.resolve("prova.csv"), "righe di ieri");
        Files.writeString(script, "UPDATE clienti SET citta = 'Oslo' WHERE id = 1;\n"
                + "SELECT citta FROM clienti WHERE id = 1;\nUPDATE tabella_assente SET x = 1 WHERE id = 1;");
        assertEquals(Cli.FAILED, cli("run", "--connection", "Manuale", "--script", script.toString(), "--export",
                csv.toString()));
        assertTrue(err().contains("le modifiche sono state annullate") && !err().contains("Esportat"), err());
        assertEquals("righe di ieri", Files.readString(csv));
        assertEquals(0, count("citta = 'Oslo'"));
    }

    @Test
    void unExportCheNonSiPuoFareSiRifiutaPrimaDiScrivere() throws Exception {
        Path script = dir.resolve("prova.sql");
        Path csv = dir.resolve("prova.csv");
        // In auto-commit l'export confermerebbe la transazione aperta a mano.
        Files.writeString(script, "BEGIN;\nUPDATE clienti SET citta = 'Oslo' WHERE id = 1;\n"
                + "SELECT citta FROM clienti WHERE id = 1;\nROLLBACK;");
        assertEquals(Cli.REFUSED, cli("run", "--connection", "Negozio", "--script", script.toString(), "--export",
                csv.toString()));
        assertTrue(err().contains("BEGIN"), err());
        Files.writeString(script, "UPDATE clienti SET citta = 'Oslo' WHERE id = 1;\n"
                + "SELECT citta FROM clienti FOR UPDATE;");
        assertEquals(Cli.FAILED, cli("run", "--connection", "Negozio", "--script", script.toString(), "--export",
                csv.toString()));
        assertEquals(0, count("citta = 'Oslo'"));
        assertFalse(Files.exists(csv));
    }

    @Test
    void unPassoDiCopiaSuUnaConnessioneManualeSiConferma() throws Exception {
        manual();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("altro.db"));
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT, citta TEXT)");
            st.execute("INSERT INTO clienti VALUES (77, 'Margaret', 'Boston')");
        }
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(sqlite("altro", "Altro", dir.resolve("altro.db"), Environment.DEV, false));
        new SavedTasks(dirs.config()).save(new SavedTasks.Task("Copia", SavedTasks.Kind.COPY, "altro",
                List.of(new SavedTasks.TableRef(null, null, "clienti")), "CSV", "", "manuale", "", "", false, 0));
        assertEquals(Cli.OK, cli("run", "--task", "Copia"), err());
        assertEquals(1, count("nome = 'Margaret'"));
    }

    /** La cartella portatile si copia: la riga di comando scrive nella copia, non nell'originale. */
    @Test
    void laCartellaPortatileCopiataUsaIlSuoDatabase() throws Exception {
        for (String root : List.of("A", "B")) {
            Files.createDirectories(dir.resolve(root).resolve("data/esempi"));
            Files.copy(dir.resolve("negozio.db"), dir.resolve(root).resolve("data/esempi/negozio.db"));
        }
        Path a = dir.resolve("A");
        Path b = dir.resolve("B");
        new ConnectionStore(portable(a)).save(sqlite("esempio", "Esempio", a.resolve("data/esempi/negozio.db"),
                Environment.DEV, false));
        Files.createDirectories(b.resolve("config"));
        Files.copy(a.resolve("config/connections.json"), b.resolve("config/connections.json"));
        dirs = portable(b);
        Path script = dir.resolve("modifica.sql");
        Files.writeString(script, "UPDATE clienti SET nome = 'Copia' WHERE id = 1;");
        assertEquals(Cli.OK, cli("run", "--connection", "Esempio", "--script", script.toString()), err());
        assertEquals("Ada", firstName(a));
        assertEquals("Copia", firstName(b));
    }

    private static AppDirectories portable(Path root) {
        return new AppDirectories(root.resolve("config"), root.resolve("data"), root.resolve("cache"),
                root.resolve("logs"), true);
    }

    private static String firstName(Path root) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("data/esempi/negozio.db"));
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT nome FROM clienti WHERE id = 1")) {
            rs.next();
            return rs.getString(1);
        }
    }

    /** Una connessione allo stesso database con il commit manuale. */
    private void manual() throws Exception {
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(new ConnectionProfile("manuale", "Manuale", "sqlite", "", 0, dir.resolve("negozio.db").toString(),
                "", "", Map.of(), Environment.DEV, "", false, false, false, ConnectionOptions.DEFAULTS));
    }

    @Test
    void unaCopiaRifiutataNonApreLaDestinazioneERestituisceTre() throws Exception {
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        SavedTasks tasks = new SavedTasks(dirs.config());
        for (Environment env : List.of(Environment.DEV, Environment.UAT, Environment.PROD)) {
            String id = "copia-" + env;
            Path file = dir.resolve(id + ".db");
            store.save(sqlite(id, id, file, env, env == Environment.DEV));
            tasks.save(new SavedTasks.Task(id, SavedTasks.Kind.COPY, "dev",
                    List.of(new SavedTasks.TableRef(null, null, "clienti")), "", "", id, "", "", true, 500));

            assertEquals(Cli.REFUSED, cli("run", "--task", id), err());
            assertFalse(Files.exists(file), id);
        }
    }

    @Test
    void attivitaSalvateEComposteSiEseguonoESiRegistrano() throws Exception {
        Path folder = dir.resolve("export");
        new SavedTasks(dirs.config()).save(new SavedTasks.Task("Export clienti", SavedTasks.Kind.EXPORT, "dev",
                List.of(new SavedTasks.TableRef(null, null, "clienti")), "CSV", folder.toString(), "", "", "", false,
                0));
        assertEquals(Cli.OK, cli("run", "--task", "Export clienti"), err());
        assertTrue(Files.exists(folder.resolve("clienti.csv")));
        Path script = dir.resolve("passo.sql");
        Files.writeString(script, "INSERT INTO clienti (nome) VALUES ('Katherine');");
        new CompositeStore(dirs.config()).save(new CompositeTask("Notte", List.of(
                CompositeTask.Step.script("dev", script.toString(), false),
                CompositeTask.Step.queryExport("dev", "SELECT nome FROM clienti", dir.resolve("nomi.json").toString(),
                        false),
                CompositeTask.Step.script("dev", dir.resolve("manca.sql").toString(), true),
                CompositeTask.Step.export("Export clienti", false))));
        assertEquals(Cli.FAILED, cli("run", "--task", "Notte"), err());
        assertEquals(1, count("nome = 'Katherine'"));
        assertTrue(Files.readString(dir.resolve("nomi.json")).contains("Katherine"));
        List<RunRecord> runs = new RunHistory(dirs.data()).all();
        assertEquals(2, runs.size());
        assertEquals(List.of(RunRecord.Status.OK, RunRecord.Status.OK, RunRecord.Status.FAILED_CONTINUED,
                RunRecord.Status.OK), runs.getFirst().steps().stream().map(RunRecord.StepRun::status).toList());
        assertEquals("cli", runs.getFirst().trigger());
        assertEquals(Cli.MISSING, cli("run", "--task", "Nessuna"));
        assertEquals(Cli.MISSING, cli("run", "--connection", "Nessuna", "--script", script.toString()));
        assertEquals(Cli.MISSING, cli("run", "--connection", "Negozio", "--script", dir.resolve("x.sql").toString()));
    }

    @Test
    void unExportSalvatoConCartellaRelativaNonSovrascriveFile() throws Exception {
        Path unexpected = Files.createTempDirectory(Path.of("").toAbsolutePath(), "export-relativo-");
        Path csv = unexpected.resolve("clienti.csv");
        try {
            Files.writeString(csv, "precedente");
            new SavedTasks(dirs.config()).save(new SavedTasks.Task("Relativo", SavedTasks.Kind.EXPORT, "dev",
                    List.of(new SavedTasks.TableRef(null, null, "clienti")), "CSV",
                    unexpected.getFileName().toString(), "", "", "", false, 0));

            int code = cli("run", "--task", "Relativo");
            assertEquals("precedente", Files.readString(csv));
            assertEquals(Cli.FAILED, code, err());
            assertTrue(err().contains(deer.client.app.I18n.t("tasks.relativeFolder", "Relativo")), err());
        } finally {
            Files.deleteIfExists(csv);
            Files.deleteIfExists(unexpected);
        }
    }

    @Test
    void unaCompostaConUnaCopiaEliminataRestituisceQuattroEFermaIlPassoSuccessivo() throws Exception {
        ConnectionStore store = new ConnectionStore(dirs.config());
        store.load();
        store.save(sqlite("filiale", "Filiale", dir.resolve("filiale.db"), Environment.DEV, false));
        SavedTasks tasks = new SavedTasks(dirs.config());
        var copy = new SavedTasks.Task("Copia clienti", SavedTasks.Kind.COPY, "dev",
                List.of(new SavedTasks.TableRef(null, null, "clienti")), "", "", "filiale", "", "", true, 500);
        tasks.save(copy);
        Path script = Files.writeString(dir.resolve("dopo.sql"), "INSERT INTO clienti (nome) VALUES ('Dopo');");
        new CompositeStore(dirs.config()).save(new CompositeTask("Rapporto", List.of(
                CompositeTask.Step.transfer(copy.name(), false),
                CompositeTask.Step.script("dev", script.toString(), false))));
        assertEquals(Cli.OK, cli("run", "--task", "Rapporto"), err());
        assertEquals(1, count("nome = 'Dopo'"));

        assertTrue(tasks.delete(copy));
        assertEquals(Cli.MISSING, cli("run", "--task", copy.name()), err());
        assertEquals(Cli.MISSING, cli("run", "--task", "Rapporto"), err());
        assertTrue(err().contains(deer.client.app.I18n.t("task.savedNotFound", copy.name())), err());
        assertEquals(1, count("nome = 'Dopo'"));
    }

    @Test
    void unaCopiaCheRichiamaUnExportEsistenteRestituisceUno() throws Exception {
        var export = new SavedTasks.Task("CSV", SavedTasks.Kind.EXPORT, "dev",
                List.of(new SavedTasks.TableRef(null, null, "clienti")), "CSV", dir.resolve("export").toString(),
                "", "", "", false, 0);
        new SavedTasks(dirs.config()).save(export);
        new CompositeStore(dirs.config()).save(new CompositeTask("Invia", List.of(
                CompositeTask.Step.transfer(export.name(), false))));

        assertEquals(Cli.FAILED, cli("run", "--task", "Invia"), err());
        assertTrue(err().contains(deer.client.app.I18n.t("task.notCopy", export.name())), err());
        assertFalse(Files.exists(dir.resolve("export")));
    }

    /** Un export e una composta omonimi: il job di uno non esegue l'altra. */
    @Test
    void conLoStessoNomeSiEsegueSoloLAttivitaDelTipoChiesto() throws Exception {
        Path folder = dir.resolve("uscita");
        new SavedTasks(dirs.config()).save(new SavedTasks.Task("Città Nord", SavedTasks.Kind.EXPORT, "dev",
                List.of(new SavedTasks.TableRef(null, null, "clienti")), "CSV", folder.toString(), "", "", "", false, 0));
        Path script = Files.writeString(dir.resolve("aggiungi.sql"),
                "INSERT INTO clienti (nome, citta) VALUES ('Bruno', 'Bari');");
        new CompositeStore(dirs.config()).save(new CompositeTask("Città Nord",
                List.of(CompositeTask.Step.script("dev", script.toString(), false))));

        assertEquals(Cli.USAGE, cli("run", "--task", "Città Nord"), err());
        assertTrue(err().contains("--type saved"), err());
        assertFalse(Files.exists(folder));
        assertEquals(0, count("nome = 'Bruno'"));

        assertEquals(Cli.OK, cli("run", "--task", "Città Nord", "--type", "saved"), err());
        assertTrue(Files.readString(folder.resolve("clienti.csv")).contains("Ada"));
        assertEquals(0, count("nome = 'Bruno'"));

        assertEquals(Cli.OK, cli("run", "--task", "Città Nord", "--type", "composite"), err());
        assertEquals(1, count("nome = 'Bruno'"));
        assertEquals(Cli.MISSING, cli("run", "--task", "Notte", "--type", "saved"), err());
    }
}
