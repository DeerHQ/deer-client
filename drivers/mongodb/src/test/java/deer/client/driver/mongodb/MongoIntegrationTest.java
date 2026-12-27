package deer.client.driver.mongodb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.nosql.DocumentDialect;
import deer.client.db.nosql.DocumentResult;
import deer.client.db.nosql.DocumentStore;
import deer.client.db.nosql.ResultOrigin;
import deer.client.db.nosql.StoredDocument;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Su un MongoDB vero, usa e getta: gira solo con {@code DEER_TEST_MONGO_URL}
 * (per esempio {@code mongodb://localhost:27017}, senza password; utente e
 * password, se servono, in {@code DEER_TEST_MONGO_USER} e
 * {@code DEER_TEST_MONGO_PASSWORD}). Crea un database dal nome casuale e lo
 * toglie alla fine.
 */
@EnabledIfEnvironmentVariable(named = "DEER_TEST_MONGO_URL", matches = ".+")
class MongoIntegrationTest {

    @Test
    void navigaLeggeScriveIndicizzaEdEsportaSuUnServerVero() throws Exception {
        String db = "deer_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String user = System.getenv().getOrDefault("DEER_TEST_MONGO_USER", "");
        String pw = System.getenv().getOrDefault("DEER_TEST_MONGO_PASSWORD", "");
        ConnectionProfile profile = MongoPluginTest.profile("", db, user, System.getenv("DEER_TEST_MONGO_URL"),
                Map.of());
        try (Secret secret = Secret.of(pw);
                DocumentStore s = (DocumentStore) new MongoPlugin().open(profile, secret)) {
            try {
                assertTrue(s.serverVersion().startsWith("MongoDB"));
                DocumentDialect d = s.dialect();
                s.execute(db, d.parse("db.ordini.insertMany([{n: 1, stato: 'aperto'}, {n: 2, stato: 'chiuso'},"
                        + " {n: 3, stato: 'aperto', big: NumberLong(9)}])"));
                assertTrue(s.databases().contains(db));
                assertEquals("ordini", s.collections(db).getFirst().name());
                DocumentResult r = s.execute(db, d.find("ordini", "{stato: 'aperto'}", "{_id: 0, n: 1}", "{n: -1}",
                        0, 0));
                assertEquals(2, r.documents().size());
                assertEquals(3, r.documents().getFirst().fields().get("n"));
                DocumentResult all = s.execute(db, d.find("ordini", "{n: 3}", "", "", 0, 0));
                StoredDocument third = all.documents().getFirst();
                assertEquals(9L, third.fields().get("big"));
                s.execute(db, d.replace("ordini", third, third.json().replace("\"aperto\"", "\"chiuso\"")));
                assertEquals(1, s.execute(db, d.count("ordini", "{stato: 'aperto'}")).affected());
                s.execute(db, d.parse("db.ordini.createIndex({stato: 1})"));
                assertTrue(s.indexes(db, "ordini").stream().anyMatch(i -> i.name().equals("stato_1")));
                assertEquals(2, s.execute(db, d.parse("db.ordini.aggregate([{$match: {stato: 'chiuso'}}])"))
                        .documents().size());
                String partial = "db.ordini.find({n: 3}, {n: 1})";
                StoredDocument shown = s.execute(db, d.parse(partial)).documents().getFirst();
                assertEquals(ResultOrigin.PARTIAL, d.origin(d.parse(partial)));
                assertEquals(9L, s.execute(db, d.findOriginal("ordini", shown)).documents().getFirst().fields()
                        .get("big"));
                List<StoredDocument> exported = new ArrayList<>();
                assertEquals(3, s.stream(db, d.find("ordini", "", "", "", 0, 0), exported::add, () -> false));
                s.execute(db, d.delete("ordini", third));
                assertEquals(2, s.execute(db, d.count("ordini", "")).affected());
            } finally {
                try (MongoClient c = MongoClients.create(MongoPlugin.settings(profile, secret))) {
                    c.getDatabase(db).drop();
                }
            }
        }
    }
}
