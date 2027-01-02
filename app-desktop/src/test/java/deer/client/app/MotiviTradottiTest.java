package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.anonymize.AnonymizeProblem;
import deer.client.analysis.composite.CompositeStore;
import deer.client.analysis.composite.CompositeProblem;
import deer.client.analysis.dashboard.DashboardProblem;
import deer.client.analysis.dashboard.DashboardStore;
import deer.client.analysis.dashboard.DashboardTemplates;
import deer.client.analysis.growth.GrowthProblem;
import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyProblem;
import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.ModelCheck;
import deer.client.analysis.model.ModelFile;
import deer.client.analysis.model.ModelProblem;
import deer.client.analysis.osjob.OsJobProblem;
import deer.client.analysis.osjob.OsJobs;
import deer.client.analysis.quality.QualityProblem;
import deer.client.analysis.quality.QualityRule;
import deer.client.analysis.quality.QualityRuleSet;
import deer.client.analysis.quality.QualityStore;
import deer.client.analysis.schedule.CronExpression;
import deer.client.analysis.schedule.CronField;
import deer.client.analysis.schedule.Schedule;
import deer.client.analysis.schedule.ScheduleProblem;
import deer.client.analysis.schedule.ScheduleStore;
import deer.client.app.automation.AutomationTexts;
import deer.client.app.grid.ArrayText;
import deer.client.app.notebook.NotebookFile;
import deer.client.app.notebook.NotebookVariables;
import deer.client.app.tools.ProjectFile;
import deer.client.connections.importers.DataGripFormat;
import deer.client.connections.importers.DbeaverFormat;
import deer.client.connections.importers.ImportFormats;
import deer.client.connections.importers.ImportProblem;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Explained;
import deer.client.core.Explanation;
import deer.client.core.FileProblem;
import deer.client.core.PolicyProblem;
import deer.client.core.ProcessProblem;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.DbProblem;
import deer.client.db.DbText;
import deer.client.db.jobs.JobObjectText;
import deer.client.db.jobs.JobText;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.ObjectFolder;
import deer.client.db.SqlFunctionText;
import deer.client.db.TableLimit;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.ImportedConnection;
import deer.client.db.LogicalType;
import deer.client.db.nosql.JsonDocumentFiles;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.EngineProblem;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.NetworkProblem;
import deer.client.engine.PluginRegistry;
import deer.client.engine.plugins.PluginProblem;
import deer.client.platform.PlatformProblem;
import deer.client.simulation.SimulationProblem;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.ParamValue;
import deer.client.sqltools.SqlParameters;
import deer.client.sqltools.SqlProblem;
import deer.client.transfer.ImportType;
import deer.client.transfer.PastedTable;
import deer.client.transfer.TransferProblem;
import deer.client.transfer.mock.GeneratorKind;
import deer.client.transfer.mock.GeneratorSpec;
import deer.client.transfer.mock.MockColumn;
import deer.client.transfer.mock.MockDataGenerator;
import deer.client.transfer.mock.MockProblem;
import deer.client.transfer.mock.RegexGenerator;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Gli errori di pianificazioni, cron, regole, file e importazioni, di modelli, chiavi virtuali,
 * parametri SQL e finestre dell'app: i moduli danno il motivo come
 * dato e l'applicazione lo dice nella lingua dell'interfaccia. Il messaggio dell'eccezione resta in
 * italiano, per la riga di comando. Le password dei file di prova sono finte.
 */
