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
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * La simulazione con un modello piccolo: una tabella per richiesta, le
 * chiavi assegnate dal motore, la risposta con uno schema JSON. Il modello è
 * finto e risponde seguendo lo schema: la qualità di quello vero non si prova qui.
 */
class SimulazioneModelloPiccoloTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int RIGHE = 8;

    private final List<JsonNode> richieste = Collections.synchronizedList(new ArrayList<>());
    private SimulationEngine engine;

    @AfterEach
    void chiudi() {
        if (engine != null) {
            engine.close();
        }
    }

    private static ColumnDef col(String name, String type, int jdbc, int size, boolean nullable) {
        return new ColumnDef(name, type, jdbc, size, 0, nullable, null, false, "", 1);
    }

    private static ForeignKeyDef fk(String column, String table) {
        return new ForeignKeyDef("fk_" + column, List.of(column), "public", table, List.of("id"), null, null);
    }

    private static TableInfo table(String name, List<String> key, List<ForeignKeyDef> fks, List<IndexDef> indexes,
            ColumnDef... columns) {
        return new TableInfo(new MetaNode(MetaKind.TABLE, name, null, "public", null, null, "", false),
                List.of(columns), key, fks, indexes, "");
    }

    private static final TableInfo CUSTOMERS = table("customers", List.of("id"), List.of(),
            List.of(new IndexDef("email_unica", true, List.of("email"))),
            col("id", "int4", Types.INTEGER, 10, false),
            col("email", "varchar", Types.VARCHAR, 20, false),
            col("born", "date", Types.DATE, 13, true));
    private static final TableInfo ORDERS = table("orders", List.of("id"), List.of(fk("customer_id", "customers")),
            List.of(), col("id", "int4", Types.INTEGER, 10, false),
            col("customer_id", "int4", Types.INTEGER, 10, false),
            col("placed", "timestamp", Types.TIMESTAMP, 29, false));
    private static final TableInfo TAGS = table("tags", List.of("customer_id", "order_id"),
            List.of(fk("customer_id", "customers"), fk("order_id", "orders")), List.of(),
            col("customer_id", "int4", Types.INTEGER, 10, false), col("order_id", "int4", Types.INTEGER, 10, false));
    private static final TableInfo STAFF = table("staff", List.of("id"), List.of(fk("boss_id", "staff")), List.of(),
            col("id", "uuid", Types.OTHER, 0, false), col("boss_id", "uuid", Types.OTHER, 0, true),
            col("name", "text", Types.VARCHAR, 0, false));
    /** Come li descrive SQLite: {@code TEXT PRIMARY KEY} senza NOT NULL risulta annullabile. */
    private static final TableInfo COUNTRIES = table("countries", List.of("code"), List.of(), List.of(),
            col("code", "TEXT", Types.VARCHAR, 0, true), col("name", "TEXT", Types.VARCHAR, 0, true));
    private static final TableInfo CAPITALS = table("capitals", List.of("country"), List.of(new ForeignKeyDef(
            "fk_country", List.of("country"), "public", "countries", List.of("code"), null, null)), List.of(),
            col("country", "TEXT", Types.VARCHAR, 0, true), col("city", "TEXT", Types.VARCHAR, 0, true));

    private static final SchemaSource CATALOGO = (schema, name) -> CompletableFuture.completedFuture(
            switch (name.toLowerCase(Locale.ROOT)) {
                case "customers" -> Optional.of(CUSTOMERS);
                case "orders" -> Optional.of(ORDERS);
                case "tags" -> Optional.of(TAGS);
                case "staff" -> Optional.of(STAFF);
                case "countries" -> Optional.of(COUNTRIES);
                default -> Optional.empty();
            });

    /** Il motore con un modello che riceve lo schema della risposta. */
    private SimulationEngine engine(Function<JsonNode, String> model) {
        engine = new SimulationEngine(CATALOGO, new SimulationModel() {
            @Override
            public CompletableFuture<String> ask(String system, String user) {
                return CompletableFuture.failedFuture(new AssertionError("richiesta senza schema"));
            }

            @Override
            public CompletableFuture<String> ask(String system, String user, String schema) {
                try {
                    richieste.add(JSON.readTree(user.split("\n\n")[0]));
                    JsonNode s = JSON.readTree(schema);
                    return CompletableFuture.supplyAsync(() -> model.apply(s));
                } catch (Exception e) {
                    return CompletableFuture.failedFuture(e);
                }
            }
        }, () -> new SimulationSettings("", RIGHE, 7, true), SqlFlavor.POSTGRESQL, "PostgreSQL");
        return engine;
    }

    /** Una risposta che rispetta lo schema, con i testi sempre uguali: il caso peggiore per i valori unici. */
    private static String segueLoSchema(JsonNode schema) {
        ObjectNode root = JSON.createObjectNode();
        JsonNode rows = schema.path("properties").path("rows");
        ArrayNode out = root.putArray("rows");
        for (int i = 0; i < rows.path("minItems").asInt(); i++) {
            ObjectNode row = out.addObject();
            rows.path("items").path("properties").properties().forEach(f -> {
                JsonNode type = f.getValue().has("anyOf") ? f.getValue().path("anyOf").get(0) : f.getValue();
                String pattern = type.path("pattern").asText();
                row.put(f.getKey(), pattern.contains("T(") ? "2026-02-03T10:20:30" : !pattern.isEmpty() ? "2026-02-03"
                        : "ada@esempio.it");
            });
        }
        return root.toString();
    }

    private static List<List<Object>> rows(SimulationEngine e, String sql) {
        return assertInstanceOf(ExecutionResult.Rows.class, e.execute(sql).join()).rows();
    }

    @Test
    void ogniTabellaHaLaSuaRichiestaELeChiaviLeAssegnaIlMotore() {
        SimulationEngine e = engine(SimulazioneModelloPiccoloTest::segueLoSchema);
        assertEquals(RIGHE, rows(e, "SELECT o.id, c.email FROM orders o JOIN customers c ON c.id = o.customer_id")
                .size(), "ogni ordine ha il suo cliente");
        assertEquals(List.of("public.customers", "public.orders"), richieste.stream().map(r -> r.get("table")
                .asText()).toList(), "prima la tabella riferita");
        assertEquals("[\"placed\"]", JSON.valueToTree(richieste.get(1).get("columns").findValuesAsText("name"))
                .toString(), "al modello si chiedono solo le colonne che non sono chiavi");
    }

    @Test
    void unTestoUnicoRipetutoDalModelloRiceveUnNumero() {
        SimulationEngine e = engine(SimulazioneModelloPiccoloTest::segueLoSchema);
        List<Object> emails = rows(e, "SELECT email FROM customers").stream().map(List::getFirst).toList();
        assertEquals(RIGHE, new HashSet<>(emails).size(), emails.toString());
        assertTrue(emails.contains("ada@esempio.it") && emails.contains("ada2@esempio.it"), emails.toString());
    }

    @Test
    void unaTabellaDiSoleChiaviNonChiedeNienteAlModello() {
        SimulationEngine e = engine(SimulazioneModelloPiccoloTest::segueLoSchema);
        assertEquals(RIGHE, rows(e, "SELECT * FROM tags").size());
        assertFalse(richieste.stream().anyMatch(r -> r.get("table").asText().equals("public.tags")));
    }

    @Test
    void unaTabellaCheRiferisceSeStessaDiventaUnAlbero() {
        SimulationEngine e = engine(SimulazioneModelloPiccoloTest::segueLoSchema);
        assertEquals(1L, ((Number) rows(e, "SELECT COUNT(*) FROM staff WHERE boss_id IS NULL").getFirst()
                .getFirst()).longValue());
        assertEquals(RIGHE - 1, rows(e, "SELECT s.name FROM staff s JOIN staff b ON b.id = s.boss_id").size());
    }

    @Test
    void unaRispostaNonValidaSiRiprovaUnaVoltaPoiSiRifiuta() {
        SimulationEngine e = engine(schema -> "{\"rows\": \"niente\"}");
        CompletionException x = assertThrows(CompletionException.class, () -> e.execute("SELECT * FROM customers")
                .join());
        assertTrue(x.getCause().getMessage().contains("due risposte non valide"), x.getCause().getMessage());
        assertEquals(2, richieste.size());
    }

    @Test
    void unaRispostaTroncataNonArrivaAlRisultatoELaSecondaBuonaSi() {
        SimulationEngine e = engine(schema -> richieste.size() == 1 ? segueLoSchema(schema).substring(0, 40)
                : segueLoSchema(schema));
        assertEquals(RIGHE, rows(e, "SELECT * FROM customers").size());
        assertEquals(2, richieste.size());
    }

    @Test
    void loSchemaDellaRispostaUsaSoloCioCheIlMotoreSaApplicare() throws Exception {
        TablePlan plan = TablePlan.of("public.customers", CUSTOMERS, RIGHE, 1, fk -> Optional.empty());
        JsonNode rows = JSON.readTree(plan.schema()).path("properties").path("rows");
        assertEquals(RIGHE, rows.path("minItems").asInt());
        assertEquals(RIGHE, rows.path("maxItems").asInt());
        JsonNode fields = rows.path("items").path("properties");
        assertFalse(fields.has("id"), "la chiave la assegna il motore");
        assertEquals(20, fields.path("email").path("maxLength").asInt());
        assertEquals("null", fields.path("born").path("anyOf").get(1).path("type").asText());
        assertFalse(plan.schema().contains("prefixItems"), "llama.cpp b13507 non lo applica bene");
    }

    /** Risponde null dovunque lo schema lo permetta. */
    private static String nullDovePuo(JsonNode schema) {
        ObjectNode root = JSON.createObjectNode();
        JsonNode rows = schema.path("properties").path("rows");
        ArrayNode out = root.putArray("rows");
        for (int i = 0; i < rows.path("minItems").asInt(); i++) {
            ObjectNode row = out.addObject();
            rows.path("items").path("properties").properties().forEach(f -> {
                if (f.getValue().has("anyOf")) {
                    row.putNull(f.getKey());
                } else {
                    row.put(f.getKey(), "IT");
                }
            });
        }
        return root.toString();
    }

    @Test
    void unaChiaveDiTestoAnnullabileNelCatalogoNonLoEPerIlModello() {
        SimulationEngine e = engine(SimulazioneModelloPiccoloTest::nullDovePuo);
        List<Object> codes = rows(e, "SELECT code FROM countries").stream().map(List::getFirst).toList();
        assertEquals(RIGHE, new HashSet<>(codes).size(), codes.toString());
        assertTrue(codes.stream().allMatch(Objects::nonNull), codes.toString());
        assertEquals(1, richieste.size(), "la prima risposta va già bene");
        JsonNode columns = richieste.getFirst().get("columns");
        assertFalse(columns.get(0).has("nullable"), "la chiave non accetta null: " + columns);
        assertTrue(columns.get(1).path("nullable").asBoolean(), "le altre colonne sì: " + columns);
        assertTrue(richieste.getFirst().get("key_columns").isEmpty(), "la chiave di testo la inventa il modello");
    }

    @Test
    void senzaPadriUnaChiaveEsternaNellaChiavePrimariaNonDiventaNulla() {
        TablePlan plan = TablePlan.of("public.capitals", CAPITALS, RIGHE, 1, fk -> Optional.of(List.of()));
        assertEquals(0, plan.rows(), "senza padri non ci sono figli, né chiavi nulle");
        assertFalse(plan.needsModel());
    }

    @Test
    void unaTabellaLargaRiceveMenoRighePerStareNelContesto() {
        ColumnDef[] columns = IntStream.range(0, 60).mapToObj(i -> col("colonna_" + i, "text", Types.VARCHAR, 0,
                true)).toArray(ColumnDef[]::new);
        TablePlan plan = TablePlan.of("larga", table("larga", List.of(), List.of(), List.of(), columns), 200, 1,
                fk -> Optional.empty());
        assertEquals(TablePlan.MAX_COLUMNS, plan.invented().size());
        assertTrue(plan.rows() >= 1 && plan.rows() < 10, "righe: " + plan.rows());
    }

    @Test
    void leCoppieDiUnaTabellaDiCollegamentoSonoTutteDiverse() throws Exception {
        List<List<Object>> tre = IntStream.rangeClosed(1, 3).mapToObj(i -> List.<Object>of((long) i)).toList();
        TablePlan plan = TablePlan.of("public.tags", TAGS, 20, 1, fk -> Optional.of(tre));
        assertEquals(9, plan.rows(), "tre per tre: di più non ce ne sono");
        HashSet<String> pairs = new HashSet<>();
        plan.merge(null).path("tables").path("public.tags").forEach(r -> pairs.add(r.toString()));
        assertEquals(9, pairs.size());
    }

    @Test
    void ilNumeroInCodaNonSuperaLaLunghezzaDellaColonna() {
        assertEquals("ada2@esempio.it", TablePlan.numbered("ada@esempio.it", 2, 20));
        assertEquals("Mari 12", TablePlan.numbered("Mario Rossi", 12, 7));
        assertEquals("I2", TablePlan.numbered("IT", 2, 2));
        assertEquals(List.of("a 2", "a 3"), Arrays.asList(TablePlan.numbered("a", 2, 0), TablePlan.numbered("a", 3,
                0)));
    }

    @Test
    void laRispostaAUnaQueryHaLoSchemaConLeColonneDellaSelect() throws Exception {
        List<JsonNode> schemi = Collections.synchronizedList(new ArrayList<>());
        SimulationEngine e = engine(schema -> {
            if (schema.has("anyOf")) {
                schemi.add(schema);
                return "{\"columns\": [\"anno\"], \"rows\": [[2026]]}";
            }
            return segueLoSchema(schema);
        });
        assertEquals(List.of(List.of(2026L)), rows(e,
                "SELECT date_trunc('year', born) AS anno FROM customers"));
        assertEquals("[\"anno\"]", schemi.getFirst().path("anyOf").get(0).path("properties").path("columns")
                .path("const").toString());
    }
}
