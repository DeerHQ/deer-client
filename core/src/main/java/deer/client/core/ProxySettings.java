package deer.client.core;

/**
 * Un proxy tra il client e il server (o il server SSH, se c'è un tunnel):
 * SOCKS 5 o HTTP {@code CONNECT}, con utente e password facoltativi. La
 * password non sta qui: è nell'archivio credenziali.
 *
 * @param enabled vero se la connessione passa dal proxy
 * @param host indirizzo del proxy
 * @param port porta del proxy; zero per quella predefinita del tipo
 * @param type SOCKS 5 o HTTP
 * @param user utente del proxy, vuoto per nessuna autenticazione
 * @param saveSecret vero se la password del proxy va salvata nell'archivio del sistema
 */
public record ProxySettings(boolean enabled, String host, int port, ProxyType type, String user,
        boolean saveSecret) {
    /** Nessun proxy. */
    public static final ProxySettings NONE = new ProxySettings(false, "", 0);

    /** Il tipo di proxy. */
    public enum ProxyType {
        /** SOCKS 5, con l'autenticazione utente e password del RFC 1929. */
        SOCKS5,
        /** HTTP con il metodo {@code CONNECT}, con l'autenticazione Basic. */
        HTTP
    }

    public ProxySettings {
        host = Strings.clean(host);
        user = Strings.clean(user);
        type = type == null ? ProxyType.SOCKS5 : type;
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("porta del proxy fuori intervallo: " + port);
        }
    }

    /** Un proxy SOCKS 5 senza autenticazione. */
    public ProxySettings(boolean enabled, String host, int port) {
        this(enabled, host, port, ProxyType.SOCKS5, "", false);
    }

    /**
     * La porta effettiva.
     *
     * @return {@link #port()}, o 1080 per SOCKS e 3128 per HTTP se è zero
     */
    public int effectivePort() {
        if (port != 0) {
            return port;
        }
        return type == ProxyType.HTTP ? 3128 : 1080;
    }

    /** Vero se il proxy chiede utente e password. */
    public boolean authenticated() {
        return !user.isEmpty();
    }
}
