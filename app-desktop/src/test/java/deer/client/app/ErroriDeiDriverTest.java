package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.nosql.DocumentDialect;
import deer.client.db.nosql.KeyValueDialect;
import deer.client.db.nosql.NoSqlPlugin;
import deer.client.engine.PluginRegistry;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** Gli errori che nascono nei driver nella lingua dell'interfaccia; il messaggio resta italiano. */
class ErroriDeiDriverTest {
    @AfterEach
    void ripristina() {
        I18n.init("it");
    }

    private static NoSqlPlugin noSql(String id) {
        return ServiceLoader.load(NoSqlPlugin.class).stream().map(ServiceLoader.Provider::get)
                .filter(p -> p.id().equals(id)).findFirst().orElseThrow();
    }

    /** La sintassi di un driver senza un server: l'app la prende dalla connessione, qui per nome. */
    private static Object dialect(String type) throws ReflectiveOperationException {
        var constructor = Class.forName("deer.client.driver." + type).getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static DatabasePlugin sql(String id) {
        return PluginRegistry.load().all().stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow();
    }

    private static ConnectionProfile profile(String driver, String url) {
        return new ConnectionProfile("id", "x", driver, "", 0, "", "", url, Map.of(), Environment.DEV, "", false,
                true, false);
    }

    /** Il messaggio italiano dell'errore e quello mostrato nella lingua. */
    private static List<String> said(String lang, Executable action) {
        I18n.init(lang);
        Throwable e = assertThrows(Exception.class, action);
        return List.of(e.getMessage(), Fx.message(e));
    }

    @Test
    void iComandiMongoRifiutatiDiconoAncheLaParteDelComandoNellaLingua() throws Exception {
        DocumentDialect d = (DocumentDialect) dialect("mongodb.MongoDialect");
        assertEquals(List.of("Filtro: atteso un documento {…}", "Filter: expected a document {…}"),
                said("en", () -> d.parse("db.a.find([1])")));
        assertEquals(List.of("updateOne: manca l'argomento 2", "updateOne: Argument 2 fehlt"),
                said("de", () -> d.parse("db.a.updateOne({})")));
        assertEquals(List.of("Un indice ha almeno una chiave, per esempio {\"campo\": 1}",
                "Un index a au moins une clé, par exemple {\"campo\": 1}"),
                said("fr", () -> d.createIndex("a", "{}", "")));
    }

    @Test
    void iRifiutiDellaConsoleRedisSeguonoLaLinguaEIlTestoRestaItaliano() throws Exception {
        KeyValueDialect d = (KeyValueDialect) dialect("redis.RedisDialect");
        I18n.init("es");
        List<String> command = List.of("BLPOP", "k", "0");
        assertEquals("BLPOP espera datos y dejaría bloqueada la conexión: se ejecuta desde redis-cli",
                ExplanationTexts.text(d.unsupportedReason(command).orElseThrow()));
        assertEquals("BLPOP aspetta dati e terrebbe ferma la connessione: si esegue da redis-cli",
                d.unsupported(command).orElseThrow());
        for (List<String> c : List.of(List.of("AUTH", "x"), List.of("ACL", "SETUSER", "a"), List.of("SELECT", "1"),
                List.<String>of(), List.of("GET", "x"))) {
            assertEquals(d.unsupported(c), d.unsupportedReason(c).map(r -> r.message()), c.toString());
        }
    }

    @Test
    void gliErroriDiIndirizzoSeguonoLaLinguaSenzaPassword() {
        for (String id : List.of("mongodb", "redis")) {
            List<String> texts = said("en", () -> noSql(id).open(profile(id, id + "://ada:segretissima@h/0"), null));
            assertEquals("The address contains a password: remove it and type it in the Password field, which saves "
                    + "it in the system credential store", texts.get(1));
            assertTrue(texts.stream().noneMatch(t -> t.contains("segretissima")), texts.toString());
        }
    }

    @Test
    void gliErroriDeiDriverSqlSeguonoLaLingua() {
        for (String id : List.of("sqlite", "h2", "duckdb")) {
            List<String> texts = said("pt", () -> sql(id).jdbcUrl(profile(id, "")));
            assertTrue(texts.get(0).startsWith("Indica il file del database "), texts.toString());
            assertTrue(texts.get(1).startsWith("Indique o arquivo do banco de dados "), texts.toString());
        }
        assertEquals("The generic JDBC driver needs the URL typed by hand",
                said("en", () -> sql("generic").jdbcUrl(profile("generic", ""))).get(1));
    }
}
