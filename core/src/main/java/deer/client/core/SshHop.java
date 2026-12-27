package deer.client.core;

/**
 * Un server SSH intermedio (jump host) prima del server SSH del tunnel, con
 * la sua autenticazione. Password e passphrase stanno nell'archivio
 * credenziali, mai qui.
 *
 * @param host server SSH intermedio
 * @param port porta SSH, 22 se zero
 * @param user utente SSH
 * @param auth password, chiave privata o agente SSH
 * @param privateKey file della chiave privata, per {@link SshSettings.SshAuth#KEY}
 * @param saveSecret vero se password o passphrase vanno salvate nell'archivio del sistema
 */
public record SshHop(String host, int port, String user, SshSettings.SshAuth auth, String privateKey,
        boolean saveSecret) {
    public SshHop {
        host = Strings.clean(host);
        user = Strings.clean(user);
        privateKey = Strings.clean(privateKey);
        auth = auth == null ? SshSettings.SshAuth.PASSWORD : auth;
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("porta SSH fuori intervallo: " + port);
        }
    }

    /** La porta effettiva: {@link #port()}, o 22 se è zero. */
    public int effectivePort() {
        return port == 0 ? 22 : port;
    }

    /** Vero se l'autenticazione vuole un segreto (password o passphrase). */
    public boolean needsSecret() {
        return auth != SshSettings.SshAuth.AGENT;
    }

    /** Le impostazioni di un tunnel verso questo server, per aprirne la sessione. */
    public SshSettings asSettings() {
        return new SshSettings(true, host, port, user, auth, privateKey, saveSecret);
    }
}
