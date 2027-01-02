package deer.client.connections;

import deer.client.core.ConnectionProfile;
import deer.client.core.NetworkProfile;
import deer.client.core.SshSettings;
import java.util.ArrayList;
import java.util.List;

/**
 * Le chiavi dei segreti nell'archivio credenziali. Una connessione ha la
 * password del database, e la sua strada di rete (se non usa un profilo di
 * rete) ha il segreto SSH, uno per jump host e la password del proxy; un
 * profilo di rete ha i segreti della sua strada sotto il suo prefisso.
 *
 * <p>Le chiavi già usate prima ({@code connection:<id>}, {@code ssh:<id>})
 * non cambiano.
 */
public final class CredentialKeys {
    private CredentialKeys() {}

    /**
     * Le chiavi dei segreti di una strada di rete.
     *
     * @param ssh il segreto SSH del server del tunnel
     * @param proxy la password del proxy
     * @param jumpPrefix il prefisso delle chiavi dei jump host, seguito dal numero (da zero)
     */
    public record RouteKeys(String ssh, String proxy, String jumpPrefix) {
        /** La chiave del segreto del jump host numero {@code n}, da zero. */
        public String jump(int n) {
            return jumpPrefix + n;
        }

        /** Tutte le chiavi, per una strada con {@code hops} jump host. */
        public List<String> all(int hops) {
            List<String> out = new ArrayList<>(List.of(ssh, proxy));
            for (int i = 0; i < hops; i++) {
                out.add(jump(i));
            }
            return out;
        }
    }

    /** La chiave del gettone di rinnovo dell'accesso aziendale. */
    public static String signInToken(String profileId) {
        return "signin-token:" + profileId;
    }

    /** La chiave della password del wallet, un segreto a parte dalla password del database. */
    public static String wallet(String profileId) {
        return "wallet:" + profileId;
    }

    /** La chiave del segreto dell'applicazione. */
    public static String signInSecret(String profileId) {
        return "signin-secret:" + profileId;
    }

    /** La chiave dell'accesso a un servizio collegato alla connessione: {@code analytics} o {@code reports}. */
    public static String service(String service, String profileId) {
        return "service-" + service + ":" + profileId;
    }

    /** Le chiavi della strada propria di una connessione. */
    public static RouteKeys forConnection(ConnectionProfile p) {
        return new RouteKeys(p.sshCredentialKey(), "proxy:" + p.id(), p.sshCredentialKey() + ":jump:");
    }

    /** Le chiavi della strada di un profilo di rete. */
    public static RouteKeys forNetwork(NetworkProfile n) {
        String scope = n.secretScope();
        return new RouteKeys(scope + ":ssh", scope + ":proxy", scope + ":ssh:jump:");
    }

    /** Ogni chiave che una connessione può avere nell'archivio: password e strada propria. */
    public static List<String> all(ConnectionProfile p) {
        List<String> out = new ArrayList<>();
        out.add(p.credentialKey());
        out.add(signInToken(p.id()));
        out.add(signInSecret(p.id()));
        out.add(service("analytics", p.id()));
        out.add(service("reports", p.id()));
        out.add(service("keystore", p.id()));
        out.add(wallet(p.id()));
        out.addAll(forConnection(p).all(hops(p.options().ssh())));
        return out;
    }

    /** Ogni chiave che un profilo di rete può avere nell'archivio. */
    public static List<String> all(NetworkProfile n) {
        return forNetwork(n).all(hops(n.ssh()));
    }

    private static int hops(SshSettings ssh) {
        return ssh.jumpHosts().size();
    }
}
