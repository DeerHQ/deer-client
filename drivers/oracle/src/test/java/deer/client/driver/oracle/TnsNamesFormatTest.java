package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Explanation;
import deer.client.db.ImportedConnection;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Il tnsnames.ora: forme vere, commenti, alias multipli, liste di indirizzi e testi ostili. */
class TnsNamesFormatTest {
    private final TnsNamesFormat format = new TnsNamesFormat();

    private static final String FILE = """
            # Le connessioni del gruppo
            ORCL =
              (DESCRIPTION =
                (ADDRESS = (PROTOCOL = TCP)(HOST = db1.example.com)(PORT = 1521))
                (CONNECT_DATA =
                  (SERVER = DEDICATED)
                  (SERVICE_NAME = orcl.example.com)
                )
              )

            VECCHIO, VECCHIO.WORLD = (DESCRIPTION=(ADDRESS=(PROTOCOL=tcp)(HOST=db2)(PORT=1526))(CONNECT_DATA=(SID=XE)))

            HA =
             (DESCRIPTION_LIST =
               (FAILOVER = on)
               (DESCRIPTION =
                 (ADDRESS_LIST =
                   (ADDRESS = (PROTOCOL = IPC)(KEY = extproc))
                   (ADDRESS = (PROTOCOL = TCP)(HOST = primario)(PORT = 1521))
                   (ADDRESS = (PROTOCOL = TCP)(HOST = secondario)(PORT = 1521)))
                 (CONNECT_DATA = (SERVICE_NAME = vendite)))
               (DESCRIPTION =
                 (ADDRESS = (PROTOCOL = TCP)(HOST = dr)(PORT = 1521))
                 (CONNECT_DATA = (SERVICE_NAME = vendite))))

            SICURO = (DESCRIPTION = (ADDRESS = (PROTOCOL = TCPS)(HOST = "cloud.example.com")(PORT = 2484))
                (CONNECT_DATA = (SERVICE_NAME = adb_high)))  # commento a fine riga
            """;

    @Test
    void leVociDiventanoConnessioniOracle() throws IOException {
        List<ImportedConnection> list = format.parse(FILE);
        assertEquals(4, list.size(), list.toString());

        ImportedConnection orcl = list.get(0);
        assertEquals("ORCL", orcl.name());
        assertEquals("oracle", orcl.pluginId());
        assertEquals("db1.example.com", orcl.host());
        assertEquals(1521, orcl.port());
        assertEquals("orcl.example.com", orcl.database());
        assertEquals(Map.of(), orcl.properties());
        assertNull(orcl.password());

        ImportedConnection sid = list.get(1);
        assertEquals("VECCHIO", sid.name());
        assertEquals("db2", sid.host());
        assertEquals(1526, sid.port());
        assertEquals("XE", sid.database());
        assertEquals(Map.of(OraclePlugin.SID_PROPERTY, "true"), sid.properties());
        assertTrue(sid.notes().getFirst().message().contains("VECCHIO.WORLD"));

        ImportedConnection ha = list.get(2);
        assertEquals("primario", ha.host(), "il primo indirizzo TCP, saltando IPC");
        assertEquals("vendite", ha.database());
        assertTrue(ha.notes().stream().anyMatch(n -> n.message().contains("4 indirizzi")), ha.notes().toString());

        ImportedConnection tcps = list.get(3);
        assertEquals("cloud.example.com", tcps.host());
        assertEquals(2484, tcps.port());
        assertTrue(tcps.notes().stream().anyMatch(n -> n.message().contains("TCPS")));
    }

    @Test
    void unaVoceMalformataSiSaltaEIlFileContinua() throws IOException {
        String text = """
                ROTTA = (DESCRIPTION = (ADDRESS = (PROTOCOL = TCP)(HOST = h)(PORT = 1521))
                  (CONNECT_DATA = (SERVICE_NAME = s)
                SENZA_SERVIZIO = (DESCRIPTION = (ADDRESS = (PROTOCOL = TCP)(HOST = h)(PORT = 1521)))
                PORTA = (DESCRIPTION = (ADDRESS = (PROTOCOL = TCP)(HOST = h)(PORT = abc))(CONNECT_DATA=(SID=X)))
                IFILE = /opt/oracle/altro.ora
                BUONA = (DESCRIPTION = (ADDRESS = (PROTOCOL = TCP)(HOST = ok)(PORT = 1521))
                  (CONNECT_DATA = (SERVICE_NAME = s)))
                )))
                """;
        var list = format.parse(text);
        assertEquals(1, list.size(), list.toString());
        assertEquals("BUONA", list.getFirst().name());
        List<String> notes = list.getFirst().notes().stream().map(Explanation::message).toList();
        assertTrue(notes.stream().anyMatch(n -> n.startsWith("Voce «ROTTA") && n.contains("saltata")), notes.toString());
        assertTrue(notes.stream().anyMatch(n -> n.contains("SENZA_SERVIZIO")), notes.toString());
        assertTrue(notes.stream().anyMatch(n -> n.contains("abc")), notes.toString());
        assertTrue(notes.stream().anyMatch(n -> n.contains("IFILE")), notes.toString());
    }

    @Test
    void unFileVuotoNonHaVoci() throws IOException {
        assertEquals(List.of(), format.parse(""));
        assertEquals(List.of(), format.parse("   \n# solo commenti\n"));
        assertEquals(List.of(), format.parse(null));
    }

    @Test
    void unTestoOstileDaSempreIOExceptionMaiAltro() {
        String deep = "X = " + "(A = ".repeat(10_000) + "v" + ")".repeat(10_000);
        String[] garbage = {"\u0000\u0001\u0002binarioÿ", "ciao", "A = (", "A = )", "=(((", "))))))", "A = (B)",
                "A = (DESCRIPTION = (ADDRESS = (PROTOCOL = TCP)(HOST = h)))(", deep,
                "A = (B = " + "x".repeat(1_000_000), "N".repeat(TnsNamesFormat.MAX_CONTENT + 1),
                "A, = (DESCRIPTION = (CONNECT_DATA = (SID = X)))", "A = (DESCRIPTION = (ADDRESS = (PROTOCOL = TCP)"
                        + "(HOST = h)(PORT = 1521)))"};
        for (String g : garbage) {
            var e = assertThrows(IOException.class, () -> format.parse(g),
                    () -> g.substring(0, Math.min(40, g.length())));
            assertFalse(e.getMessage().isBlank());
        }
    }

    @Test
    void laPosizioneVieneDaTnsAdminODaOracleHome() {
        Map<String, String> none = Map.of();
        assertTrue(TnsNamesFormat.defaultLocation(none::get).isEmpty());
        Map<String, String> admin = Map.of("TNS_ADMIN", "rete", "ORACLE_HOME", "home");
        assertEquals(Path.of("rete", "tnsnames.ora"), TnsNamesFormat.defaultLocation(admin::get).orElseThrow());
        Map<String, String> home = Map.of("ORACLE_HOME", "oh");
        assertEquals(Path.of("oh", "network", "admin", "tnsnames.ora"),
                TnsNamesFormat.defaultLocation(home::get).orElseThrow());
    }
}
