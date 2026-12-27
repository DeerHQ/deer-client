package deer.client.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Riconosce le credenziali scritte in chiaro dove non devono stare: dentro un
 * URL di connessione scritto a mano e tra le proprietà del driver. Un profilo
 * si salva in {@code connections.json} e si esporta in file che si scambiano:
 * la password va nel suo campo, che finisce nell'archivio delle credenziali
 * del sistema.
 *
 * <p>Il controllo è lo stesso per chi salva, per chi importa e per chi
 * esporta, e non distingue maiuscole e minuscole.
 */
public final class ClearSecrets {
    /** Le parole che, dentro il nome di un parametro o di una proprietà, dicono che il valore è un segreto. */
    private static final List<String> WORDS = List.of("password", "passwd", "pwd", "passphrase", "secret",
            "accesstoken", "apikey");

    private static final String WORD = "(?:password|passwd|pwd|passphrase|secret|access[_-]?token|api[_-]?key)";

    /** {@code ;password=x}, {@code ?Password=x}, {@code &trustStorePassword=x}: un parametro con un valore. */
    private static final Pattern PARAMETER = Pattern.compile(
            "(?i)[a-z0-9_.-]*" + WORD + "[a-z0-9_.-]*\\s*=\\s*[^;&\\s)]");

    /** {@code //utente:password@server}. */
    private static final Pattern AUTHORITY = Pattern.compile("//[^/@?#;\\s]*:[^/@?#;\\s]+@");

    /** {@code :utente/password@}, con le credenziali prima del server. */
    private static final Pattern SLASH_PAIR = Pattern.compile(":[^:/@?;=&\\s]+/[^/@?;=&\\s]+@");

    /** {@code :utente:password@}, senza le due barre. */
    private static final Pattern COLON_PAIR = Pattern.compile(":[^:/@?;=&\\s\\[\\]]+:[^:/@?;=&\\s\\[\\]]+@");

    private ClearSecrets() {}

    /**
     * Vero se l'URL porta con sé una password o un altro segreto: un parametro
     * il cui nome contiene {@code password}, {@code pwd}, {@code secret} e
     * simili, oppure utente e password prima del server ({@code //u:p@},
     * {@code :u/p@}, {@code :u:p@}).
     */
    public static boolean inUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        return PARAMETER.matcher(url).find() || AUTHORITY.matcher(url).find() || SLASH_PAIR.matcher(url).find()
                || COLON_PAIR.matcher(url).find();
    }

    /**
     * Un indirizzo da ripetere in un messaggio: senza ciò che sta davanti a {@code @}, dove stanno utente
     * e password, e senza parametri. Nel dubbio toglie di più.
     */
    public static String hide(String url) {
        if (url == null) {
            return "";
        }
        return url.replaceFirst("(?s)^([^:/?#@]*://)?.*@", "$1***@").replaceFirst("(?s)[?#].*", "?…");
    }

    /** Vero se il nome di una proprietà dice che il valore è un segreto: {@code password}, {@code sslpassword}… */
    public static boolean isSecretProperty(String key) {
        if (key == null) {
            return false;
        }
        String k = key.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        return WORDS.stream().anyMatch(k::contains);
    }

    /** I nomi delle proprietà che portano un segreto, nell'ordine in cui compaiono; quelle vuote non contano. */
    public static List<String> secretProperties(Map<String, String> properties) {
        List<String> out = new ArrayList<>();
        if (properties != null) {
            properties.forEach((k, v) -> {
                if (isSecretProperty(k) && v != null && !v.isBlank()) {
                    out.add(k);
                }
            });
        }
        return out;
    }

    /** Le proprietà senza quelle che portano un segreto. */
    public static Map<String, String> withoutSecretProperties(Map<String, String> properties) {
        Map<String, String> out = new LinkedHashMap<>();
        if (properties != null) {
            properties.forEach((k, v) -> {
                if (!isSecretProperty(k)) {
                    out.put(k, v);
                }
            });
        }
        return out;
    }

    /** Vero se il profilo ha un segreto in chiaro nell'URL o tra le proprietà. */
    public static boolean in(ConnectionProfile profile) {
        return inUrl(profile.customUrl()) || !secretProperties(profile.properties()).isEmpty();
    }

    /**
     * Il profilo senza segreti in chiaro: le proprietà segrete si tolgono, e
     * un URL che porta una password si svuota (non c'è un modo sicuro di
     * togliere solo quella da ogni forma di URL).
     */
    public static ConnectionProfile strip(ConnectionProfile p) {
        if (!in(p)) {
            return p;
        }
        return new ConnectionProfile(p.id(), p.name(), p.driverId(), p.host(), p.port(), p.database(), p.user(),
                inUrl(p.customUrl()) ? "" : p.customUrl(), withoutSecretProperties(p.properties()), p.environment(),
                p.folder(), p.readOnly(), p.autoCommit(), p.savePassword(), p.options());
    }
}