class MotiviTradottiTest {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d}");

    @TempDir
    Path dir;

    @AfterEach
    void ripristina() {
        I18n.init("it");
    }

    /** Tutti i motivi dei moduli. Quelli interni al loro modulo si leggono per nome. */
    private static List<Explanation.Code> codes() throws ClassNotFoundException {
        List<Explanation.Code> out = new ArrayList<>();
        for (Class<?> c : List.of(FileProblem.class, CronField.class, ScheduleProblem.class, QualityProblem.class,
                OsJobProblem.class, CompositeProblem.class, DashboardProblem.class, ImportProblem.class,
                DbProblem.class, TransferProblem.class, MockProblem.class, EngineProblem.class, JobObjectText.class, NetworkProblem.class,
                PluginProblem.class,
                AnonymizeProblem.class, VirtualKeyProblem.class, GrowthProblem.class, ModelProblem.class,
                SqlProblem.class,
                Class.forName("deer.client.driver.postgresql.PgImportProblem"),
                Class.forName("deer.client.driver.oracle.TnsProblem"),
                Class.forName("deer.client.driver.sqlserver.SqlServerPlanProblem"),
                Class.forName("deer.client.driver.sqlserver.SqlServerImportProblem"),
                Class.forName("deer.client.db.DdlNote"),
                Class.forName("deer.client.driver.sqlite.SqliteNote"),
                Class.forName("deer.client.driver.duckdb.DuckDbNote"),
                Class.forName("deer.client.driver.clickhouse.ClickHouseNote"),
                Class.forName("deer.client.driver.trino.TrinoNote"),
                Class.forName("deer.client.driver.oracle.OracleNote"),
                Class.forName("deer.client.driver.mysql.MySqlNote"),
                Class.forName("deer.client.engine.ScriptNote"),
                Class.forName("deer.client.transfer.migration.MigrationNote"),
                Class.forName("deer.client.analysis.graph.JoinNote"),
                Class.forName("deer.client.analysis.model.ModelNote"),
                Class.forName("deer.client.analysis.impact.ImpactNote"),
                DbText.class, JobText.class, TableLimit.class, SqlFunctionText.class,
                Class.forName("deer.client.driver.postgresql.PgText"),
                Class.forName("deer.client.driver.mysql.MySqlText"),
                Class.forName("deer.client.driver.oracle.OracleText"),
                Class.forName("deer.client.driver.sqlserver.SqlServerText"),
                Class.forName("deer.client.driver.sqlite.SqliteText"),
                Class.forName("deer.client.driver.duckdb.DuckDbText"),
                Class.forName("deer.client.driver.h2.H2Text"),
                ProcessProblem.class, PolicyProblem.class,
                PlatformProblem.class, Class.forName("deer.client.history.HistoryFault"),
                Class.forName("deer.client.connections.ConnectionProblem"),
                Class.forName("deer.client.connections.SignInProblem"),
                Class.forName("deer.client.drivers.DriverProblem"), Class.forName("deer.client.updater.UpdateProblem"),
                Class.forName("deer.client.ai.AiProblem"),
                SimulationProblem.class, Class.forName("deer.client.driver.mongodb.MongoProblem"),
                Class.forName("deer.client.driver.redis.RedisProblem"),
                Class.forName("deer.client.driver.duckdb.DuckDbProblem"),
                Class.forName("deer.client.driver.generic.GenericProblem"),
                Class.forName("deer.client.driver.h2.H2Problem"),
                Class.forName("deer.client.driver.oracle.OracleProblem"),
                Class.forName("deer.client.driver.postgresql.PgProblem"), deer.client.db.admin.InstanceText.class,
                deer.client.db.admin.ToolText.class,
                Class.forName("deer.client.driver.oracle.OracleInstanceText"),
                Class.forName("deer.client.driver.oracle.OracleCatalogText"),
                Class.forName("deer.client.db.admin.WorkText"),
                Class.forName("deer.client.driver.oracle.OracleNetworkText"),
                Class.forName("deer.client.driver.oracle.OracleEditionText"),
                Class.forName("deer.client.driver.oracle.OracleRedefText"),
                Class.forName("deer.client.driver.oracle.OracleRestoreText"),
                Class.forName("deer.client.driver.sqlserver.SqlServerInstanceText"))) {
            for (Object constant : c.getEnumConstants()) {
                out.add((Explanation.Code) constant);
            }
        }
        return out;
    }

    private static Properties bundle(String lang) throws IOException {
        String name = lang.equals("it") ? "messages.properties" : "messages_" + lang + ".properties";
        Properties p = new Properties();
        try (InputStream in = MotiviTradottiTest.class.getResourceAsStream("/deer/client/app/" + name)) {
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p;
    }

    private static List<String> placeholders(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) {
            out.add(m.group());
        }
        out.sort(null);
        return out;
    }

    /** L'interfaccia sa scrivere anche il singolare; il testo del modulo è quello al plurale. */
    private static String plural(String text) {
        return I18n.FORMS.matcher(text).replaceAll("$3");
    }

    @Test
    void ogniMotivoHaIlSuoTestoNelleSeiLingueConGliStessiSegnaposto() throws Exception {
        Set<String> expected = new TreeSet<>();
        for (Explanation.Code code : codes()) {
            expected.add("reason." + code.group() + "." + code.name());
        }
        for (String lang : I18n.LANGUAGES) {
            Properties texts = bundle(lang);
            Set<String> found = new TreeSet<>(texts.stringPropertyNames().stream()
                    .filter(k -> k.startsWith("reason.")).toList());
            assertEquals(expected, found, lang);
            for (Explanation.Code code : codes()) {
                String text = plural(texts.getProperty("reason." + code.group() + "." + code.name()));
                assertEquals(placeholders(code.italian()), placeholders(text), lang + " " + code.name());
                if (lang.equals("it")) {
                    assertEquals(code.italian(), text, "l'italiano dell'interfaccia, al plurale, è quello del modulo");
                }
            }
        }
    }

    /** Il messaggio italiano dell'errore e quello mostrato nella lingua scelta. */
    private static List<String> said(String lang, Runnable action) {
        I18n.init(lang);
        RuntimeException e = assertThrows(RuntimeException.class, action::run);
        assertTrue(e instanceof Explained, e.toString());
        return List.of(e.getMessage(), Fx.message(e));
    }

    @Test
    void gliErroriDiCronEPianificazioniSeguonoLaLinguaEIlMessaggioRestaItaliano() {
        assertEquals(List.of("Il campo minuto va da 0 a 59, non 99", "The «minute» field goes from 0 to 59, not 99"),
                said("en", () -> CronExpression.parse("99 * * * *")));
        assertEquals(List.of("Campo giorno della settimana con una voce vuota: 1,",
                "Leerer Eintrag im Feld „Wochentag“: 1,"), said("de", () -> CronExpression.parse("0 0 * * 1,")));
        assertEquals(List.of("Scegli almeno un giorno della settimana",
                "Choisissez au moins un jour de la semaine"), said("fr",
                        () -> Schedule.weekly(List.of(), java.time.LocalTime.NOON)));
        assertEquals("L'intervallo va da 1 minuto a una settimana, non 20000",
                said("it", () -> Schedule.everyMinutes(20_000)).get(1), "senza separatore delle migliaia");
    }

    @Test
    void iControlliRifiutanoGliStessiCasi() {
        for (String cron : List.of("", "@mai", "1 2 3", "60 * * * *", "* 24 * * *", "* * 0 * *", "* * * 13 *",
                "* * * * 8", "5-1 * * * *", "a * * * *", "*/0 * * * *")) {
            assertFalse(CronExpression.isValid(cron), cron);
        }
        for (String cron : List.of("@daily", "0 2 * * 1-5", "*/15 8-18 * JAN,FEB MON")) {
            assertTrue(CronExpression.isValid(cron), cron);
        }
    }

    @Test
    void gliErroriDelleRegoleEDeiJobSeguonoLaLingua() {
        assertEquals(List.of("Il massimo non è un numero: tanto", "El máximo no es un número: tanto"),
                said("es", () -> QualityRule.range("r1", "t", "c", "", "tanto")));
        assertEquals("Informe a tabela", said("pt", () -> QualityRule.notNull("r1", " ", "c")).get(1));
        OsJobs.JobSpec spec = new OsJobs.JobSpec("a", "a", List.of("deer-client"),
                Schedule.cron("0 0 1 1 1"), null);
        assertTrue(said("en", () -> OsJobs.generate(OsJobs.Os.WINDOWS, spec, dir, dir)).get(1)
                .startsWith("On Windows a cron expression"));
    }

    private static String shown(String lang, org.junit.jupiter.api.function.Executable read) {
        I18n.init(lang);
        return AutomationTexts.fileError(assertThrows(IOException.class, read));
    }

    @Test
    void gliErroriDeiFileSeguonoLaLinguaConIlNomeDelFile() throws IOException {
        Files.writeString(dir.resolve("schedules.json"), """
                {"format": 1, "jobs": [{"id": "a", "target": "COMPOSITE", "targetName": "x",
                  "schedule": {"kind": "CRON", "cron": "99 * * * *"}}]}
                """);
        assertEquals("schedules.json: The «minute» field goes from 0 to 59, not 99",
                shown("en", () -> new ScheduleStore(dir).all()));
        Files.writeString(dir.resolve("composite-tasks.json"), "{\"format\": 99, \"tasks\": []}");
        assertEquals("composite-tasks.json a été écrit par une version plus récente de Deer Client",
                shown("fr", () -> new CompositeStore(dir).all()));

        Path rules = Files.writeString(dir.resolve("r.quality.json"), """
                {"format": 1, "name": "n", "connectionId": "c",
                 "rules": [{"id": "r1", "kind": "NOT_NULL", "table": "t"}]}
                """);
        assertEquals("r.quality.json: Geben Sie die Spalte ein", shown("de", () -> QualityStore.read(rules)));
        Files.writeString(rules, "non è JSON");
        assertEquals("r.quality.json: not a readable rules file", shown("en", () -> QualityStore.read(rules)));
        Files.writeString(rules, "null");
        assertEquals("r.quality.json: the file is empty", shown("en", () -> QualityStore.read(rules)));
        Path newer = Files.writeString(dir.resolve("n.quality.json"),
                "{\"format\": 99, \"name\": \"n\", \"connectionId\": \"c\"}");
        assertEquals("n.quality.json lo escribió una versión más reciente de Deer Client",
                shown("es", () -> QualityStore.read(newer)));
        assertEquals("El conjunto de reglas no tiene nombre", said("es",
                () -> QualityRuleSet.of("", "c", List.of())).get(1));

        Path dashboard = Files.writeString(dir.resolve("d.json"), "{\"name\": \"x\", \"format\": 99}");
        assertEquals("The dashboard was written by a newer version of Deer Client",
                shown("en", () -> DashboardStore.read(dashboard)));
        Files.writeString(dashboard, "non è JSON");
        assertTrue(shown("pt", () -> DashboardStore.read(dashboard))
                .startsWith("O arquivo não é um painel do Deer Client: "));
    }

    private static Map<String, ConnectionFileFormat> formats() {
        Map<String, ConnectionFileFormat> out = new LinkedHashMap<>();
        ImportFormats.all(PluginRegistry.load().all()).forEach(f -> out.put(f.id(), f));
        return out;
    }

    @Test
    void erroriENoteDeiCinqueFormatiSeguonoLaLingua() throws IOException {
        Map<String, ConnectionFileFormat> formats = formats();
        Map<String, String> broken = Map.of("pgpass", "a:b\n", "pgadmin", "{}", "dbeaver", "{}",
                "jetbrains", "<project/>", "tnsnames", "ciao");
        Map<String, String> english = Map.of(
                "pgpass", "No valid entry in the PostgreSQL password file: Line 1 skipped: five fields",
                "pgadmin", "The file does not have the «Servers» object",
                "dbeaver", "Not a DBeaver data-sources.json file",
                "jetbrains", "Not a dataSources.xml file",
                "tnsnames", "No valid entry in the tnsnames.ora. Entry at line 1 skipped: «=» is missing.");
        for (var e : broken.entrySet()) {
            String text = shown("en", () -> formats.get(e.getKey()).parse(e.getValue()));
            assertTrue(text.startsWith(english.get(e.getKey())), e.getKey() + ": " + text);
        }

        Map<String, String> good = Map.of(
                "pgpass", "h:5432:d:u:finta\nrotta\n",
                "pgadmin", "{\"Servers\": {\"1\": {\"Name\": \"a\", \"Host\": \"h\"}}}",
                "dbeaver", "{\"connections\": {\"a\": {\"configuration\": {\"host\": \"h\"}}}}",
                "jetbrains", "<p><data-source name=\"a\"><jdbc-url>jdbc:x://h/d</jdbc-url></data-source></p>",
                "tnsnames", "A, B = (DESCRIPTION = (ADDRESS = (PROTOCOL = TCPS)(HOST = h)(PORT = 1))"
                        + "(CONNECT_DATA = (SID = X)))");
        Map<String, String> note = Map.of(
                "pgpass", "Ligne 2 ignorée",
                "pgadmin", "pgAdmin n'exporte pas les mots de passe",
                "dbeaver", "Mot de passe non importé : DBeaver",
                "jetbrains", "Mot de passe non importé : l'IDE",
                "tnsnames", "Autres noms de la même entrée : B.");
        I18n.init("fr");
        for (var e : good.entrySet()) {
            List<ImportedConnection> list = formats.get(e.getKey()).parse(e.getValue());
            String text = ExplanationTexts.text(list.getFirst().notes().getFirst());
            assertTrue(text.startsWith(note.get(e.getKey())), e.getKey() + ": " + text);
        }
    }

    @Test
    void nessunMessaggioDiImportazioneRipeteUnaPassword() throws IOException {
        Map<String, ConnectionFileFormat> formats = formats();
        String secret = "segretissima";
        // Un & scritto così com'è in un URL: il parser XML nominerebbe il pezzo di password che lo segue.
        String xml = "<p><data-source name=\"a\"><jdbc-url>jdbc:x://h/d?password=a&" + secret
                + ";</jdbc-url></data-source></p>";
        // Un file di password aperto con il formato di un altro, o con i campi spostati.
        String pgpass = "h:5432:d:u:" + secret + "\n";
        String withEquals = "h:5432:d:u:" + secret + "=x\n";
        String shifted = "u:" + secret + ":h:5432:d\n";
        // Con una password numerica il campo spostato nella porta è un numero fuori intervallo.
        String number = "987654321";
        String shiftedNumber = "u:" + number + ":h:5432:d\n";
        List<String> messages = new ArrayList<>();
        messages.add(shown("it", () -> formats.get(DataGripFormat.ID).parse(xml)));
        messages.add(shown("it", () -> formats.get("tnsnames").parse(pgpass)));
        messages.add(shown("it", () -> formats.get("tnsnames").parse(withEquals)));
        messages.add(shown("it", () -> formats.get("tnsnames").parse(secret)));
        messages.add(shown("it", () -> formats.get("pgpass").parse(shifted)));
        messages.add(shown("it", () -> formats.get(DbeaverFormat.ID).parse("{\"password\": " + secret)));
        messages.add(shown("it", () -> formats.get("pgadmin").parse("{\"Password\": " + secret)));
        messages.add(shown("it", () -> formats.get("pgpass").parse(shiftedNumber)));
        for (String message : messages) {
            assertFalse(message.contains(secret), message);
            assertFalse(message.contains(number), message);
        }
        assertTrue(messages.getFirst().startsWith("Non è un file XML leggibile: errore alla riga 1"),
                messages.getFirst());
        assertTrue(shown("en", () -> formats.get(DataGripFormat.ID).parse("<!DOCTYPE p><p/>"))
                .startsWith("The XML file declares a DOCTYPE"));
    }

    /** L'errore di un'azione nella lingua scelta, come lo mostrano le finestre. */
    private static String window(String lang, org.junit.jupiter.api.function.Executable action) {
        I18n.init(lang);
        return Fx.message(assertThrows(Throwable.class, action));
    }

    @Test
    void gliErroriDiDatabaseETrasferimentiSeguonoLaLingua() {
        assertEquals("Unknown type: «pippo»", window("en", () -> LogicalType.parse("pippo")));
        assertEquals("Array nicht geschlossen", window("de", () -> JsonDocumentFiles.split("[{}")));
        assertEquals("Il manque la } du quantificateur", window("fr", () -> new RegexGenerator("a{2")));
        assertEquals("Fila 1, columna n: no es un número entero", window("es", () -> new PastedTable(
                List.of("n"), List.of(ImportType.INTEGER), List.of(List.of("tanto"))).values(null)));
        assertEquals("Coluna «n»: o intervalo está invertido", window("pt", () -> new MockDataGenerator(
                List.of(new MockColumn("n", java.sql.Types.INTEGER, "INT", 0, false,
                        new GeneratorSpec(GeneratorKind.INTEGER, "9", "1", 1, "", "", "it", 0, false))),
                List.of(), 1, 1)));
    }

    @Test
    void gliErroriDelMotoreSeguonoLaLinguaAncheDietroUnAltroErrore() {
        var refused = new ExplainedDatabaseException(Explanation.of(EngineProblem.CONNECTION_READ_ONLY, "h"));
        assertEquals("La connessione «h» è in sola lettura: l'istruzione non è stata eseguita",
                refused.getMessage(), "il messaggio resta italiano, per la riga di comando e i log");
        I18n.init("en");
        assertEquals("Connection «h» is read-only: the statement was not run",
                Fx.message(new java.util.concurrent.CompletionException(refused)));
        // Chi rilancia con lo stesso testo non ne cambia il senso.
        assertEquals("Connection «h» is read-only: the statement was not run",
                Fx.message(new IOException(refused.getMessage(), refused)));
        // Un errore con un testo suo, come quello di un server, resta il suo.
        assertEquals("server says no", Fx.message(new DatabaseException("server says no", refused)));
        // Dentro un altro motivo si traducono tutti e due; il testo del database resta com'è.
        assertEquals("Row 3: Value «x» is not valid for column «n» of type INT", Fx.message(
                new ExplainedDatabaseException(Explanation.of(EngineProblem.IMPORT_ROW, 3,
                        Explanation.of(EngineProblem.INVALID_VALUE, "x", "n", "INT")))));
        I18n.init("de");
        assertEquals("Die linke Seite hat mehrere Zeilen mit dem Schlüssel [1]: Wählen Sie Schlüsselspalten, "
                + "die genau eine Zeile bestimmen", Fx.message(new ExplainedDatabaseException(Explanation.of(
                        EngineProblem.COMPARE_DUPLICATE_KEY, EngineProblem.SIDE_LEFT, "[1]"))));
    }

    @Test
    void ilRifiutoDiUnaSessioneVeraArrivaNellaLingua() throws Exception {
        ConnectionFactory factory = new ConnectionFactory(PluginRegistry.load(),
                new DriverLibrary(dir.resolve("drivers")));
        // In sola lettura SQLite non crea il file: c'è già, vuoto.
        Path db = Files.createFile(dir.resolve("n.db"));
        ConnectionProfile readOnly = new ConnectionProfile("t", "negozio", "sqlite", "", 0, db.toString(), "", "",
                Map.of(), Environment.DEV, "", true, true, false, ConnectionOptions.DEFAULTS);
        try (DatabaseSession session = factory.open(readOnly, null)) {
            assertEquals("La conexión «negozio» es de solo lectura: la instrucción no se ha ejecutado",
                    window("es", () -> session.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT)
                            .join()));
        }
    }

    private static DataModel broken() {
        var id = new DataModel.Attribute("id", "integer", true, "", "");
        return new DataModel(DataModel.FORMAT, "m", List.of(new DataModel.Entity("clienti", "", null, null,
                List.of(id), List.of("manca"), List.of(), List.of())), List.of(), List.of());
    }

    @Test
    void iProblemiDiUnModelloSeguonoLaLinguaAncheDentroIlFile() throws IOException {
        assertEquals(List.of("In «clienti» la chiave primaria nomina «manca», che non c'è"),
                ModelCheck.problems(broken()));
        Path file = Files.writeString(dir.resolve("m.deermodel"), ModelFile.toJson(broken()));
        I18n.init("en");
        assertEquals("The model has errors:\nIn «clienti», the primary key names «manca», which does not exist",
                Fx.message(assertThrows(IOException.class, () -> ModelFile.read(file))));
        I18n.init("de");
        Files.writeString(file, "{\"format\": 99, \"name\": \"x\"}");
        assertEquals("Das Modell wurde von einer neueren Version von Deer Client geschrieben",
                Fx.message(assertThrows(IOException.class, () -> ModelFile.read(file))));
    }

    @Test
    void chiaviVirtualiEParametriRifiutanoGliStessiValoriNellaLingua() {
        assertEquals(List.of("Le colonne e le colonne puntate devono essere tante quante",
                "There must be as many columns as referenced columns"), said("en",
                        () -> new VirtualKey(null, "a", List.of("x"), null, "b", List.of())));
        assertEquals("Il faut la table et la table référencée", said("fr",
                () -> new VirtualKey(null, "", List.of("x"), null, "b", List.of("y"))).get(1));
        assertEquals(List.of("Una stringa non può contenere il carattere nullo",
                "Una cadena no puede contener el carácter nulo"), said("es",
                        () -> SqlParameters.literal(ParamValue.string("a\0b"), SqlFlavor.STANDARD)));
    }

    @Test
    void iTitoliDeiModelliDiDashboardSiScrivonoNellaLinguaDelMomento() {
        var sqlite = PluginRegistry.load().byId("sqlite").orElseThrow();
        I18n.init("en");
        var server = DashboardTemplates.server(sqlite, "c", "Negozio", AutomationTexts::template);
        var tables = DashboardTemplates.tables(sqlite, "c", "Negozio", AutomationTexts::template);
        assertEquals("Server · Negozio", server.name());
        assertEquals("Tables · Negozio", tables.name());
        assertTrue(server.tiles().stream().anyMatch(t -> t.title().equals("Database size")), server.toString());
        I18n.init("it");
        for (DashboardTemplates.Text text : DashboardTemplates.Text.values()) {
            assertEquals(text.italian(), AutomationTexts.template(text), "l'italiano è quello del modulo");
        }
        assertEquals("Database size", server.tiles().stream().filter(t -> t.id().equals("spazio")).findFirst()
                .orElseThrow().title(), "una dashboard già creata non cambia");
    }

    @Test
    void gliErroriDelleFinestreSeguonoLaLingua() throws IOException {
        I18n.init("en");
        assertEquals("Unclosed braces in the array",
                assertThrows(IllegalArgumentException.class, () -> ArrayText.parse("{a")).getMessage());
        assertEquals("The file is not a valid notebook: it is empty",
                assertThrows(IOException.class, () -> NotebookFile.fromJson("null")).getMessage());
        assertEquals("No row for ${a.id}: cell «a» does not exist, has not been run or has no rows",
                assertThrows(NotebookVariables.VariableException.class,
                        () -> NotebookVariables.substitute("select ${a.id}", "b", n -> Optional.empty()))
                        .getMessage());
        Path project = Files.createDirectories(dir.resolve("progetto"));
        Files.writeString(project.resolve("deer-client.project.json"), "{\"scripts\": \"../fuori\"}");
        assertEquals("The scripts folder must be inside the project: ../fuori",
                assertThrows(IOException.class, () -> ProjectFile.read(project)).getMessage());
    }

    @Test
    void unFileVuotoSiDiceNellaLingua() {
        I18n.init("de");
        assertEquals("Die Datei ist leer",
                Fx.message(assertThrows(IOException.class, () -> formats().get(DbeaverFormat.ID).parse(" "))));
    }

    /** I testi che un motore dà all'interfaccia, da mostrare. */
    private static List<Explanation> engineTexts(DatabasePlugin plugin) {
        AdminDialect admin = plugin.admin();
        List<Explanation> out = new ArrayList<>();
        for (MaintenanceScope scope : MaintenanceScope.values()) {
            admin.maintenanceTasks(scope).forEach(t -> out.add(t.description()));
        }
        admin.roleOptions().forEach(o -> out.addAll(List.of(o.label(), o.description())));
        out.add(admin.roleFeatures().note());
        admin.serverViews().forEach(v -> out.addAll(List.of(v.title(), v.help())));
        admin.slowQueries().ifPresent(q -> out.addAll(
                List.of(q.missingReason(), q.missingHelp(), q.permissionHelp())));
        admin.unusedIndexes().ifPresent(u -> out.add(u.help()));
        admin.indexUsage().ifPresent(u -> out.add(u.help()));
        for (List<ObjectFolder> folders : List.of(plugin.extraFolders(), admin.serverFolders())) {
            folders.forEach(folder -> out.add(folder.label()));
        }
        plugin.backupTool().ifPresent(t -> out.add(t.description()));
        plugin.restoreTool().ifPresent(t -> out.add(t.description()));
        out.addAll(plugin.sqlFunctions().values());
        return out;
    }

    @Test
    void manutenzioniRuoliVisteEFunzioniDiOgniMotoreSonoNellaLinguaScelta() throws IOException {
        List<DatabasePlugin> plugins = List.copyOf(PluginRegistry.load().all());
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            Properties texts = bundle(lang);
            int checked = 0;
            for (DatabasePlugin plugin : plugins) {
                for (Explanation text : engineTexts(plugin)) {
                    assertEquals(texts.getProperty("reason." + text.key()), ExplanationTexts.text(text),
                            lang + " " + plugin.id() + " " + text.key());
                    checked++;
                }
            }
            assertTrue(checked > 100, "testi controllati: " + checked);
        }
    }
}
