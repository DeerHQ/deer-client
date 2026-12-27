package deer.client.engine;

import deer.client.core.Secret;
import java.util.ArrayList;
import java.util.List;

/**
 * I segreti di una strada di rete, solo in memoria: la password SSH o la
 * passphrase del server del tunnel, una per ogni jump host (nell'ordine) e la
 * password del proxy. Un segreto vuoto vuol dire che non serve. Chi li crea
 * li chiude dopo l'apertura.
 *
 * @param ssh il segreto del server SSH del tunnel
 * @param jumps i segreti dei jump host, nell'ordine; quelli che mancano valgono vuoti
 * @param proxy la password del proxy
 */
public record RouteSecrets(Secret ssh, List<Secret> jumps, Secret proxy) implements AutoCloseable {
    public RouteSecrets {
        ssh = ssh == null ? Secret.of("") : ssh;
        jumps = jumps == null ? List.of() : List.copyOf(jumps);
        proxy = proxy == null ? Secret.of("") : proxy;
    }

    /** Nessun segreto. */
    public static RouteSecrets none() {
        return new RouteSecrets(null, List.of(), null);
    }

    /** Solo il segreto SSH del tunnel, come prima dei jump host e dei proxy con password. */
    public static RouteSecrets ofSsh(Secret ssh) {
        return new RouteSecrets(ssh, List.of(), null);
    }

    /** Il segreto del jump host numero {@code n}, vuoto se non c'è. */
    char[] jump(int n) {
        return n < jumps.size() ? jumps.get(n).chars() : new char[0];
    }

    /** Copie dei segreti dei jump host, per chi le tiene finché la strada è aperta. */
    List<char[]> jumpCopies(int count) {
        List<char[]> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(jump(i));
        }
        return out;
    }

    @Override
    public void close() {
        ssh.close();
        jumps.forEach(Secret::close);
        proxy.close();
    }

    @Override
    public String toString() {
        return "RouteSecrets[***]";
    }
}
