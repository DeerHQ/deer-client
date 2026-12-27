package deer.client.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Un comando della shell legato a una connessione: prima di aprirla (per
 * esempio per accendere una VPN o un port-forward), dopo averla chiusa, o
 * per leggere la password dal suo standard output.
 *
 * <p>Il testo del comando si esegue solo dopo che l'utente lo ha visto e
 * approvato, e di nuovo dopo ogni modifica: l'approvazione si ricorda con
 * l'impronta del testo ({@link #fingerprint(Kind, String, String)}) fuori dal profilo, così un
 * file di connessioni importato non porta con sé comandi già approvati.
 *
 * @param command il testo del comando, eseguito dalla shell del sistema; vuoto per nessuno
 * @param timeoutSeconds quanto aspettare il comando; zero per {@link #DEFAULT_TIMEOUT_SECONDS}
 * @param waitHost dove aspettare che una porta si apra dopo il comando; vuoto per {@code 127.0.0.1}
 * @param waitPort la porta da aspettare; zero per non aspettare
 */
public record ConnectionCommand(String command, int timeoutSeconds, String waitHost, int waitPort) {
    /** Nessun comando. */
    public static final ConnectionCommand NONE = new ConnectionCommand("", 0, "", 0);

    /** Il tempo massimo predefinito, in secondi. */
    public static final int DEFAULT_TIMEOUT_SECONDS = 30;

    /** Il tempo massimo che si può chiedere, in secondi. */
    public static final int MAX_TIMEOUT_SECONDS = 3600;

    /** A che cosa serve un comando: l'approvazione vale per un uso solo. */
    public enum Kind {
        /** Prima di aprire la connessione. */
        BEFORE_CONNECT,
        /** Dopo aver chiuso la connessione. */
        AFTER_DISCONNECT,
        /** Legge la password dallo standard output. */
        PASSWORD
    }

    public ConnectionCommand {
        command = command == null ? "" : command.strip();
        waitHost = Strings.clean(waitHost);
        if (timeoutSeconds < 0 || timeoutSeconds > MAX_TIMEOUT_SECONDS) {
            throw new IllegalArgumentException("tempo del comando fuori intervallo: " + timeoutSeconds);
        }
        if (waitPort < 0 || waitPort > 65_535) {
            throw new IllegalArgumentException("porta da aspettare fuori intervallo: " + waitPort);
        }
    }

    /** Un comando con il tempo predefinito e senza porta da aspettare. */
    public static ConnectionCommand of(String command) {
        return new ConnectionCommand(command, 0, "", 0);
    }

    /** Vero se c'è un comando da eseguire. */
    public boolean present() {
        return !command.isEmpty();
    }

    /** Il tempo massimo effettivo, in secondi. */
    public int effectiveTimeoutSeconds() {
        return timeoutSeconds == 0 ? DEFAULT_TIMEOUT_SECONDS : timeoutSeconds;
    }

    /** Dove aspettare la porta: {@link #waitHost()}, o {@code 127.0.0.1}. */
    public String effectiveWaitHost() {
        return waitHost.isEmpty() ? "127.0.0.1" : waitHost;
    }

    /**
     * L'impronta SHA-256 di un comando approvato: dipende dalla connessione,
     * dall'uso e dal testo esatto, così cambiare una lettera chiede di nuovo.
     *
     * @param kind l'uso
     * @param scope chi possiede il comando, di solito l'id della connessione
     * @param command il testo
     * @return l'impronta in esadecimale minuscolo
     */
    public static String fingerprint(Kind kind, String scope, String command) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            String text = kind.name() + "\n" + (scope == null ? "" : scope) + "\n"
                    + (command == null ? "" : command.strip());
            return HexFormat.of().formatHex(sha.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 non disponibile", e);
        }
    }
}
