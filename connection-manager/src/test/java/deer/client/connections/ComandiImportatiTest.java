package deer.client.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionCommand;
import deer.client.core.ConnectionHooks;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.NetworkProfile;
import deer.client.core.ProxySettings;
import deer.client.core.SshSettings;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Comandi della shell e profili di rete in un file importato: si mostrano,
 * si tolgono per default, e l'approvazione non arriva mai con il file.
 */
class ComandiImportatiTest {
    private static ConnectionProfile withCommands() {
        var hooks = new ConnectionHooks(ConnectionCommand.of("vpn up"), ConnectionCommand.of("vpn down"),
                ConnectionCommand.of("op read op://x/y"));
        return ConnectionProfile.create("c", "postgresql").withOptions(ConnectionOptions.DEFAULTS.withHooks(hooks)
                .withNetworkProfile("rete-altrui"));
    }

    @Test
    void iComandiSiMostranoESiTolgonoPerDefault() {
        var c = ConnectionImport.inspect(List.of(withCommands()), id -> true).getFirst();
        var f = c.findings().stream().filter(x -> x.field() == ConnectionImport.Field.SHELL_COMMANDS).findFirst()
                .orElseThrow();
        assertEquals(List.of("BEFORE_CONNECT: vpn up", "AFTER_DISCONNECT: vpn down", "PASSWORD: op read op://x/y"),
                f.values());
        assertFalse(c.stripped().options().hooks().any());
        assertEquals("", c.stripped().options().networkProfile());
        assertTrue(c.kept().options().hooks().any(), "tenuti solo se l'utente lo sceglie");
        assertEquals("", c.kept().options().networkProfile(), "il profilo di rete di un altro computer non vale");
    }

    @Test
    void lApprovazioneVaPerImprontaENonSiRicavaDalProfilo(@TempDir Path dir) throws IOException {
        var approvals = new CommandApprovals(dir);
        approvals.load();
        ConnectionProfile p = withCommands();
        assertFalse(approvals.approved(ConnectionCommand.Kind.BEFORE_CONNECT, p.id(), "vpn up"));
        approvals.approve(ConnectionCommand.Kind.BEFORE_CONNECT, p.id(), "vpn up");
        assertTrue(approvals.approved(ConnectionCommand.Kind.BEFORE_CONNECT, p.id(), "vpn up"),
                "vale subito, anche prima di scriverla");
        approvals.save();
        var again = new CommandApprovals(dir);
        again.load();
        assertTrue(again.approved(ConnectionCommand.Kind.BEFORE_CONNECT, p.id(), "vpn up"));
        assertFalse(again.approved(ConnectionCommand.Kind.BEFORE_CONNECT, p.id(), "vpn up --tutto"),
                "un testo cambiato si chiede di nuovo");
        assertFalse(again.approved(ConnectionCommand.Kind.PASSWORD, p.id(), "vpn up"), "un altro uso pure");
        assertFalse(again.approved(ConnectionCommand.Kind.BEFORE_CONNECT, "altra", "vpn up"), "un'altra connessione pure");
        again.revoke(ConnectionCommand.Kind.BEFORE_CONNECT, p.id(), "vpn up");
        assertFalse(again.approved(ConnectionCommand.Kind.BEFORE_CONNECT, p.id(), "vpn up"));
    }

    @Test
    void ilProfiloDiReteSostituisceSshEProxyEHaLeSueChiavi(@TempDir Path dir) throws IOException {
        var store = new NetworkProfileStore(dir);
        store.load();
        var net = new NetworkProfile("n1", "Ufficio", new SshSettings(true, "bastione", 22, "ada",
                SshSettings.SshAuth.AGENT, "", false), new ProxySettings(true, "proxy", 3128,
                        ProxySettings.ProxyType.HTTP, "u", true));
        store.keep(net);
        assertEquals(net, store.byId("n1").orElseThrow(), "vale subito, anche prima di scriverlo");
        store.save();
        var reload = new NetworkProfileStore(dir);
        reload.load();
        assertEquals(net, reload.byId("n1").orElseThrow());
        ConnectionProfile c = ConnectionProfile.create("c", "postgresql")
                .withOptions(ConnectionOptions.DEFAULTS.withNetworkProfile("n1"));
        var r = reload.resolve(c);
        assertEquals("bastione", r.profile().options().ssh().host());
        assertEquals(ProxySettings.ProxyType.HTTP, r.profile().options().proxy().type());
        assertEquals("net:n1:ssh", r.keys().ssh());
        assertEquals("net:n1:proxy", r.keys().proxy());
        assertEquals(List.of(c), NetworkProfileStore.users("n1", List.of(c, ConnectionProfile.create("d", "x"))));
        reload.drop("n1");
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> reload.resolve(c),
                "senza il profilo di rete non si apre per un'altra strada");
        var own = reload.resolve(ConnectionProfile.create("e", "x"));
        assertTrue(own.keys().ssh().startsWith("ssh:"));
        assertEquals(own.keys().ssh() + ":jump:0", own.keys().jump(0));
    }
}
