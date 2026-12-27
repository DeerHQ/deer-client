package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExplainedDatabaseException;
import deer.client.drivers.DriverLibrary;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Un driver con la libreria nativa bloccata dal sistema, come SQLite con Smart
 * App Control acceso: l'errore arriva subito e dice il motivo, non allo
 * scadere del tempo come se fosse un server che non risponde.
 */
class LibreriaBloccataTest {
    /** Un driver che fallisce come vuole la prova. */
    public static final class Bloccato implements Driver {
        static volatile Throwable failure;

        @Override
        public Connection connect(String url, Properties info) throws SQLException {
            if (failure instanceof SQLException e) {
                throw e;
            }
            throw (Error) failure;
        }

        @Override
        public boolean acceptsURL(String url) {
            return true;
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
            return new DriverPropertyInfo[0];
        }

        @Override
        public int getMajorVersion() {
            return 1;
        }

        @Override
        public int getMinorVersion() {
            return 0;
        }

        @Override
        public boolean jdbcCompliant() {
            return false;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }
    }

    private static final class ConLibreria implements DatabasePlugin {
        @Override
        public String id() {
            return "bloccato";
        }

        @Override
        public String displayName() {
            return "Prova";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return true;
        }

        @Override
        public SqlFlavor flavor() {
            return SqlFlavor.STANDARD;
        }

        @Override
        public DriverSource driverSource() {
            return new DriverSource.Bundled(Bloccato.class.getName());
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "jdbc:prova:";
        }
    }

    /** Come sqlite-jdbc dalla seconda apertura in poi. */
    @Test
    void unaLibreriaBloccataSiDiceSubitoENonSembraUnServerMuto(@TempDir Path dir) {
        var error = open(dir, new UnsatisfiedLinkError("prova.dll: criterio di controllo delle applicazioni"));
        assertBlocked(error, "prova.dll");
        assertInstanceOf(UnsatisfiedLinkError.class, error.getCause());
    }

    /** Come sqlite-jdbc alla prima apertura. */
    @Test
    void siDiceAncheSeIlDriverLaMetteInUnaSQLException(@TempDir Path dir) {
        var error = new SQLException("Error opening connection");
        error.initCause(new Exception("No native library found for os.name=Prova"));
        assertBlocked(open(dir, error), "os.name=Prova");
    }

    /** Una classe che carica la libreria quando nasce: dalla seconda volta Java dice solo che non è nata. */
    @Test
    void siDiceAncheSeLaClasseDelDriverNonNasce(@TempDir Path dir) {
        var error = new NoClassDefFoundError("Could not initialize class prova.Nativa");
        error.initCause(new ExceptionInInitializerError(
                "Exception java.lang.UnsatisfiedLinkError: prova.dll [in thread \"main\"]"));
        assertBlocked(open(dir, error), "prova.dll");
    }

    @Test
    void unaClasseCheMancaSiDiceSubitoMaNonEUnaLibreriaBloccata(@TempDir Path dir) {
        var error = open(dir, new NoClassDefFoundError("prova/Manca"));
        assertFalse(error instanceof ExplainedDatabaseException, error.getMessage());
        assertTrue(error.getMessage().contains("prova/Manca"), error.getMessage());
    }

    private static void assertBlocked(DatabaseException error, String cause) {
        var explained = assertInstanceOf(ExplainedDatabaseException.class, error);
        assertEquals(EngineProblem.NATIVE_LIBRARY, explained.explanation().code());
        assertTrue(explained.getMessage().contains("driver Prova"), explained.getMessage());
        assertTrue(explained.getMessage().contains(cause), explained.getMessage());
    }

    /** L'errore di un'apertura, che deve arrivare molto prima dello scadere. */
    private static DatabaseException open(Path dir, Throwable failure) {
        Bloccato.failure = failure;
        var profile = new ConnectionProfile("b", "prova", "bloccato", "", 0, dir.resolve("b").toString(), "",
                "", Map.of(), Environment.DEV, "", false, true, false);
        var factory = new ConnectionFactory(new PluginRegistry(List.of(new ConLibreria())),
                new DriverLibrary(dir.resolve("drivers")));
        long start = System.nanoTime();
        var error = assertThrows(DatabaseException.class, () -> factory.open(profile, null));
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertTrue(millis < 5_000, "durata " + millis + " ms");
        return error;
    }
}
