package deer.client.app;

import deer.client.core.PrivateFiles;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * L'archivio CDS dinamico dell'avvio (ADR 0030). Lo scrive e lo legge la
 * JVM: il launcher dei pacchetti le passa {@code -XX:+AutoCreateSharedArchive}
 * e il percorso, in una cartella dell'utente, che ripete nella proprietà
 * {@value #PROPERTY}. Qui si fa solo ciò che la JVM non fa da sé:
 *
 * <ul>
 *   <li>creare la cartella: se manca, la JVM uscendo non riesce a scrivere
 *       l'archivio e non finisce con il codice dell'app (su Linux esce con 1
 *       e due righe sullo standard output, su Windows si interrompe);
 *   <li>togliere l'archivio fatto per altri jar (un aggiornamento dell'app,
 *       una cartella copiata): la JVM lo scarta a ogni avvio ma non lo rifà.
 *       Accanto all'archivio un file dice per quali jar è stato scritto;
 *       tolto l'archivio vecchio, la JVM scrive quello nuovo all'uscita
 *       dell'avvio successivo;
 *   <li>togliere un file che non è un archivio (vuoto, o con altro dentro):
 *       finché c'è, la JVM parte senza nessuna classe condivisa;
 *   <li>togliere, all'avvio della finestra, l'archivio scritto da un avvio
 *       senza finestra (la CLI, il lanciatore MCP): ha poche classi di JavaFX
 *       e della finestra, e la JVM lo userebbe finché i jar non cambiano. Il
 *       file accanto all'archivio dice anche da quale modo è stato scritto;
 *       tolto quello della CLI, la JVM scrive l'archivio della finestra
 *       all'uscita dell'avvio successivo.
 * </ul>
 *
 * Un archivio troncato, o di un'altra JVM, la JVM lo rifà invece da sola.
 * Senza la proprietà (da Gradle, nei test) qui non si fa nulla. Non si stampa
 * e non si fallisce mai: l'archivio è solo una scorciatoia dell'avvio.
 */
final class StartupArchive {
    static final String PROPERTY = "deerclient.cds";
    /** Il suffisso del file che dice per quali jar l'archivio è stato scritto. */
    static final String STAMP_SUFFIX = ".jars";
    /** L'ultima riga del file accanto a un archivio scritto da un avvio senza finestra. */
    static final String HEADLESS_LINE = "senza finestra\n";

    private StartupArchive() {}

    /**
     * @param window {@code true} se questo avvio apre la finestra, {@code false}
     *     per la CLI e il lanciatore MCP
     */
    static void prepare(boolean window) {
        prepare(System.getProperty(PROPERTY), System.getProperty("java.vm.info", ""),
                System.getProperty("java.vm.version", ""), System.getProperty("java.class.path", ""), window);
    }

    /**
     * @param location il percorso dell'archivio, o {@code null}
     * @param vmInfo la proprietà {@code java.vm.info}: contiene «sharing» se
     *     la JVM è partita con le classi condivise
     * @param vmVersion la versione della JVM
     * @param classPath il class path dell'applicazione
     * @param window {@code true} se questo avvio apre la finestra
     */
    static void prepare(String location, String vmInfo, String vmVersion, String classPath, boolean window) {
        if (location == null || location.isBlank()) {
            return;
        }
        try {
            Path archive = Path.of(location);
            if (!archive.isAbsolute()) {
                // La variabile d'ambiente del percorso non c'era: il launcher l'ha lasciata com'era.
                return;
            }
            PrivateFiles.ensureDirectory(archive.getParent());
            Path stamp = archive.resolveSibling(archive.getFileName() + STAMP_SUFFIX);
            String identity = identity(vmVersion, classPath);
            if (Files.isRegularFile(archive) && !valid(read(stamp), identity, vmInfo, window)) {
                Files.delete(archive);
            }
            if (!Files.exists(archive)) {
                // La JVM lo scrive uscendo, per i jar e il modo di adesso.
                Files.writeString(stamp, window ? identity : identity + HEADLESS_LINE, StandardCharsets.UTF_8);
            }
        } catch (IOException | RuntimeException e) {
            // Senza archivio l'app parte lo stesso, solo più lenta.
        }
    }

    /**
     * Se l'archivio che c'è va tenuto. Un archivio della finestra serve anche
     * alla CLI; uno della CLI serve solo alla CLI. Un file scritto prima che
     * esistesse la riga del modo vale come scritto dalla finestra.
     */
    private static boolean valid(String stamp, String identity, String vmInfo, boolean window) {
        if (!vmInfo.contains("sharing") || stamp == null) {
            return false;
        }
        return stamp.equals(identity) || (!window && stamp.equals(identity + HEADLESS_LINE));
    }

    /** Ciò che la JVM confronta di ogni jar: nome, dimensione e ora di modifica; più la sua versione. */
    static String identity(String vmVersion, String classPath) throws IOException {
        StringBuilder text = new StringBuilder(vmVersion).append('\n');
        for (String entry : classPath.split(File.pathSeparator)) {
            if (entry.isEmpty()) {
                continue;
            }
            Path jar = Path.of(entry);
            text.append(jar.getFileName()).append(' ');
            if (Files.isRegularFile(jar)) {
                text.append(Files.size(jar)).append(' ').append(Files.getLastModifiedTime(jar).toMillis());
            }
            text.append('\n');
        }
        return text.toString();
    }

    private static String read(Path stamp) {
        try {
            return Files.readString(stamp, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
