package deer.client.core;

import java.util.regex.Pattern;

/**
 * Riconosce i percorsi che non stanno sul disco di questo computer: i
 * percorsi UNC di Windows ({@code \\server\condivisione\file}) e gli
 * indirizzi con uno schema ({@code http://…}, {@code file://server/…},
 * {@code jar:…}). Un file di codice, come il JAR di un driver, non si carica
 * da lì: chi controlla il server deciderebbe che cosa si esegue.
 *
 * <p>Un'unità di rete con una lettera ({@code Z:\}) o una cartella montata
 * non si distinguono dal nome: restano responsabilità di chi le sceglie.
 */
public final class RemotePaths {
    /** Uno schema di almeno due lettere: una sola è la lettera di un'unità. */
    private static final Pattern SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]+:.*");

    private RemotePaths() {}

    /** Vero se il percorso è UNC o è un indirizzo con uno schema. */
    public static boolean isRemote(String path) {
        if (path == null) {
            return false;
        }
        String p = path.strip();
        if (p.length() >= 2 && isSlash(p.charAt(0)) && isSlash(p.charAt(1))) {
            return true;
        }
        return SCHEME.matcher(p).matches();
    }

    private static boolean isSlash(char c) {
        return c == '/' || c == '\\';
    }
}
