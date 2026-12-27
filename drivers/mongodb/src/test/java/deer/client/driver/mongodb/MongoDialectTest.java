package deer.client.driver.mongodb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.nosql.DocumentCommand;
import deer.client.db.nosql.DocumentCommand.Operation;
import deer.client.db.nosql.ResultOrigin;
import deer.client.db.nosql.StoredDocument;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MongoDialectTest {
    private final MongoDialect d = new MongoDialect();

    @Test
    void unaRicercaDellaShellSiLeggeConFiltroProiezioneEModificatori() {
        DocumentCommand c = d.parse("db.ordini.find({stato: 'aperto', totale: {$gt: 10}}, {cliente: 1})"
                + ".sort({totale: -1}).skip(5).limit(20);");
        assertEquals(Operation.FIND, c.operation());
        assertEquals("ordini", c.collection());
        assertEquals("{\"stato\": \"aperto\", \"totale\": {\"$gt\": 10}}", c.arguments().get(0));
        assertEquals("{\"cliente\": 1}", c.arguments().get(1));
        assertEquals("{\"totale\": -1}", c.option("sort", ""));
        assertEquals("5", c.option("skip", ""));
        assertEquals("20", c.option("limit", ""));
        assertFalse(c.writes());
        assertEquals("db.ordini.find({\"stato\": \"aperto\", \"totale\": {\"$gt\": 10}}, {\"cliente\": 1})"
                + ".sort({\"totale\": -1}).skip(5).limit(20)", c.text());
        // Il testo mostrato si rilegge e dà lo stesso comando.
        assertEquals(c, d.parse(c.text()));
    }

    @Test
    void siScriveSoloSuRisultatiDiCuiSiConosceLIdentita() {
        for (String whole : List.of("find({a: 1})", "findOne()", "find({}, {})",
                "aggregate([{$match: {a: 1}}, {$sort: {a: 1}}, {$skip: 1}, {$limit: 2}])")) {
            assertEquals(ResultOrigin.WHOLE, d.origin(d.parse("db.c." + whole)), whole);
        }
        for (String partial : List.of("find({}, {nome: 1})", "find({}, {nome: 0})", "find({}, {_id: 1})",
                "find({}, {_id: true, n: '$altro'})", "find().projection({nome: 1})")) {
            assertEquals(ResultOrigin.PARTIAL, d.origin(d.parse("db.c." + partial)), partial);
        }
        for (String derived : List.of("find({}, {_id: 0})", "find({}, {_id: false, a: 1})", "find({}, {_id: '$a'})",
                "find({}, {'_id.x': 1})", "aggregate([{$project: {a: 1}}])", "aggregate([{$group: {_id: '$a'}}])",
                "aggregate([{$match: {}}, {$unwind: '$a'}])", "getIndexes()")) {
            assertEquals(ResultOrigin.DERIVED, d.origin(d.parse("db.c." + derived)), derived);
        }
    }

    @Test
    void ilDocumentoInteroSiRileggePerIdentita() {
        StoredDocument shown = new StoredDocument(Map.of(), "{\"_id\": {\"$oid\": \"65a1b2c3d4e5f60718293a4b\"}, \"n\": 1}");
        DocumentCommand c = d.findOriginal("ordini", shown);
        assertEquals("{\"_id\": {\"$oid\": \"65a1b2c3d4e5f60718293a4b\"}}", c.argument(0, ""));
        assertEquals("{}", c.argument(1, ""));
        assertEquals("ordini", c.collection());
        assertEquals(ResultOrigin.WHOLE, d.origin(c));
    }

    @Test
    void iTipiDellaShellDiventanoJsonEstesoEGliInteriLunghiRestanoLunghi() {
        DocumentCommand c = d.parse("db.eventi.find({_id: ObjectId(\"65a1b2c3d4e5f60718293a4b\"),"
                + " quando: ISODate(\"2026-01-02T03:04:05Z\"), n: NumberLong(7)})");
        String filter = c.arguments().getFirst();
        assertTrue(filter.contains("{\"$oid\": \"65a1b2c3d4e5f60718293a4b\"}"), filter);
        assertTrue(filter.contains("{\"$date\": \"2026-01-02T03:04:05Z\"}"), filter);
        assertTrue(filter.contains("{\"$numberLong\": \"7\"}"), filter);
    }

    @Test
    void collezioniConNomiStraniSiScrivonoConGetCollection() {
        DocumentCommand c = d.parse("db.getCollection(\"log-2026.01\").countDocuments({})");
        assertEquals("log-2026.01", c.collection());
        assertEquals(Operation.COUNT, c.operation());
        assertEquals("db.getCollection(\"log-2026.01\").countDocuments({})", c.text());
        assertEquals("sistema.utenti", d.parse("db.sistema.utenti.find()").collection());
        assertEquals("db.getCollection(\"find\").find({})", d.find("find", "", "", "", 0, 0).text());
    }

    @Test
    void unAggregazioneScriveSoloConOutOMerge() {
        DocumentCommand read = d.parse("db.ordini.aggregate([{$match: {stato: 'chiuso'}},"
                + " {$group: {_id: '$cliente', n: {$sum: 1}}}])");
        assertEquals(Operation.AGGREGATE, read.operation());
        assertEquals(2, read.arguments().size());
        assertFalse(read.writes());
        assertTrue(d.parse("db.ordini.aggregate([{$match: {}}, {$out: 'copia'}])").writes());
        assertTrue(d.parse("db.ordini.aggregate([{$merge: {into: 'x'}}])").writes());
    }

    @Test
    void leScrittureSiRiconosconoESiMostrano() {
        DocumentCommand ins = d.parse("db.c.insertMany([{a: 1}, {a: 2}])");
        assertEquals(Operation.INSERT, ins.operation());
        assertEquals(List.of("{\"a\": 1}", "{\"a\": 2}"), ins.arguments());
        assertTrue(ins.writes());
        DocumentCommand up = d.parse("db.c.updateMany({a: 1}, {$set: {b: true}}, {upsert: true})");
        assertEquals(Operation.UPDATE_MANY, up.operation());
        assertEquals("true", up.option("upsert", ""));
        assertEquals("db.c.updateMany({\"a\": 1}, {\"$set\": {\"b\": true}}, {\"upsert\": true})", up.text());
        assertEquals(Operation.UPDATE_ONE, d.parse("db.c.updateOne({}, [{$set: {x: 1}}])").operation());
        assertEquals(Operation.DELETE_MANY, d.parse("db.c.deleteMany({})").operation());
        assertEquals(Operation.REPLACE_ONE, d.parse("db.c.replaceOne({_id: 1}, {a: 3})").operation());
        DocumentCommand idx = d.parse("db.c.createIndex({email: 1}, {unique: true})");
        assertEquals(Operation.CREATE_INDEX, idx.operation());
        assertTrue(idx.writes());
        assertEquals("\"email_1\"", d.parse("db.c.dropIndex('email_1')").arguments().getFirst());
        assertEquals(Operation.LIST_INDEXES, d.parse("db.c.getIndexes()").operation());
        assertEquals(Operation.COUNT, d.parse("db.c.find({a: 1}).count()").operation());
        assertEquals("1", d.parse("db.c.findOne({a: 1})").option("limit", ""));
    }

    @Test
    void ITestiSbagliatiDannoUnMessaggioChiaro() {
        for (String bad : List.of("", "show dbs", "db.c.drop()", "db.c.find({a: )", "db.c.find({}).limit(-1)",
                "db.c.insertOne()", "db.c.find(", "db.c.aggregate({})", "db.c.find({}).explain()",
                "db.c.deleteOne({}).limit(1)", "db.c.insertMany([1, 2])")) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> d.parse(bad), bad);
            assertFalse(e.getMessage() == null || e.getMessage().isBlank(), bad);
        }
    }

    @Test
    void lInterfacciaCostruisceRicercheInserimentiSostituzioniECancellazioni() {
        DocumentCommand f = d.find("c", "{a: 1}", "", "{b: 1}", 0, 50);
        assertEquals("db.c.find({\"a\": 1}).sort({\"b\": 1}).limit(50)", f.text());
        assertEquals("db.c.find({})", d.find("c", "", " ", "", 0, 0).text());
        StoredDocument doc = new StoredDocument(Map.of(), "{\"_id\": {\"$oid\": \"65a1b2c3d4e5f60718293a4b\"},"
                + " \"a\": 1}");
        DocumentCommand del = d.delete("c", doc);
        assertEquals(Operation.DELETE_ONE, del.operation());
        assertEquals("db.c.deleteOne({\"_id\": {\"$oid\": \"65a1b2c3d4e5f60718293a4b\"}})", del.text());
        DocumentCommand rep = d.replace("c", doc, "{\"a\": 2}");
        assertEquals(List.of("{\"_id\": {\"$oid\": \"65a1b2c3d4e5f60718293a4b\"}}", "{\"a\": 2}"),
                rep.arguments());
        assertThrows(IllegalArgumentException.class, () -> d.replace("c", doc, "{\"_id\": 5, \"a\": 2}"));
        assertThrows(IllegalArgumentException.class, () -> d.delete("c", new StoredDocument(Map.of(), "{\"a\": 1}")));
        assertEquals(List.of("{\"x\": 1}"), d.insert("c", List.of("{x: 1}")).arguments());
        assertThrows(IllegalArgumentException.class, () -> d.insert("c", List.of()));
        assertThrows(IllegalArgumentException.class, () -> d.normalize("[1]"));
        assertEquals("{\"a\": {\"$numberLong\": \"5\"}}", d.normalize("{a: {$numberLong: '5'}}"));
        assertEquals("db.c.createIndex({\"email\": 1}, {\"unique\": true})",
                d.createIndex("c", "{email: 1}", "{unique: true}").text());
        assertEquals("db.c.createIndex({\"email\": 1})", d.createIndex("c", "{email: 1}", " ").text());
        assertThrows(IllegalArgumentException.class, () -> d.createIndex("c", "{}", ""));
        assertEquals("db.c.dropIndex(\"email_1\")", d.dropIndex("c", "email_1").text());
        assertTrue(d.dropIndex("c", "email_1").writes());
        assertThrows(IllegalArgumentException.class, () -> d.dropIndex("c", "_id_"));
    }

    @Test
    void ilBloccoGlobaleFermaUnInserimentoGiaPreparato() {
        MongoStore store = new MongoStore(null, "test", false);
        var insert = store.dialect().insert("c", List.of("{x: 1}"));
        boolean before = deer.client.core.ReadOnlyMode.isOn();
        try {
            deer.client.core.ReadOnlyMode.set(true);
            assertThrows(deer.client.db.nosql.NoSqlReadOnlyException.class, () -> store.execute("test", insert));
        } finally {
            deer.client.core.ReadOnlyMode.set(before);
        }
    }
}
