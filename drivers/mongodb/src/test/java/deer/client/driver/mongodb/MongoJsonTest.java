package deer.client.driver.mongodb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import deer.client.db.nosql.DocumentTable;
import deer.client.db.nosql.IndexInfo;
import deer.client.db.nosql.StoredDocument;
import deer.client.db.nosql.TypedValue;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.bson.BsonDocument;
import org.junit.jupiter.api.Test;

class MongoJsonTest {

    @Test
    void iTipiBsonDiventanoValoriPerLaGriglia() {
        BsonDocument d = BsonDocument.parse("{_id: ObjectId('65a1b2c3d4e5f60718293a4b'), n: 1, big: NumberLong(5),"
                + " x: 1.5, ok: true, nulla: null, quando: ISODate('2026-01-02T03:04:05Z'),"
                + " prezzo: NumberDecimal('9.99'), tags: ['a', 'b'], indirizzo: {citta: 'Roma'}}");
        StoredDocument s = MongoStore.stored(d);
        Map<String, Object> f = s.fields();
        assertEquals(new TypedValue("objectId", "65a1b2c3d4e5f60718293a4b"), f.get("_id"));
        assertEquals(1, f.get("n"));
        assertEquals(5L, f.get("big"));
        assertEquals(1.5, f.get("x"));
        assertEquals(true, f.get("ok"));
        assertNull(f.get("nulla"));
        assertEquals(new TypedValue("date", "2026-01-02T03:04:05Z"), f.get("quando"));
        assertEquals(new BigDecimal("9.99"), f.get("prezzo"));
        assertEquals(List.of("a", "b"), f.get("tags"));
        assertInstanceOf(Map.class, f.get("indirizzo"));
        // Il JSON tiene l'intero lungo come tale, e si rilegge uguale.
        assertEquals(d, BsonDocument.parse(s.json()));

        DocumentTable t = DocumentTable.of(List.of(s));
        assertEquals("65a1b2c3d4e5f60718293a4b", t.rows().getFirst().get(0));
        assertEquals("[\"a\", \"b\"]", t.rows().getFirst().get(t.columns().indexOf("tags")));
        assertEquals("{\"citta\": \"Roma\"}", t.rows().getFirst().get(t.columns().indexOf("indirizzo")));
        assertEquals("null", t.rows().getFirst().get(t.columns().indexOf("nulla")));
    }

    /** Uno zero negativo non sta in un {@link BigDecimal}: fermava la lettura di tutta la pagina. */
    @Test
    void loZeroNegativoRestaConIlSuoSegno() {
        BsonDocument d = BsonDocument.parse("{a: NumberDecimal('-0.00'), b: NumberDecimal('-0E+3'),"
                + " c: NumberDecimal('0.00'), d: NumberDecimal('-1.50')}");
        StoredDocument s = MongoStore.stored(d);
        assertEquals(new TypedValue("decimal", "-0.00"), s.fields().get("a"));
        assertEquals(new TypedValue("decimal", "-0E+3"), s.fields().get("b"));
        assertEquals(new BigDecimal("0.00"), s.fields().get("c"));
        assertEquals(new BigDecimal("-1.50"), s.fields().get("d"));
        assertEquals(d, BsonDocument.parse(s.json()));
        assertEquals("-0.00", DocumentTable.of(List.of(s)).rows().getFirst().getFirst());
    }

    @Test
    void gliIndiciSiDescrivonoConChiaviEOpzioni() {
        IndexInfo i = MongoStore.index(BsonDocument.parse("{v: 2, key: {email: 1, data: -1}, name: 'email_1_data_-1',"
                + " unique: true, partialFilterExpression: {attivo: true}}"));
        assertEquals("email_1_data_-1", i.name());
        assertEquals("{\"email\": 1, \"data\": -1}", i.keys());
        assertEquals(true, i.unique());
        assertEquals("{\"partialFilterExpression\": {\"attivo\": true}}", i.options());
        assertEquals("email_1_data_-1", MongoStore.defaultIndexName(BsonDocument.parse("{email: 1, data: -1}")));
        assertEquals("testo_text", MongoStore.defaultIndexName(BsonDocument.parse("{testo: 'text'}")));
    }
}
