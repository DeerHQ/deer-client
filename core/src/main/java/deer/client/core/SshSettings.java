package deer.client.core;

import java.util.List;

/**
 * Un tunnel SSH verso il server del database. La password SSH o la
 * passphrase della chiave non stanno qui: sono nell'archivio credenziali
 * sotto {@link ConnectionProfile#sshCredentialKey()}.
 *
 * @param enabled vero se la connessione passa dal tunnel
 * @param host server SSH
 * @param port porta SSH, 22 se zero
 * @param user utente SSH
 * @param auth password, chiave privata o agente SSH
 * @param privateKey file della chiave privata, per {@link SshAuth#KEY}
 * @param saveSecret vero se password o passphrase vanno salvate nell'archivio del sistema
 * @param jumpHosts i server SSH intermedi da attraversare, in ordine, prima di {@code host}; vuota per nessuno
 */
public record SshSettings(boolean enabled, String host, int port, String user, SshAuth auth, String privateKey,
        boolean saveSecret, List<SshHop> jumpHosts) {
    /** Nessun tunnel. */
    public static final SshSettings NONE = new SshSettings(false, "", 0, "", SshAuth.PASSWORD, "", false);

    /** Un tunnel senza jump host. */
    public SshSettings(boolean enabled, String host, int port, String user, SshAuth auth, String privateKey,
            boolean saveSecret) {
        this(enabled, host, port, user, auth, privateKey, saveSecret, List.of());
    }

    /**
     * Come ci si autentica al server SSH. Nel file si scrive con un nome
     * proprio, così {@code connections.json} non contiene mai la parola
     * «password» come valore.
     */
    public enum SshAuth {
        /** Con la password dell'utente SSH. */
        @com.fasterxml.jackson.annotation.JsonProperty("PASSWORD_AUTH")
        PASSWORD,
        /** Con una chiave privata, eventualmente protetta da passphrase. */
        @com.fasterxml.jackson.annotation.JsonProperty("KEY_AUTH")
        KEY,
        /**
         * Con le chiavi dell'agente SSH in esecuzione ({@code SSH_AUTH_SOCK},
         * o la pipe dell'agente OpenSSH su Windows): nessun segreto da chiedere.
         */
        @com.fasterxml.jackson.annotation.JsonProperty("AGENT_AUTH")
        AGENT
    }

    public SshSettings {
        host = Strings.clean(host);
        user = Strings.clean(user);
        privateKey = Strings.clean(privateKey);
        auth = auth == null ? SshAuth.PASSWORD : auth;
        jumpHosts = jumpHosts == null ? List.of() : List.copyOf(jumpHosts);
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("porta SSH fuori intervallo: " + port);
        }
    }

    /**
     * La porta effettiva.
     *
     * @return {@link #port()}, o 22 se è zero
     */
    public int effectivePort() {
        return port == 0 ? 22 : port;
    }

    /**
     * Copia con altri jump host.
     *
     * @param hops i server intermedi, in ordine
     * @return le impostazioni cambiate
     */
    public SshSettings withJumpHosts(List<SshHop> hops) {
        return new SshSettings(enabled, host, port, user, auth, privateKey, saveSecret, hops);
    }
}
