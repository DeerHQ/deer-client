package deer.client.platform.common;

import java.util.HexFormat;
import java.util.regex.Pattern;

/** Regole comuni sulle chiavi e sulla codifica dei segreti negli archivi del sistema. */
public final class Keys {
    /** Nome del servizio con cui Deer Client registra le proprie credenziali. */
    public static final String SERVICE = "deer-client";
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9:._-]{1,200}");

    private Keys() {}

    /**
     * Controlla che una chiave contenga solo caratteri sicuri: le chiavi
     * finiscono nei comandi degli strumenti di sistema.
     */
    public static String check(String key) {
        if (key == null || !SAFE.matcher(key).matches()) {
            throw new IllegalArgumentException("Chiave di credenziale non valida");
        }
        return key;
    }

    /** Codifica il segreto in esadecimale: niente problemi di quoting o di caratteri speciali. */
    public static String encode(char[] secret) {
        byte[] bytes = new String(secret).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try {
            return HexFormat.of().formatHex(bytes);
        } finally {
            java.util.Arrays.fill(bytes, (byte) 0);
        }
    }

    public static char[] decode(String hex) {
        byte[] bytes = HexFormat.of().parseHex(hex.strip());
        try {
            return new String(bytes, java.nio.charset.StandardCharsets.UTF_8).toCharArray();
        } finally {
            java.util.Arrays.fill(bytes, (byte) 0);
        }
    }
}
