package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Con il keep-alive acceso la prima lettura dopo una pausa non prova la
 * connessione un'altra volta: il keep-alive l'ha appena trovata viva.
 * Una modifica, o una sessione senza keep-alive, la prova come prima.
 */
class KeepAliveValidazioneTest {
    @TempDir
    Path dir;

    private DatabaseSession open(String name, int keepAlive) throws Exception {
        ConnectionProfile p = new ConnectionProfile("k", name, "h2", "", 0, "", "sa",
                "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1", Map.of(), Environment.DEV, "", false, true, false,
                ConnectionOptions.DEFAULTS.withKeepAlive(keepAlive, true));
        DatabaseSession s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(p, null);
        s.validateAfterIdle(Duration.ofMillis(200));
        s.execute("CREATE TABLE IF NOT EXISTS t (id INT)", ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS);
        return s;
    }

    private static void read(DatabaseSession s) throws Exception {
        s.execute("SELECT COUNT(*) FROM t", ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS);
    }

    /**
     * Il giro del keep-alive è di un minuto, così il timer non parte durante
     * la prova: la risposta del keep-alive la dà {@link DatabaseSession#ping()},
     * la stessa prova del timer. Con il timer a un secondo la prova dipendeva
     * da quando il timer partiva rispetto alle pause, e a volte falliva.
     */
    @Test
    void conIlKeepAliveLaLetturaDopoUnaPausaNonProvaLaConnessione() throws Exception {
        try (DatabaseSession s = open("conka", 60)) {
            s.ping().get(30, TimeUnit.SECONDS);
            int before = s.validations();
            Thread.sleep(500);
            read(s);
            assertEquals(before, s.validations(), "nessuna prova in più per la lettura");
            Thread.sleep(500);
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS);
            assertEquals(before + 1, s.validations(), "una modifica la prova sempre");
        }
    }

    @Test
    void senzaUnaRispostaDelKeepAliveLaLetturaDopoUnaPausaProvaLaConnessione() throws Exception {
        try (DatabaseSession s = open("conkamuto", 60)) {
            int before = s.validations();
            Thread.sleep(500);
            read(s);
            assertEquals(before + 1, s.validations(), "il keep-alive non ha ancora risposto");
        }
    }

    @Test
    void senzaKeepAliveLaLetturaDopoUnaPausaProvaLaConnessione() throws Exception {
        try (DatabaseSession s = open("senzaka", 0)) {
            int before = s.validations();
            Thread.sleep(500);
            read(s);
            assertEquals(before + 1, s.validations());
        }
    }
}
