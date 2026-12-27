package deer.client.driver.clickhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.FetchStrategy;
import deer.client.db.FetchStrategy.ServerCursors;
import org.junit.jupiter.api.Test;

/** Come ClickHouse legge le righe di un risultato a pagine. */
class ClickHouseLetturaAPagineTest {
    private final FetchStrategy strategy = new ClickHousePlugin().fetchStrategy();

    @Test
    void laPrimaPaginaArrivaConUnViaggioEIViaggiDopoCrescono() {
        assertEquals(201, strategy.initialFetchSize(200), "una pagina e la riga che dice se ce ne sono altre");
        int max = strategy.maxFetchSize(200, 500);
        assertEquals(2000, max);
        assertEquals(402, strategy.nextFetchSize(200, 201, max));
        assertEquals(2000, strategy.nextFetchSize(200, 1608, max));
        assertEquals(500, strategy.streamFetchSize(500), "l'esportazione usa la scelta dell'utente");
    }

    @Test
    void cursoriLatoServer() {
        assertEquals(ServerCursors.ALWAYS, strategy.serverCursors());
        assertTrue(strategy.serverCursors().active(true), "con l'auto-commit acceso");
        assertTrue(strategy.serverCursors().active(false), "con l'auto-commit spento");
    }

    @Test
    void nessunaProprietaDelDriverInPiu() {
        assertTrue(strategy.driverProperties().isEmpty(), strategy.driverProperties().toString());
    }
}
