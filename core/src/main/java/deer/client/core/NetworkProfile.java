package deer.client.core;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.Objects;
import java.util.UUID;

/**
 * Una configurazione di rete con un nome (tunnel SSH, jump host, proxy) che
 * più connessioni usano insieme: cambiarla cambia la strada di tutte. I
 * segreti (password SSH, passphrase, password del proxy) stanno
 * nell'archivio credenziali sotto chiavi che cominciano con
 * {@link #secretScope()}.
 *
 * @param id identificatore stabile
 * @param name nome mostrato
 * @param ssh tunnel SSH, con i suoi jump host
 * @param proxy proxy
 */
public record NetworkProfile(String id, String name, SshSettings ssh, ProxySettings proxy) {
    @JsonCreator
    public NetworkProfile {
        Objects.requireNonNull(id, "id");
        name = name == null || name.isBlank() ? "Rete" : name.strip();
        ssh = ssh == null ? SshSettings.NONE : ssh;
        proxy = proxy == null ? ProxySettings.NONE : proxy;
    }

    /** Un profilo di rete nuovo, vuoto, con un identificatore casuale. */
    public static NetworkProfile create(String name) {
        return new NetworkProfile(UUID.randomUUID().toString(), name, SshSettings.NONE, ProxySettings.NONE);
    }

    /** Il prefisso delle chiavi dei suoi segreti nell'archivio credenziali. */
    public String secretScope() {
        return "net:" + id;
    }
}
