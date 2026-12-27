package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionCommand;
import deer.client.core.ConnectionHooks;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Explanation;
import deer.client.db.DatabaseException;
import deer.client.drivers.DriverLibrary;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * I comandi della shell di una connessione: prima, dopo, e quello della
 * password; si eseguono solo se approvati. Su un database H2 in memoria con
 * utente e password di prova.
 */
class ComandiConnessioneTest {
    private static final Explanation WHAT = Explanation.of(EngineProblem.HOOK_BEFORE);

    @TempDir
    Path dir;
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private final String db = "comandi-" + java.util.UUID.randomUUID();

    @BeforeEach
    void unixShell() {
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "serve una shell POSIX");
    }

    private ConnectionProfile profile(ConnectionHooks hooks) {
        return new ConnectionProfile("cmd", "comandi", "h2", "", 0, "", "sa",
                "jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", Map.of(), Environment.DEV, "", false, true, false,
                ConnectionOptions.DEFAULTS.withHooks(hooks));
    }

    private ConnectionFactory factory(boolean approve) {
        var f = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        f.setCommandGate((kind, p, command) -> {
            asked.add(kind + " " + command);
            return approve;
        });
        return f;
    }

    private String touch(String name) {
        return "touch '" + dir.resolve(name) + "'";
    }

    @Test
    void iComandiPrimaEDopoSiEseguonoAllaperturaEAllaChiusura() throws Exception {
        var hooks = new ConnectionHooks(ConnectionCommand.of(touch("prima")), ConnectionCommand.of(touch("dopo")),
                null);
        var s = factory(true).openRoute(profile(hooks), null, RouteSecrets.none(), new ConnectAttempt());
        assertTrue(Files.exists(dir.resolve("prima")));
        assertFalse(Files.exists(dir.resolve("dopo")), "il comando dopo aspetta la chiusura");
        s.close();
        assertTrue(Files.exists(dir.resolve("dopo")));
    }

    @Test
    void unComandoNonApprovatoNonSiEsegueELaConnessioneNonSiApre() {
        var hooks = new ConnectionHooks(ConnectionCommand.of(touch("mai")), null, null);
        var e = assertThrows(DatabaseException.class, () -> factory(false).testRoute(profile(hooks), null,
                RouteSecrets.none(), new ConnectAttempt()));
        assertTrue(e.getMessage().contains("approvato"), e.getMessage());
        assertFalse(Files.exists(dir.resolve("mai")));
        var noGate = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        assertThrows(DatabaseException.class, () -> noGate.testRoute(profile(hooks), null, RouteSecrets.none(),
                new ConnectAttempt()));
        assertFalse(Files.exists(dir.resolve("mai")), "senza guardiano nessun comando");
    }

    @Test
    void unComandoCheFallisceMostraIlSuoOutputEFermaLApertura() {
        var hooks = new ConnectionHooks(ConnectionCommand.of("echo 'vpn non disponibile' >&2; exit 3"), null, null);
        var e = assertThrows(DatabaseException.class, () -> factory(true).testRoute(profile(hooks), null,
                RouteSecrets.none(), new ConnectAttempt()));
        assertTrue(e.getMessage().contains("codice 3"), e.getMessage());
        assertTrue(e.getMessage().contains("vpn non disponibile"), e.getMessage());
    }

    @Test
    void ilTempoMassimoFermaUnComandoCheNonFinisce() {
        var c = new ConnectionCommand("sleep 30", 1, "", 0);
        long start = System.nanoTime();
        var e = assertThrows(DatabaseException.class, () -> ShellCommands.run(c, profile(ConnectionHooks.NONE), WHAT));
        assertTrue(e.getMessage().contains("entro 1 s"), e.getMessage());
        assertTrue(System.nanoTime() - start < 10_000_000_000L);
    }

    @Test
    void siAspettaCheLaPortaSiApraEntroIlTempo() throws Exception {
        try (ServerSocket open = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            var ok = new ConnectionCommand("true", 5, "127.0.0.1", open.getLocalPort());
            assertEquals(0, ShellCommands.run(ok, profile(ConnectionHooks.NONE), WHAT).exitCode());
        }
        int closed;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = s.getLocalPort();
        }
        var never = new ConnectionCommand("echo avviato", 1, "127.0.0.1", closed);
        var e = assertThrows(DatabaseException.class, () -> ShellCommands.run(never, profile(ConnectionHooks.NONE),
                WHAT));
        assertTrue(e.getMessage().contains("non si è aperta"), e.getMessage());
        assertTrue(e.getMessage().contains("avviato"), "l'output del comando si mostra");
    }

    @Test
    void laPasswordArrivaDalComandoSenzaLAcapoEApreLaConnessione() throws Exception {
        // H2 crea l'utente con la password della prima apertura.
        var hooks = new ConnectionHooks(null, null, ConnectionCommand.of("printf 'pw-da-comando\\n'"));
        assertArrayEquals("pw-da-comando".toCharArray(), ShellCommands.readSecret(hooks.credentialCommand(),
                profile(hooks)));
        try (var s = factory(true).openRoute(profile(hooks), null, RouteSecrets.none(), new ConnectAttempt())) {
            assertFalse(s.profile().name().isEmpty());
        }
        var wrong = new ConnectionHooks(null, null, ConnectionCommand.of("printf 'altra'"));
        assertThrows(DatabaseException.class, () -> factory(true).testRoute(profile(wrong), null, RouteSecrets.none(),
                new ConnectAttempt()));
        assertTrue(asked.stream().anyMatch(a -> a.startsWith("PASSWORD ")));
    }

    @Test
    void ilComandoDellaPasswordCheFallisceMostraLoStandardErrorMaiLOutput() {
        var c = ConnectionCommand.of("printf 'segreto-parziale'; echo 'non autorizzato' >&2; exit 1");
        var e = assertThrows(DatabaseException.class, () -> ShellCommands.readSecret(c, profile(ConnectionHooks.NONE)));
        assertTrue(e.getMessage().contains("non autorizzato"), e.getMessage());
        assertFalse(e.getMessage().contains("segreto-parziale"), "lo standard output non si mostra mai");
        var empty = ConnectionCommand.of("true");
        assertThrows(DatabaseException.class, () -> ShellCommands.readSecret(empty, profile(ConnectionHooks.NONE)));
    }

    @Test
    void lAmbienteDelComandoHaIDatiDellaConnessioneMaiLaPassword() throws Exception {
        var out = ShellCommands.run(ConnectionCommand.of("env | grep '^DEER_' | sort"), profile(ConnectionHooks.NONE),
                WHAT).output();
        assertTrue(out.contains("DEER_CONNECTION=comandi"), out);
        assertTrue(out.contains("DEER_USER=sa"), out);
        assertFalse(out.toLowerCase(java.util.Locale.ROOT).contains("password"), out);
    }

    @Test
    void lImprontaCambiaConIlTestoLUsoELaConnessione() {
        String a = ConnectionCommand.fingerprint(ConnectionCommand.Kind.BEFORE_CONNECT, "1", "vpn up");
        assertEquals(a, ConnectionCommand.fingerprint(ConnectionCommand.Kind.BEFORE_CONNECT, "1", " vpn up "));
        assertFalse(a.equals(ConnectionCommand.fingerprint(ConnectionCommand.Kind.BEFORE_CONNECT, "1", "vpn up!")));
        assertFalse(a.equals(ConnectionCommand.fingerprint(ConnectionCommand.Kind.AFTER_DISCONNECT, "1", "vpn up")));
        assertFalse(a.equals(ConnectionCommand.fingerprint(ConnectionCommand.Kind.BEFORE_CONNECT, "2", "vpn up")));
        assertEquals(64, a.length());
    }

    @Test
    void suWindowsLaShellHaIlPercorsoIntero() {
        assertEquals("D:\\Win\\System32\\cmd.exe", ShellCommands.windowsShell(java.util.Map.of("SystemRoot", "D:\\Win")));
        assertEquals("C:\\Windows\\System32\\cmd.exe", ShellCommands.windowsShell(java.util.Map.of()));
    }
}
