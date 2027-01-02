package deer.client.analysis.send;

import java.util.List;

/**
 * Dove un'attività può inviare i suoi file. Non contiene segreti: la password sta nell'archivio delle
 * credenziali con la chiave {@link #secretKey()}.
 *
 * @param name il nome, unico
 * @param kind posta (SMTP) o SFTP
 * @param host il server
 * @param port la porta, 0 per quella di sempre
 * @param user l'utente, vuoto per un server di posta senza accesso
 * @param implicitTls per la posta, TLS dall'inizio (porta 465) invece di STARTTLS
 * @param from il mittente della posta
 * @param recipients i destinatari della posta
 * @param directory la cartella sul server SFTP
 * @param privateKey il file della chiave privata SFTP, vuoto per la password
 * @param enabled spenta finché l'utente non l'accende
 */
public record SendDestination(String name, Kind kind, String host, int port, String user, boolean implicitTls,
        String from, List<String> recipients, String directory, String privateKey, boolean enabled) {

    public enum Kind { MAIL, SFTP }

    public SendDestination {
        name = name == null ? "" : name.strip();
        kind = kind == null ? Kind.MAIL : kind;
        host = host == null ? "" : host.strip();
        user = user == null ? "" : user.strip();
        from = from == null ? "" : from.strip();
        recipients = recipients == null ? List.of() : List.copyOf(recipients);
        directory = directory == null ? "" : directory.strip();
        privateKey = privateKey == null ? "" : privateKey.strip();
    }

    public int effectivePort() {
        return port > 0 ? port : kind == Kind.SFTP ? 22 : implicitTls ? 465 : 587;
    }

    public String secretKey() {
        return "send:" + name;
    }

    /** A chi arriva, da mostrare prima di creare il passo. */
    public String target() {
        return kind == Kind.MAIL ? String.join(", ", recipients)
                : user + "@" + host + ":" + (directory.isEmpty() ? "." : directory);
    }
}
