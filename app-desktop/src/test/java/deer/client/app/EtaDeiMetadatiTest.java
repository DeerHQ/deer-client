package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.JsonFileStore;
import deer.client.db.TableInfo;
import deer.client.engine.MetadataCache;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * L'età massima dei metadati scelta nelle preferenze: dal file delle
 * impostazioni alla {@link MetadataCache} del profilo, letta a ogni richiesta.
 */
class EtaDeiMetadatiTest {
    private static final ObjectMapper MAPPER = JsonFileStore.newMapper();

    private static Settings withMinutes(Integer minutes) {
        return Settings.defaults().withConnections(new Settings.Connections(20, false, 90, minutes)).normalized();
    }

    @Test
    void unFileSenzaLEtaUsaDieciMinuti() throws Exception {
        String old = "{\"theme\":\"dark\",\"connections\":{\"connectTimeoutSeconds\":30,\"editorConnection\":false,"
                + "\"historyRetentionDays\":90}}";
        Settings s = MAPPER.readValue(old, Settings.class).normalized();
        assertEquals(10, s.connections().metadataMinutes());
        assertEquals(MetadataCache.MAX_AGE, s.connections().metadataMaxAge());
        assertEquals(Settings.Connections.DEFAULT_METADATA_CACHE_MINUTES, Settings.defaults().connections()
                .metadataMinutes());
    }

    @Test
    void lEtaSceltaSopravviveAlFileEFuoriScalaSiRiporta() throws Exception {
        Settings s = withMinutes(3);
        Settings back = MAPPER.readValue(MAPPER.writeValueAsString(s), Settings.class).normalized();
        assertEquals(s, back);
        assertEquals(Duration.ofMinutes(3), back.connections().metadataMaxAge());
        assertEquals(0, withMinutes(0).connections().metadataMinutes());
        assertEquals(Duration.ZERO, withMinutes(0).connections().metadataMaxAge());
        assertEquals(0, withMinutes(-5).connections().metadataMinutes());
        assertEquals(Settings.Connections.MAX_METADATA_CACHE_MINUTES,
                withMinutes(100_000).connections().metadataMinutes());
        assertEquals(10, withMinutes(null).connections().metadataMinutes());
        assertEquals(10, new Settings.Connections(20, false, 90).metadataMinutes());
    }

    @Test
    void laCacheSegueLePreferenzeAncheDopoEssereStataCreata() {
        AtomicReference<Settings> settings = new AtomicReference<>(withMinutes(10));
        AtomicLong now = new AtomicLong();
        MetadataCache cache = new MetadataCache(now::get, SessionManager.metadataMaxAge(settings::get),
                MetadataCache.MAX_SCHEMAS, MetadataCache.MAX_NODES);
        AtomicInteger reads = new AtomicInteger();
        java.util.function.Supplier<CompletableFuture<List<TableInfo>>> loader = () -> {
            reads.incrementAndGet();
            return CompletableFuture.completedFuture(List.of());
        };
        cache.schemaModel(null, "s", loader);
        now.addAndGet(Duration.ofMinutes(4).toNanos());
        cache.schemaModel(null, "s", loader);
        assertEquals(1, reads.get(), "4 minuti con l'età di 10: dalla cache");

        settings.set(withMinutes(2));
        assertEquals(Duration.ofMinutes(2), cache.maxAge());
        cache.schemaModel(null, "s", loader);
        assertEquals(2, reads.get(), "le preferenze passate a 2 minuti fanno rileggere");

        settings.set(withMinutes(0));
        now.addAndGet(Duration.ofDays(2).toNanos());
        cache.schemaModel(null, "s", loader);
        assertEquals(2, reads.get(), "con 0 non scade mai");

        settings.set(null);
        assertEquals(MetadataCache.MAX_AGE, cache.maxAge());
    }
}
