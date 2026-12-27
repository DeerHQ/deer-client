package deer.client.app.shell;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * L'elenco dei file aperti di recente: il più recente in cima, senza
 * doppioni, al massimo {@code max} voci. Lavora su stringhe perché l'elenco
 * vive nelle impostazioni ({@code Settings.recentFiles}).
 */
public final class RecentFiles {
    private RecentFiles() {}

    /**
     * L'elenco con {@code file} in cima.
     *
     * @param current l'elenco attuale, dal più recente
     * @param file il file appena aperto o salvato
     * @param max quante voci tenere al massimo
     * @return un elenco nuovo; {@code current} non cambia
     */
    public static List<String> add(List<String> current, Path file, int max) {
        String key = normalize(file);
        List<String> out = new ArrayList<>();
        out.add(key);
        for (String s : current) {
            if (out.size() >= max) {
                break;
            }
            if (!s.equals(key) && !out.contains(s)) {
                out.add(s);
            }
        }
        return List.copyOf(out);
    }

    /** L'elenco senza {@code file}: per un file che non esiste più. */
    public static List<String> remove(List<String> current, Path file) {
        String key = normalize(file);
        return current.stream().filter(s -> !s.equals(key)).toList();
    }

    /** Il percorso assoluto e normalizzato, come si salva nell'elenco. */
    public static String normalize(Path file) {
        return file.toAbsolutePath().normalize().toString();
    }

    /**
     * L'etichetta di una voce del menu: il nome del file e, tra parentesi,
     * la cartella che lo contiene.
     */
    public static String label(String path) {
        Path p = Path.of(path);
        Path name = p.getFileName();
        Path parent = p.getParent();
        return (name == null ? path : name.toString()) + (parent == null ? "" : "  (" + parent + ")");
    }
}
