package deer.client.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.db.ColumnDef;
import deer.client.db.ExecutionResult;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.sql.SqlFlavor;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * I conteggi della simulazione alla scala del database vero: il
 * catalogo finto dà la stima delle righe, il mondo resta di venti righe per
 * tabella e i numeri si riportano alla stima. Senza stima tutto resta com'era.
 */
class SimulazioneStimeTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int CAMPIONE = 20;

    private final List<String> stimeChieste = new ArrayList<>();
    private final Map<String, Function<TableInfo, CompletableFuture<OptionalLong>>> stime = new ConcurrentHashMap<>();
    private SimulationEngine engine;

    @AfterEach
    void chiudi() {
        if (engine != null) {
            engine.close();
        }
    }

    private static ColumnDef col(String name, String type, int jdbc, boolean nullable, int ordinal) {
        return new ColumnDef(name, type, jdbc, 10, 0, nullable, null, false, "", ordinal);
    }

    private static TableInfo table(String name, List<ColumnDef> columns, List<ForeignKeyDef> fks) {
        return new TableInfo(new MetaNode(MetaKind.TABLE, name, null, "public", null, null, "", false), columns,
                List.of("id"), fks, List.of(), "");
    }

    private static final TableInfo CLIENTI = table("clienti", List.of(
            col("id", "int4", Types.INTEGER, false, 1),
            col("nome", "varchar", Types.VARCHAR, false, 2),
            col("credito", "int4", Types.INTEGER, true, 3)), List.of());

    private static final TableInfo ORDINI = table("ordini", List.of(
            col("id", "int4", Types.INTEGER, false, 1),
            col("cliente_id", "int4", Types.INTEGER, false, 2),
            col("importo", "int4", Types.INTEGER, true, 3)),
            List.of(new ForeignKeyDef("fk", List.of("cliente_id"), "public", "clienti", List.of("id"), null,
                    "CASCADE")));

    /** Il catalogo finto: strutture e statistiche, nessuna riga. */
    private final SchemaSource catalogo = new SchemaSource() {
        @Override
        public CompletableFuture<Optional<TableInfo>> table(String schema, String name) {
            return CompletableFuture.completedFuture(switch (name.toLowerCase(Locale.ROOT)) {
                case "clienti" -> Optional.of(CLIENTI);
                case "ordini" -> Optional.of(ORDINI);
                default -> Optional.empty();
            });
        }

        @Override
        public CompletableFuture<OptionalLong> estimatedRows(TableInfo table) {
            stimeChieste.add(table.table().name());
            Function<TableInfo, CompletableFuture<OptionalLong>> f = stime.get(table.table().name());
            return f == null ? CompletableFuture.completedFuture(OptionalLong.empty()) : f.apply(table);
        }
    };

    private void stima(String tabella, long righe) {
        stime.put(tabella, t -> CompletableFuture.completedFuture(OptionalLong.of(righe)));
    }

    /** Un modello finto: venti righe per tabella; il credito va da 100 a 2000, il nome manca una riga su quattro. */
    private static String genera(String user) {
        try {
            JsonNode req = JSON.readTree(user);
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
                        switch (name) {
                            case "id" -> row.put(name, i);
                            case "cliente_id" -> row.put(name, (i - 1) % n + 1);
                            case "credito" -> {
                                if (i % 4 == 0) {
                                    row.putNull(name);
                                } else {
                                    row.put(name, i * 100);
                                }
                            }
                            case "importo" -> row.put(name, i * 10);
                            default -> row.put(name, name + " " + i);
                        }
                    }
                }
            });
            return JSON.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private SimulationEngine engine(SqlFlavor flavor) {
        engine = new SimulationEngine(catalogo, (system, user) -> CompletableFuture.supplyAsync(() -> genera(user)),
                () -> new SimulationSettings("", CAMPIONE, 7), flavor, flavor.name());
        return engine;
    }

    private SimulationEngine engine() {
        return engine(SqlFlavor.POSTGRESQL);
    }

    private static long uno(SimulationResult r) {
        return ((Number) assertInstanceOf(ExecutionResult.Rows.class, r.result()).rows().getFirst().getFirst())
                .longValue();
    }

    private static long modificate(SimulationResult r) {
        return assertInstanceOf(ExecutionResult.Update.class, r.result()).count();
    }

    @Test
    void conUnCatalogoDa500RigheIlCountDice500IlDeleteDi5Su20Dice125EIlCountDopo375() {
        stima("clienti", 500);
        SimulationEngine e = engine();
        SimulationResult tutte = e.simulate("SELECT count(*) FROM clienti").join();
        assertEquals(500, uno(tutte));
        assertEquals(new RowScale(RowScale.Kind.ESTIMATED, "public.clienti", 500, CAMPIONE, 500), tutte.scale());
        assertTrue(tutte.scale().estimated());
        assertTrue(tutte.result().warnings().contains(SimulationEngine.WARNING));

        // Le righe nella griglia restano quelle del campione.
        SimulationResult righe = e.simulate("SELECT * FROM clienti WHERE id <= 5").join();
        assertEquals(5, ((ExecutionResult.Rows) righe.result()).rows().size());
        assertEquals(RowScale.Kind.SAMPLE, righe.scale().kind());

        SimulationResult delete = e.simulate("DELETE FROM clienti WHERE id <= 5").join();
        assertEquals(125, modificate(delete));
        assertEquals(new RowScale(RowScale.Kind.ESTIMATED, "public.clienti", 500, 5, 125), delete.scale());

        SimulationResult dopo = e.simulate("SELECT count(*) FROM clienti").join();
        assertEquals(375, uno(dopo));
        assertEquals(15, dopo.scale().sampleCount());
        assertEquals(500, dopo.scale().catalogRows(), "la fonte resta la statistica letta dal catalogo");
        assertEquals(List.of("clienti"), stimeChieste, "la stima si legge una volta, con lo schema");
        // execute, per chi non guarda la scala, porta gli stessi numeri.
        assertEquals(375L, ((Number) ((ExecutionResult.Rows) e.execute("SELECT count(*) FROM clienti").join()).rows()
                .getFirst().getFirst()).longValue());
    }

    @Test
    void ilCountConWhereEIlCountDiUnaColonnaSiScalanoEAncheUpdate() {
        stima("clienti", 500);
        SimulationEngine e = engine();
        // credito < 600: le righe 1, 2, 3 e 5 (la 4 non ha credito): 4 su 20.
        SimulationResult filtrato = e.simulate("SELECT COUNT(*) AS n FROM public.clienti c WHERE c.credito < 600;")
                .join();
        assertEquals(100, uno(filtrato));
        assertEquals(4, filtrato.scale().sampleCount());
        // 15 righe su 20 hanno il credito.
        SimulationResult colonna = e.simulate("SELECT count(credito), count(*) FROM clienti").join();
        assertEquals(List.of(375L, 500L), ((ExecutionResult.Rows) colonna.result()).rows().getFirst());
        assertEquals(15, colonna.scale().sampleCount());
        assertEquals(375, colonna.scale().estimatedCount());

        SimulationResult update = e.simulate("UPDATE clienti SET credito = 0 WHERE id <= 2").join();
        assertEquals(50, modificate(update));
        assertEquals(2, update.scale().sampleCount());
        assertEquals(RowScale.Kind.ESTIMATED, update.scale().kind());
        assertEquals(500, uno(e.simulate("SELECT count(*) FROM clienti").join()), "un UPDATE non cambia la stima");
    }

    @Test
    void unInsertConValuesAggiungeLeRigheScritteUnaPerUna() {
        stima("clienti", 500);
        SimulationEngine e = engine();
        SimulationResult insert = e.simulate("INSERT INTO clienti (id, nome) VALUES (100, 'a'), (101, 'b')").join();
        assertEquals(2, modificate(insert));
        assertEquals(RowScale.Kind.NONE, insert.scale().kind(), "il numero di un INSERT con VALUES è esatto");
        SimulationResult dopo = e.simulate("SELECT count(*) FROM clienti").join();
        assertEquals(502, uno(dopo));
        assertEquals(22, dopo.scale().sampleCount());
        // Un INSERT da una lettura resta sul numero del campione, e lo dice.
        SimulationResult copia = e.simulate("INSERT INTO clienti (id, nome) SELECT id + 1000, nome FROM clienti "
                + "WHERE id <= 3").join();
        assertEquals(3, modificate(copia));
        assertEquals(RowScale.Kind.SAMPLE, copia.scale().kind());
    }

    @Test
    void doveLaScalaNonSiApplicaIlRisultatoRestaDelCampioneELoDice() {
        stima("clienti", 500);
        stima("ordini", 10_000);
        SimulationEngine e = engine();
        for (String sql : List.of(
                "SELECT count(*) FROM ordini o JOIN clienti c ON c.id = o.cliente_id",
                "SELECT count(*) FROM ordini o, clienti c WHERE c.id = o.cliente_id",
                "SELECT cliente_id, count(*) FROM ordini GROUP BY cliente_id",
                "SELECT count(*) FROM ordini GROUP BY cliente_id HAVING count(*) > 100",
                "SELECT sum(importo) FROM ordini",
                "SELECT count(*), max(importo) FROM ordini",
                "SELECT count(DISTINCT cliente_id) FROM ordini",
                "SELECT count(*) + 1 FROM ordini",
                "SELECT count(*) FROM (SELECT * FROM ordini) t",
                "SELECT count(*) FROM ordini WHERE cliente_id IN (SELECT id FROM clienti)",
                "SELECT count(*) FROM ordini UNION ALL SELECT count(*) FROM clienti",
                "SELECT count(*) FROM ordini LIMIT 1")) {
            SimulationResult r = e.simulate(sql).join();
            assertEquals(RowScale.Kind.SAMPLE, r.scale().kind(), sql);
            assertFalse(r.scale().estimated(), sql);
        }
        assertEquals(CAMPIONE, uno(e.simulate("SELECT count(*) FROM ordini o JOIN clienti c ON c.id = o.cliente_id")
                .join()));
        assertEquals(10_000, uno(e.simulate("SELECT count(*) FROM ordini").join()));
        assertEquals(RowScale.Kind.NONE, e.simulate("SELECT 1 + 1").join().scale().kind());
    }

    @Test
    void leRigheTolteACascataTolgonoLaStessaParteDellaStima() {
        stima("clienti", 500);
        stima("ordini", 10_000);
        SimulationEngine e = engine();
        assertEquals(10_000, uno(e.simulate("SELECT count(*) FROM ordini").join()));
        // Ogni cliente ha un ordine: tolti 5 clienti su 20, a cascata vanno via 5 ordini su 20.
        assertEquals(125, modificate(e.simulate("DELETE FROM clienti WHERE id <= 5").join()));
        assertEquals(7_500, uno(e.simulate("SELECT count(*) FROM ordini").join()));
        // Svuotata la tabella la stima è zero, e le righe nuove contano una per una.
        SimulationResult tutto = e.simulate("TRUNCATE TABLE ordini").join();
        assertEquals(7_500, modificate(tutto));
        assertEquals(15, tutto.scale().sampleCount());
        assertEquals(0, uno(e.simulate("SELECT count(*) FROM ordini").join()));
        e.simulate("INSERT INTO ordini (id, cliente_id) VALUES (1, 10)").join();
        assertEquals(1, uno(e.simulate("SELECT count(*) FROM ordini").join()));
    }

    @Test
    void senzaStimaIlComportamentoEQuelloDiPrimaEIlRisultatoLoDice() {
        // Motore che non dà la stima, statistiche mai raccolte (0 o negativa), lettura che fallisce.
        List<Function<TableInfo, CompletableFuture<OptionalLong>>> casi = List.of(
                t -> CompletableFuture.completedFuture(OptionalLong.empty()),
                t -> CompletableFuture.completedFuture(OptionalLong.of(0)),
                t -> CompletableFuture.completedFuture(OptionalLong.of(-1)),
                t -> CompletableFuture.failedFuture(new IllegalStateException("statistiche non leggibili")),
                t -> {
                    throw new IllegalStateException("statistiche non leggibili");
                });
        for (Function<TableInfo, CompletableFuture<OptionalLong>> caso : casi) {
            stime.put("clienti", caso);
            SimulationEngine e = engine();
            SimulationResult count = e.simulate("SELECT count(*) FROM clienti").join();
            assertEquals(CAMPIONE, uno(count));
            assertEquals(RowScale.Kind.NO_STATISTICS, count.scale().kind());
            SimulationResult delete = e.simulate("DELETE FROM clienti WHERE id <= 5").join();
            assertEquals(5, modificate(delete));
            assertEquals(RowScale.Kind.NO_STATISTICS, delete.scale().kind());
            assertEquals(CAMPIONE - 5, uno(e.simulate("SELECT count(*) FROM clienti").join()));
            e.close();
            engine = null;
        }
    }

    @Test
    void ilCatalogoCheNonSaStimareEQuelloPredefinito() {
        SchemaSource semplice = (schema, name) -> CompletableFuture.completedFuture(Optional.of(CLIENTI));
        assertEquals(OptionalLong.empty(), semplice.estimatedRows(CLIENTI).join());
    }

    @Test
    void azzerareIlMondoRileggeLaStimaEUnDropLaToglie() {
        stima("clienti", 500);
        SimulationEngine e = engine();
        e.simulate("DELETE FROM clienti WHERE id <= 10").join();
        assertEquals(250, uno(e.simulate("SELECT count(*) FROM clienti").join()));
        e.reset().join();
        stima("clienti", 800);
        assertEquals(800, uno(e.simulate("SELECT count(*) FROM clienti").join()));
        e.simulate("DROP TABLE clienti").join();
        e.simulate("CREATE TABLE clienti (id INTEGER)").join();
        e.simulate("INSERT INTO clienti VALUES (1), (2)").join();
        SimulationResult mia = e.simulate("SELECT count(*) FROM clienti").join();
        assertEquals(2, uno(mia), "una tabella creata dall'utente non eredita la stima di quella tolta");
        assertFalse(mia.scale().estimated());
    }

    @Test
    void neiDialettiSenzaGrammaticaIlConteggioSempliceSiScalaLoStesso() {
        stima("clienti", 500);
        stima("ordini", 10_000);
        SimulationEngine e = engine(SqlFlavor.MYSQL);
        assertEquals(500, uno(e.simulate("SELECT COUNT(*) FROM clienti").join()));
        SimulationResult join = e.simulate("SELECT COUNT(*) FROM ordini o, clienti c WHERE c.id = o.cliente_id")
                .join();
        assertEquals(RowScale.Kind.SAMPLE, join.scale().kind());
        assertEquals(CAMPIONE, uno(join));
        assertEquals(250, modificate(e.simulate("UPDATE clienti SET nome = 'x' WHERE id <= 10").join()));
        assertEquals(2_500, modificate(e.simulate("DELETE FROM ordini WHERE id <= 5").join()));
        assertEquals(7_500, uno(e.simulate("SELECT COUNT(*) FROM ordini").join()));
    }

    @Test
    void ilRiconoscimentoDelConteggioEPrudente() {
        SqlFlavor pg = SqlFlavor.POSTGRESQL;
        assertEquals(Optional.of(new CountQuery.Table(null, "clienti")), CountQuery.table(
                "select count(*) from clienti", pg));
        assertEquals(Optional.of(new CountQuery.Table("public", "clienti")), CountQuery.table(
                "SELECT COUNT(c.id) AS n, count(1) \"tutte\" FROM public.\"clienti\" AS c WHERE c.nome LIKE 'a%' "
                        + "ORDER BY 1;", pg));
        for (String no : List.of("SELECT count(*) FROM clienti c JOIN ordini o ON o.cliente_id = c.id",
                "SELECT count(*) FROM clienti, ordini", "SELECT count(*) FROM clienti GROUP BY nome",
                "SELECT count(*) FILTER (WHERE id > 1) FROM clienti", "SELECT count(*) OVER () FROM clienti",
                "SELECT count(DISTINCT nome) FROM clienti", "SELECT count(*) FROM genera(10)",
                "WITH t AS (SELECT 1) SELECT count(*) FROM clienti", "SELECT count(*) FROM clienti; DELETE FROM clienti",
                "SELECT count(*) * 2 FROM clienti", "SELECT count(*)", "SELECT * FROM clienti",
                "SELECT count(*) FROM clienti WHERE EXISTS (SELECT 1 FROM ordini)",
                "SELECT TOP 1 count(*) FROM clienti", "")) {
            assertEquals(Optional.empty(), CountQuery.table(no, pg), no);
        }
        assertEquals(Optional.of(new CountQuery.Table(null, "clienti")), CountQuery.target(
                "DELETE FROM clienti WHERE id IN (SELECT cliente_id FROM ordini)", SqlFlavor.MYSQL));
        assertEquals(Optional.of(new CountQuery.Table("public", "clienti")), CountQuery.target(
                "update public.clienti set nome = 'x'", pg));
        assertEquals(Optional.empty(), CountQuery.target("WITH t AS (SELECT 1) DELETE FROM clienti", pg));
        assertEquals(1, SimulationEngine.scale(1, 0.01), "una riga trovata nel campione non diventa zero");
        assertEquals(0, SimulationEngine.scale(0, 25));
    }
}
