package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class LazyTest {

    @Test
    void nonCostruisceNullaFincheNessunoLoChiede() {
        AtomicInteger made = new AtomicInteger();
        Lazy<StringBuilder> lazy = new Lazy<>(() -> {
            made.incrementAndGet();
            return new StringBuilder();
        });
        List<String> seen = new ArrayList<>();
        lazy.ifBuilt(sb -> seen.add("aggiornato"));
        assertEquals(0, made.get());
        assertFalse(lazy.isBuilt());
        assertTrue(seen.isEmpty());
    }

    @Test
    void costruisceUnaVoltaSolaEPoiAggiorna() {
        AtomicInteger made = new AtomicInteger();
        Lazy<StringBuilder> lazy = new Lazy<>(() -> {
            made.incrementAndGet();
            return new StringBuilder();
        });
        StringBuilder first = lazy.get();
        assertSame(first, lazy.get());
        assertEquals(1, made.get());
        assertTrue(lazy.isBuilt());
        lazy.ifBuilt(sb -> sb.append("x"));
        assertEquals("x", first.toString());
    }
}
