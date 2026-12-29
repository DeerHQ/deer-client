package deer.client.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.db.ColumnDef;
import deer.client.db.ExecutionResult;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.sql.SqlFlavor;
import java.net.ConnectException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Il motore della simulazione con un modello finto: righe coerenti tra una
 * query e l'altra, modifiche che restano nel mondo, risposte non valide che
 * non arrivano mai al risultato, errori simulati nello stile del motore.
 */
class SimulazioneMotoreTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int RIGHE = 8;

    private final AtomicInteger chiamate = new AtomicInteger();
    private final List<String> richieste = new ArrayList<>();
    private SimulationEngine engine;

    @AfterEach
    void chiudi() {
        if (engine != null) {
            engine.close();
        }
    }

    private static ColumnDef col(String name, String type, int jdbc, int size, boolean nullable, int ordinal) {
        return new ColumnDef(name, type, jdbc, size, 0, nullable, null, false, "", ordinal);
    }

    private static TableInfo table(String name, List<ColumnDef> columns, List<ForeignKeyDef> fks) {
        return new TableInfo(new MetaNode(MetaKind.TABLE, name, null, "public", null, null, "", false), columns,
                List.of("id"), fks, List.of(), "");
    }

    private static final TableInfo CUSTOMERS = table("customers", List.of(
            col("id", "int4", Types.INTEGER, 10, false, 1),
            col("name", "varchar", Types.VARCHAR, 50, false, 2),
            col("city", "varchar", Types.VARCHAR, 30, true, 3)), List.of());

    private static final TableInfo ORDERS = table("orders", List.of(
            col("id", "int4", Types.INTEGER, 10, false, 1),
            col("customer_id", "int4", Types.INTEGER, 10, false, 2),
            col("total", "numeric", Types.NUMERIC, 10, true, 3),
            col("placed", "date", Types.DATE, 13, true, 4)),
            List.of(new ForeignKeyDef("fk", List.of("customer_id"), "public", "customers", List.of("id"), null,
                    null)));

    /** Il catalogo finto: solo strutture, nessuna riga. */
    private static final SchemaSource CATALOGO = (schema, name) -> {
        if (schema != null && !schema.equalsIgnoreCase("public")) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return CompletableFuture.completedFuture(switch (name.toLowerCase(Locale.ROOT)) {
            case "customers" -> Optional.of(CUSTOMERS);
            case "orders" -> Optional.of(ORDERS);
            default -> Optional.empty();
        });
    };

    /** Un modello finto che rispetta il contratto: righe semplici, chiavi esterne verso le righe che genera. */
    private static String genera(String user) {
        try {
            JsonNode req = JSON.readTree(user.contains("\n\nYour previous") ? user.substring(0, user.indexOf(
                    "\n\nYour previous")) : user);
            int n = req.get("rows_per_table").asInt();
            ObjectNode root = JSON.createObjectNode();
            root.put("version", SimulationPrompt.VERSION);
            ObjectNode tables = root.putObject("tables");
            req.get("tables").properties().forEach(e -> {
                ArrayNode rows = tables.putArray(e.getKey());
                for (int i = 1; i <= n; i++) {
                    ObjectNode row = rows.addObject();
                    for (JsonNode c : e.getValue().get("columns")) {
                        String name = c.get("name").asText();
                        String type = c.get("type").asText();
                        if (name.endsWith("_id")) {
                            row.put(name, (i - 1) % 3 + 1);
                        } else if (type.startsWith("int")) {
                            row.put(name, i);
                        } else if (type.startsWith("numeric")) {
                            row.put(name, i * 10.5);
                        } else if (type.startsWith("date")) {
                            row.put(name, "2026-01-%02d".formatted(i));
                        } else {
                            row.put(name, name + " " + i);
                        }
                    }
                }
            });
            return "```json\n" + JSON.writeValueAsString(root) + "\n```";
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private SimulationEngine engine(BiFunction<String, String, String> model) {
        engine = new SimulationEngine(CATALOGO, (system, user) -> {
            chiamate.incrementAndGet();
            richieste.add(system + "\n" + user);
            return CompletableFuture.supplyAsync(() -> model.apply(system, user));
        }, () -> new SimulationSettings("", RIGHE, 7), SqlFlavor.POSTGRESQL, "PostgreSQL");
        return engine;
    }

    private SimulationEngine coerente() {
        return engine((system, user) -> genera(user));
    }

    private static ExecutionResult.Rows rows(SimulationEngine e, String sql) {
        return assertInstanceOf(ExecutionResult.Rows.class, e.execute(sql).join());
    }

    private static long uno(SimulationEngine e, String sql) {
        return ((Number) rows(e, sql).rows().getFirst().getFirst()).longValue();
    }

    private static SimulationException fallita(CompletableFuture<?> f) {
        CompletionException e = assertThrows(CompletionException.class, f::join);
        SimulationException s = assertInstanceOf(SimulationException.class, e.getCause());
        assertTrue(s.getMessage().startsWith(SimulationException.MARK), s.getMessage());
        return s;
    }

    @Test
    void iConteggiTornanoTraUnaQueryELAltraEIJoinRispettanoLeChiaviEsterne() throws Exception {
        SimulationEngine e = coerente();
        ExecutionResult.Rows tutte = rows(e, "SELECT * FROM orders WHERE total > 30");
        assertTrue(tutte.warnings().contains(SimulationEngine.WARNING));
        assertEquals(List.of("id", "customer_id", "total", "placed"), tutte.columns().stream().map(
                c -> c.label()).toList());
        assertEquals(tutte.rows().size(), uno(e, "SELECT COUNT(*) FROM orders WHERE total > 30"));
        assertEquals(RIGHE, uno(e, "SELECT COUNT(*) FROM orders o JOIN public.customers c ON c.id = o.customer_id"));
        assertEquals(0, uno(e, "SELECT COUNT(*) FROM orders o LEFT JOIN customers c ON c.id = o.customer_id "
                + "WHERE c.id IS NULL"));
        assertEquals(1, chiamate.get(), "orders e customers arrivano nella stessa richiesta, una volta sola");
        assertTrue(richieste.getFirst().contains("\"customers\"") || richieste.getFirst().contains(
                "public.customers"), "la tabella riferita va generata con orders");
    }

    @Test
    void dueChiaviEsterneReciprocheNonFannoRileggereLeStesseTabelle() {
        TableInfo reparti = table("reparti", List.of(col("id", "int4", Types.INTEGER, 10, false, 1),
                col("responsabile_id", "int4", Types.INTEGER, 10, true, 2)), List.of(new ForeignKeyDef(
                        "responsabile", List.of("responsabile_id"), "public", "dipendenti", List.of("id"), null, null)));
        TableInfo dipendenti = table("dipendenti", List.of(col("id", "int4", Types.INTEGER, 10, false, 1),
                col("reparto_id", "int4", Types.INTEGER, 10, false, 2)), List.of(new ForeignKeyDef(
                        "reparto", List.of("reparto_id"), "public", "reparti", List.of("id"), null, null)));
        List<String> letture = new ArrayList<>();
        SchemaSource schema = (s, name) -> {
            letture.add(name);
            if (letture.size() > 2) {
                return CompletableFuture.failedFuture(new IllegalStateException("Rilette le stesse tabelle: " + letture));
            }
            return CompletableFuture.completedFuture(Optional.of(name.equals("reparti") ? reparti : dipendenti));
        };
        engine = new SimulationEngine(schema, (system, user) -> {
            chiamate.incrementAndGet();
            return CompletableFuture.completedFuture(genera(user));
        }, () -> new SimulationSettings("", RIGHE, 7), SqlFlavor.POSTGRESQL, "PostgreSQL");

        assertEquals(RIGHE, uno(engine, "SELECT COUNT(*) FROM reparti"));
        assertEquals(RIGHE, uno(engine, "SELECT COUNT(*) FROM dipendenti d JOIN reparti r ON d.reparto_id = r.id "
                + "JOIN dipendenti capo ON r.responsabile_id = capo.id"));
        assertEquals(List.of("reparti", "dipendenti"), letture);
        assertEquals(1, chiamate.get());
    }

    @Test
    void annullareDuranteLaLetturaDelCatalogoNonAvviaIlModello() {
        CompletableFuture<Optional<TableInfo>> risposta = new CompletableFuture<>();
        CompletableFuture<Void> avviata = new CompletableFuture<>();
        engine = new SimulationEngine((s, name) -> {
            avviata.complete(null);
            return risposta;
        }, (system, user) -> {
            chiamate.incrementAndGet();
            return CompletableFuture.completedFuture(genera(user));
        }, SimulationSettings::defaults, SqlFlavor.POSTGRESQL, "PostgreSQL");

        var prima = engine.execute("SELECT COUNT(*) FROM customers");
        avviata.orTimeout(30, TimeUnit.SECONDS).join();
        engine.tableCount().join(); // Il thread della simulazione ha registrato la lettura.
        engine.cancel();
        assertTrue(risposta.complete(Optional.of(CUSTOMERS)), "la lettura condivisa resta disponibile");
        assertInstanceOf(CancellationException.class, assertThrows(CompletionException.class, prima::join).getCause());
        assertEquals(0, chiamate.get());
        assertEquals(1, uno(engine, "SELECT 1"));
    }

    /** Impostazioni e modello leggono file: non sul thread dell'interfaccia, da cui arriva lo schema. */
    @Test
    void impostazioniEModelloNonSiChiedonoSulThreadDaCuiArrivaLoSchema() {
        Set<String> threads = ConcurrentHashMap.newKeySet();
        try (ScheduledExecutorService ui = Executors.newSingleThreadScheduledExecutor(
                r -> new Thread(r, "interfaccia"))) {
            SchemaSource schema = (s, name) -> {
                CompletableFuture<Optional<TableInfo>> later = new CompletableFuture<>();
                ui.schedule(() -> later.complete(CATALOGO.table(s, name).join()), 50, TimeUnit.MILLISECONDS);
                return later;
            };
            engine = new SimulationEngine(schema, (system, user) -> {
                threads.add(Thread.currentThread().getName());
                return CompletableFuture.completedFuture(genera(user));
            }, () -> {
                threads.add(Thread.currentThread().getName());
                return new SimulationSettings("", RIGHE, 7);
            }, SqlFlavor.POSTGRESQL, "PostgreSQL");
            assertEquals(RIGHE, uno(engine, "SELECT COUNT(*) FROM orders"));
        }
        assertFalse(threads.isEmpty() || threads.contains("interfaccia"), threads.toString());
    }

    @Test
    void insertUpdateEDeleteCambianoIlMondoEUnaSelectSuccessivaLiVede() throws Exception {
        SimulationEngine e = coerente();
        assertEquals(RIGHE, uno(e, "SELECT COUNT(*) FROM customers"));
        var ins = assertInstanceOf(ExecutionResult.Update.class, e.execute(
                "INSERT INTO customers (id, name) VALUES (100, 'Nuovo')").join());
        assertEquals(1, ins.count());
        assertEquals(RIGHE + 1, uno(e, "SELECT COUNT(*) FROM customers"));
        e.execute("UPDATE customers SET city = 'Cagliari' WHERE id = 100").join();
        assertEquals("Cagliari", rows(e, "SELECT city FROM customers WHERE id = 100").rows().getFirst().getFirst());
        e.execute("DELETE FROM customers WHERE id = 100").join();
        assertEquals(RIGHE, uno(e, "SELECT COUNT(*) FROM customers"));
        assertEquals(1, chiamate.get());
    }

    @Test
    void unaRispostaNonValidaSiRiprovaUnaVoltaPoiSiRifiutaSenzaDati() throws Exception {
        // Chiavi primarie ripetute: la risposta non deve mai arrivare al risultato.
        SimulationEngine e = engine((sys, u) -> genera(u).replaceAll("\"id\":\\d+", "\"id\":1"));
        SimulationException s = fallita(e.execute("SELECT * FROM customers"));
        assertTrue(s.getMessage().contains("ripetuto"), s.getMessage());
        assertEquals(2, chiamate.get());
        assertTrue(richieste.get(1).contains("Your previous answer was rejected"));
        // Il mondo non ha tenuto nulla: la prossima query richiede di nuovo.
        fallita(e.execute("SELECT * FROM customers"));
        assertEquals(4, chiamate.get());
    }

    @Test
    void laCorrezioneChiestaAlModelloElencaIProblemiInItaliano() throws Exception {
        SimulationEngine e = engine((sys, u) -> genera(u).replace("\"name\":\"name 3\"", "\"name\":null")
                .replace("\"id\":2,", "\"id\":\"due\","));
        SimulationException s = fallita(e.execute("SELECT * FROM customers"));
        String correzione = richieste.get(1).substring(richieste.get(1).indexOf("\n\nYour previous"));
        assertEquals("\n\nYour previous answer was rejected:\n"
                + "- public.customers riga 2, id: atteso un intero, trovato \"due\"\n"
                + "- public.customers riga 3: name è NOT NULL e non ha un valore\n"
                + "- customers: chiave primaria nulla\n"
                + "Answer again, fixing every problem.", correzione);
        assertEquals("[simulato] il modello ha dato due risposte non valide, nessun dato è stato mostrato: "
                + "public.customers riga 2, id: atteso un intero, trovato \"due\"; "
                + "public.customers riga 3: name è NOT NULL e non ha un valore; customers: chiave primaria nulla",
                s.getMessage());
    }

    @Test
    void gliAvvisiComeDatoSonoQuelliDelRisultato() throws Exception {
        SimulationEngine e = engine((sys, u) -> sys.contains("You answer a SQL query")
                ? "{\"columns\": [\"n\"], \"rows\": [[\"a\"]]}" : genera(u));
        for (var atteso : Map.of("SELECT * FROM customers", List.of(SimulationProblem.NOTHING_SENT),
                "SELECT name::text AS n FROM customers", List.of(SimulationProblem.NOTHING_SENT,
                        SimulationProblem.MODEL_ANSWERED),
                "COMMIT", List.of(SimulationProblem.NOTHING_SENT, SimulationProblem.NO_TRANSACTIONS)).entrySet()) {
            SimulationResult r = e.simulate(atteso.getKey()).join();
            assertEquals(atteso.getValue(), r.notes().stream().map(n -> n.code()).toList(), atteso.getKey());
            assertEquals(r.result().warnings(), r.notes().stream().map(n -> n.message()).toList(), atteso.getKey());
        }
    }

    @Test
    void allaSecondaProvaUnaRispostaGiustaPassa() throws Exception {
        AtomicInteger n = new AtomicInteger();
        SimulationEngine e = engine((sys, u) -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException x) {
                Thread.currentThread().interrupt();
            }
            return n.incrementAndGet() == 1 ? "Ecco i dati, spero vadano bene!" : genera(u);
        });
        ExecutionResult.Rows r = rows(e, "SELECT * FROM customers");
        assertEquals(RIGHE, r.rows().size());
        assertTrue(r.elapsed().toMillis() >= 100, "il tempo comprende le risposte del modello: " + r.elapsed());
        assertEquals(2, chiamate.get());
    }

    @Test
    void tipiSbagliatiENotNullMancantiNonPassano() throws Exception {
        SimulationEngine e = engine((sys, u) -> genera(u).replace("\"name\":\"name 3\"", "\"name\":null")
                .replace("\"id\":2,", "\"id\":\"due\","));
        SimulationException s = fallita(e.execute("SELECT * FROM customers"));
        assertTrue(s.getMessage().contains("NOT NULL"), s.getMessage());
        assertTrue(s.getMessage().contains("intero"), s.getMessage());
    }

    @Test
    void unaChiaveEsternaSenzaRigaRiferitaNonPassa() throws Exception {
        SimulationEngine e = engine((sys, u) -> genera(u).replace("\"customer_id\":2", "\"customer_id\":999"));
        SimulationException s = fallita(e.execute("SELECT * FROM orders"));
        assertTrue(s.getMessage().contains("non esiste in customers"), s.getMessage());
    }

    @Test
    void tabelleEColonneCheNonCiSonoDannoLErroreSimulatoDelMotore() throws Exception {
        SimulationEngine e = coerente();
        SimulationException t = fallita(e.execute("SELECT * FROM fatture"));
        assertEquals(SimulationException.MARK + "ERROR: relation \"fatture\" does not exist", t.getMessage());
        assertEquals(0, chiamate.get(), "una tabella che il catalogo non ha non si chiede al modello");
        SimulationException c = fallita(e.execute("SELECT nickname FROM customers"));
        assertEquals(SimulationException.MARK + "ERROR: column \"nickname\" does not exist", c.getMessage());
    }

    private SimulationEngine stores(SqlFlavor flavor) {
        SchemaSource catalog = (schema, name) -> {
            String area = schema == null ? "nord" : schema;
            var node = new MetaNode(MetaKind.TABLE, name, null, area, null, null, "", false);
            var info = new TableInfo(node, List.of(col("id", "int4", Types.INTEGER, 10, false, 1),
                    col(area + "_nome", "varchar", Types.VARCHAR, 64, true, 2)), List.of("id"),
                    List.of(), List.of(), "");
            return CompletableFuture.completedFuture(Optional.of(info));
        };
        engine = new SimulationEngine(catalog, (system, user) -> CompletableFuture.completedFuture(genera(user)),
                () -> new SimulationSettings("", RIGHE, 7), flavor, flavor.name());
        return engine;
    }

    private static ExecutionResult.Rows inSchema(SimulationEngine engine, String schema, String sql) {
        var result = engine.simulate(sql, schema).join().result();
        assertEquals(sql, result.sql());
        return assertInstanceOf(ExecutionResult.Rows.class, result);
    }

    @Test
    void dueSchedeUsanoGliSchemiSceltiEConservanoLeModificheSeparate() {
        SimulationEngine e = stores(SqlFlavor.POSTGRESQL);
        String sql = "SELECT * FROM negozi ORDER BY id";
        var north = e.simulate(sql, "nord");
        var south = e.simulate(sql, "sud");
        assertEquals("nord_nome", assertInstanceOf(ExecutionResult.Rows.class, north.join().result())
                .columns().get(1).label());
        assertEquals("sud_nome", assertInstanceOf(ExecutionResult.Rows.class, south.join().result())
                .columns().get(1).label());
        e.simulate("UPDATE negozi SET sud_nome='Promozione' WHERE id=1", "sud").join();
        assertEquals("Promozione", inSchema(e, "nord", "SELECT sud_nome FROM sud.negozi WHERE id=1")
                .rows().getFirst().getFirst());
        assertEquals("nord_nome 1", inSchema(e, "nord", sql).rows().getFirst().get(1));
        assertEquals("Promozione", inSchema(e, "sud", "WITH q AS (SELECT * FROM \"negozi\") SELECT * FROM q "
                + "WHERE id=1").rows().getFirst().get(1));
        assertEquals(2, e.tableCount().join());
    }

    @Test
    void senzaGrammaticaLoSchemaValePerOgniAliasMaNonCambiaQuelloEsplicito() {
        SimulationEngine e = stores(SqlFlavor.MYSQL);
        inSchema(e, "nord", "SELECT * FROM negozi");
        String sql = "SELECT a.sud_nome, b.sud_nome, c.nord_nome FROM negozi a JOIN negozi b ON b.id=a.id "
                + "JOIN nord.negozi c ON c.id=a.id WHERE a.id=1";
        assertEquals(List.of("sud_nome 1", "sud_nome 1", "nord_nome 1"),
                inSchema(e, "sud", sql).rows().getFirst());
    }

    @Test
    void laSintassiSiControllaPrimaDelModello() throws Exception {
        SimulationEngine e = coerente();
        SimulationException s = fallita(e.execute("SELEC * FROM customers"));
        assertTrue(s.getMessage().contains("sintassi"), s.getMessage());
        assertEquals(0, chiamate.get());
    }

    /** Una tabella creata nel mondo non esiste nel catalogo della connessione. */
    @Test
    void creaEScriveNelMondoSenzaLeggereLaTabellaDalCatalogo() {
        AtomicInteger lookups = new AtomicInteger();
        engine = new SimulationEngine((schema, name) -> {
            lookups.incrementAndGet();
            return CompletableFuture.failedFuture(new IllegalArgumentException("Tabella assente: " + name));
        }, (system, user) -> CompletableFuture.failedFuture(new IllegalStateException("Modello non previsto")),
                SimulationSettings::defaults, SqlFlavor.SQLITE, "SQLite");
        engine.execute("CREATE TABLE offerte (id INTEGER PRIMARY KEY, sconto INTEGER)").join();
        engine.execute("INSERT INTO offerte VALUES (1, 25)").join();
        assertEquals(25, uno(engine, "SELECT sconto FROM offerte WHERE id=1"));
        assertEquals(0, lookups.get());
        assertEquals(0, engine.tableCount().join(), "la tabella non è stata generata dal modello");
        engine.reset().join();
        fallita(engine.execute("SELECT * FROM offerte"));
        assertEquals(1, lookups.get(), "azzerando il mondo si dimentica anche la tabella");
    }

    @Test
    void senzaGrammaticaCreaSoloLaDestinazioneECaricaLeSorgenti() {
        List<String> lookups = new ArrayList<>();
        engine = new SimulationEngine((schema, name) -> {
            lookups.add(name);
            return CATALOGO.table(schema, name);
        }, (system, user) -> CompletableFuture.completedFuture(genera(user)),
                () -> new SimulationSettings("", RIGHE, 7), SqlFlavor.MYSQL, "MySQL");
        engine.execute("CREATE TEMPORARY TABLE IF NOT EXISTS `sub clienti` AS SELECT id FROM customers").join();
        assertEquals(RIGHE, uno(engine, "SELECT COUNT(*) FROM `sub clienti`"));
        assertEquals(List.of("customers"), lookups);
    }

    @Test
    void dropETruncateNonChiedonoRigheAlModello() throws Exception {
        SimulationEngine e = coerente();
        e.execute("TRUNCATE TABLE customers").join();
        assertEquals(0, uno(e, "SELECT COUNT(*) FROM customers"));
        e.execute("INSERT INTO customers (id, name) VALUES (1, 'a'), (2, 'b')").join();
        var drop = assertInstanceOf(ExecutionResult.Update.class, e.execute("DROP TABLE customers").join());
        assertEquals(-1, drop.count(), "un DDL non ripete il conteggio della modifica di prima");
        fallita(e.execute("SELECT * FROM customers"));
        assertEquals(0, chiamate.get());
    }

    @Test
    void senzaModelloUnMessaggioChiaroENessunCrash() throws Exception {
        engine = new SimulationEngine(CATALOGO, (system, user) -> CompletableFuture.failedFuture(
                new ConnectException("Connection refused")), SimulationSettings::defaults, SqlFlavor.POSTGRESQL,
                "PostgreSQL");
        SimulationException s = fallita(engine.execute("SELECT * FROM customers"));
        assertTrue(s.getMessage().contains("il modello non risponde"), s.getMessage());
        // Le istruzioni che non toccano tabelle del catalogo vanno ancora.
        assertEquals(2L, ((Number) rows(engine, "SELECT 1 + 1").rows().getFirst().getFirst()).longValue());
    }

    @Test
    void unaQueryCheIlMondoNonSaEseguireLaRisolveIlModelloConLeColonneGiuste() throws Exception {
        Map<String, Integer> risposte = new HashMap<>();
        SimulationEngine e = engine((sys, u) -> {
            if (!sys.contains("You answer a SQL query")) {
                return genera(u);
            }
            int n = risposte.merge("answer", 1, Integer::sum);
            // La prima risposta sbaglia il nome della colonna: si riprova.
            return n == 1 ? "{\"columns\": [\"x\"], \"rows\": [[\"a\"]]}"
                    : "{\"columns\": [\"n\"], \"rows\": [[\"name 1\"], [\"name 2\"]]}";
        });
        ExecutionResult.Rows r = rows(e, "SELECT name::text AS n FROM customers WHERE id <= 2");
        assertEquals(List.of(List.of("name 1"), List.of("name 2")), r.rows());
        assertTrue(r.warnings().contains(SimulationEngine.WARNING_MODEL));
        assertEquals(2, risposte.get("answer"));
        String contesto = richieste.get(1);
        assertTrue(contesto.contains("name 1"), "il modello vede le righe simulate");
    }

    @Test
    void neiDialettiSenzaGrammaticaLeTabelleSiLeggonoDalTesto() {
        engine = new SimulationEngine(CATALOGO, (system, user) -> {
            chiamate.incrementAndGet();
            return CompletableFuture.supplyAsync(() -> genera(user));
        }, () -> new SimulationSettings("", RIGHE, 7), SqlFlavor.MYSQL, "MySQL");
        assertEquals(RIGHE, uno(engine, "SELECT COUNT(*) FROM orders o, customers c WHERE c.id = o.customer_id"));
        assertEquals(1, chiamate.get());
        assertEquals(List.of("orders", "customers"), TableNames.scan(
                "WITH t AS (SELECT 1) SELECT * FROM public.orders AS o JOIN customers c ON 1 = 1, t", SqlFlavor.MYSQL)
                .stream().map(r -> r.name()).toList());
        assertEquals("public", TableNames.scan("UPDATE public.orders SET total = 1", SqlFlavor.MYSQL).getFirst()
                .schema());
        assertEquals(List.of("orders"), TableNames.scan("INSERT INTO orders (id) VALUES (1)", SqlFlavor.MYSQL)
                .stream().map(r -> r.name()).toList());
    }

    @Test
    void seIlCatalogoNonSiLeggeLoDiceENonParlaDiTabellaCheNonCe() {
        engine = new SimulationEngine((schema, name) -> CompletableFuture.failedFuture(new IllegalStateException(
                "password annullata")), (system, user) -> CompletableFuture.completedFuture(""),
                SimulationSettings::defaults, SqlFlavor.POSTGRESQL, "PostgreSQL");
        SimulationException s = fallita(engine.execute("SELECT * FROM customers"));
        assertTrue(s.getMessage().contains("password annullata"), s.getMessage());
    }

    @Test
    void azzerareRiparteDaCapo() throws Exception {
        SimulationEngine e = coerente();
        e.execute("DELETE FROM customers").join();
        assertEquals(0, uno(e, "SELECT COUNT(*) FROM customers"));
        e.reset().join();
        assertEquals(RIGHE, uno(e, "SELECT COUNT(*) FROM customers"));
        assertEquals(2, chiamate.get());
        assertEquals(1, e.tableCount().join());
    }

    @Test
    void laRichiestaPortaSoloLoSchemaEIlSeme() throws Exception {
        SimulationEngine e = coerente();
        rows(e, "SELECT * FROM orders");
        String r = richieste.getFirst();
        assertTrue(r.contains(SimulationPrompt.VERSION));
        assertTrue(r.contains("\"seed\" : 7"), r);
        assertTrue(r.contains("\"rows_per_table\" : " + RIGHE), r);
        assertFalse(r.contains("existing_keys"), "nessuna chiave da mostrare alla prima richiesta");
    }

    private SimulationEngine sqlite(Map<String, TableInfo> tables, String rows) {
        return new SimulationEngine((schema, name) -> CompletableFuture.completedFuture(Optional.ofNullable(tables
                .get(name))), (system, user) -> {
                    chiamate.incrementAndGet();
                    return CompletableFuture.completedFuture("{\"version\":\"deer-sim/1\",\"tables\":" + rows + "}");
                }, () -> new SimulationSettings("prova", 2, 1), SqlFlavor.SQLITE, "SQLite");
    }

    private static TableInfo unique(String name, List<ForeignKeyDef> fks, IndexDef... indexes) {
        return new TableInfo(new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false),
                List.of(col("id", "INTEGER", Types.INTEGER, 0, false, 1), col("codice", "TEXT", Types.VARCHAR, 0,
                        false, 2)), List.of("id"), fks, List.of(indexes), "");
    }

    @Test
    void iVincoliUniciValgonoAncheNelMondo() {
        List<String> code = List.of("codice");
        var fk = new ForeignKeyDef("fk", code, null, "clienti", code, null, null);
        var tables = Map.of("clienti", unique("clienti", List.of(), new IndexDef("ux", true, code), new IndexDef(
                "ux_espressione", true, List.of("lower(codice)"))), "ordini", unique("ordini", List.of(fk)));
        engine = sqlite(tables, "{\"clienti\":[{\"id\":1,\"codice\":\"A\"}],\"ordini\":[{\"id\":2,\"codice\":\"A\"}]}");
        assertEquals(List.of(List.of(2, "A")), assertInstanceOf(ExecutionResult.Rows.class, engine.execute(
                "SELECT id, codice FROM ordini").join()).rows());
        assertThrows(CompletionException.class, () -> engine.execute("INSERT INTO clienti VALUES (3, 'A')").join());
        engine.execute("INSERT INTO clienti VALUES (4, 'a')").join();
        assertEquals(List.of(List.of(1, "A"), List.of(4, "a")), assertInstanceOf(ExecutionResult.Rows.class, engine
                .execute("SELECT id, codice FROM clienti ORDER BY id").join()).rows());
    }

    @Test
    void unRiferimentoAColonneNonUnicheNonRompeLaTabella() {
        List<String> code = List.of("codice");
        var fk = new ForeignKeyDef("fk", code, null, "clienti", code, null, null);
        engine = sqlite(Map.of("clienti", unique("clienti", List.of()), "ordini", unique("ordini", List.of(fk))),
                "{\"clienti\":[{\"id\":1,\"codice\":\"A\"}],\"ordini\":[{\"id\":2,\"codice\":\"A\"}]}");
        assertEquals(List.of(List.of(2, "A")), assertInstanceOf(ExecutionResult.Rows.class, engine.execute(
                "SELECT id, codice FROM ordini").join()).rows());
    }
}
