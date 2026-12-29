package deer.client.app.sqleditor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.engine.ScriptRunner;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.transfer.ExportFormat;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * I comandi del client che, accanto a {@code @set}, si scrivono in uno
 * script su una riga che comincia con {@code @}:
 *
 * <ul>
 *   <li>{@code @include <file>} esegue un altro script al suo posto. Un
 *       percorso relativo parte dalla cartella dello script che lo nomina;
 *       uno script che include sé stesso, anche passando da altri, si
 *       rifiuta;</li>
 *   <li>{@code @export <file.csv|json|xlsx>} esporta il risultato
 *       dell'istruzione seguente nel file, con gli scrittori dell'export,
 *       invece di mostrarlo. Un percorso relativo parte dalla cartella
 *       dello script che contiene il comando, anche se incluso.</li>
 * </ul>
 *
 * Il percorso si può scrivere tra virgolette, se contiene spazi.
 */
public final class ScriptCommands {
    /** Inclusioni annidate al massimo. */
    public static final int MAX_DEPTH = 16;

    private ScriptCommands() {}

    /** Un comando del client che non si può eseguire: il messaggio dice perché. */
    public static final class CommandException extends Exception {
        private static final long serialVersionUID = 1L;

        /**
         * Crea l'eccezione.
         *
         * @param message il motivo, da mostrare all'utente
         */
        public CommandException(String message) {
            super(message);
        }
    }

    /**
     * Dove esportare il risultato dell'istruzione che segue un {@code @export}.
     *
     * @param file il file, già risolto
     * @param format il formato, dall'estensione
     */
    public record ExportTarget(Path file, ExportFormat format) {}

    /**
     * Vero se il comando è un {@code @include}.
     *
     * @param command il comando
     * @return vero per {@code @include}, in qualunque caso
     */
    public static boolean isInclude(String command) {
        return keyword(command).equals("@include");
    }

    /**
     * Vero se il comando è un {@code @export}.
     *
     * @param command il comando
     * @return vero per {@code @export}, in qualunque caso
     */
    public static boolean isExport(String command) {
        return keyword(command).equals("@export");
    }

    private static String keyword(String command) {
        String s = command == null ? "" : command.strip();
        int space = 0;
        while (space < s.length() && !Character.isWhitespace(s.charAt(space))) {
            space++;
        }
        return s.substring(0, space).toLowerCase(Locale.ROOT);
    }

    /**
     * Il percorso scritto dopo il comando, senza virgolette né punto e virgola.
     *
     * @param command il comando
     * @return il percorso, vuoto se manca
     */
    public static Optional<String> argument(String command) {
        String s = command == null ? "" : command.strip();
        String rest = s.substring(keyword(s).length()).strip();
        while (rest.endsWith(";")) {
            rest = rest.substring(0, rest.length() - 1).strip();
        }
        if (rest.length() >= 2 && (rest.startsWith("\"") && rest.endsWith("\"")
                || rest.startsWith("'") && rest.endsWith("'"))) {
            rest = rest.substring(1, rest.length() - 1);
        }
        return rest.isBlank() ? Optional.empty() : Optional.of(rest);
    }

    /**
     * Il file nominato da un comando, risolto rispetto alla cartella dello script.
     *
     * @param written il percorso scritto
     * @param base la cartella dello script; {@code null} se lo script non è salvato
     * @return il percorso assoluto
     * @throws CommandException se è relativo e non c'è una cartella, o non è un percorso
     */
    static Path resolve(String written, Path base) throws CommandException {
        Path p;
        try {
            p = Path.of(written);
        } catch (InvalidPathException e) {
            throw new CommandException(I18n.t("exec.cmd.badPath", written));
        }
        if (p.isAbsolute()) {
            return p.normalize();
        }
        if (base == null) {
            throw new CommandException(I18n.t("exec.cmd.relative", written));
        }
        return base.resolve(p).toAbsolutePath().normalize();
    }

    /**
     * Il file e il formato di un {@code @export}.
     *
     * @param command il comando
     * @param base la cartella dello script; {@code null} se non è salvato
     * @return la destinazione
     * @throws CommandException se manca il file o l'estensione non è un formato dell'export
     */
    public static ExportTarget exportTarget(String command, Path base) throws CommandException {
        String written = argument(command).orElseThrow(() -> new CommandException(
                I18n.t("exec.cmd.exportMissing")));
        Path file = resolve(written, base);
        String name = file.getFileName() == null ? "" : file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        for (ExportFormat f : ExportFormat.values()) {
            if (f.extension().equals(ext)) {
                return new ExportTarget(file, f);
            }
        }
        throw new CommandException(I18n.t("exec.cmd.badFormat", name));
    }

    /**
     * Il file e il formato di un {@code @export} dentro uno script eseguito: un
     * percorso relativo parte dalla cartella del file che contiene il comando.
     *
     * @param command il comando
     * @param scriptFolder la cartella dello script aperto; {@code null} se non è salvato
     * @return la destinazione
     * @throws CommandException se manca il file o l'estensione non è un formato dell'export
     */
    public static ExportTarget exportTarget(ScriptVariables.Command command, Path scriptFolder)
            throws CommandException {
        return exportTarget(command.text(), command.folder() != null ? command.folder() : scriptFolder);
    }

    /** Come si legge un file incluso. */
    @FunctionalInterface
    public interface IncludeReader {
        /** @throws NoSuchFileException se il file non c'è */
        String read(Path file) throws IOException;
    }

    /** Vero se tra le istruzioni c'è almeno un {@code @include}: allora per eseguirle si leggono dei file. */
    public static boolean hasIncludes(List<SqlStatement> statements, SqlFlavor flavor) {
        return ScriptVariables.items(statements, flavor).stream()
                .anyMatch(item -> item instanceof ScriptVariables.Command c && isInclude(c.text()));
    }

    /**
     * Sostituisce ogni {@code @include} con le istruzioni del file che nomina,
     * ricorsivamente. Le istruzioni incluse prendono la posizione del
     * comando {@code @include} nell'editor: è lì che si evidenzia
     * l'istruzione in corso o in errore.
     *
     * @param statements le istruzioni dell'editor
     * @param script il file dell'editor, o {@code null} se non è salvato
     * @param flavor il dialetto, per dividere gli script inclusi
     * @param reader come leggere un file incluso
     * @return le istruzioni, con i comandi diversi da {@code @include} lasciati com'erano
     * @throws CommandException se un file manca, non si legge o include sé stesso
     */
    public static List<SqlStatement> expandIncludes(List<SqlStatement> statements, Path script, SqlFlavor flavor,
            IncludeReader reader) throws CommandException {
        Deque<Path> stack = new ArrayDeque<>();
        Path base = null;
        if (script != null) {
            Path real = real(script.toAbsolutePath().normalize());
            stack.push(real);
            base = real.getParent();
        }
        List<SqlStatement> out = new ArrayList<>();
        expand(statements, base, null, flavor, stack, null, out, reader);
        return out;
    }

    private static Path real(Path p) {
        try {
            return p.toRealPath();
        } catch (IOException e) {
            return p;
        }
    }

    /**
     * @param base la cartella vera del file, da cui partono i suoi {@code @include}
     * @param folder la cartella del file incluso com'è nominato, senza seguire i collegamenti: gli altri
     *     comandi partono da lì, come quando si apre quel file; {@code null} per lo script aperto
     */
    private static void expand(List<SqlStatement> statements, Path base, Path folder, SqlFlavor flavor,
            Deque<Path> stack, int[] anchor, List<SqlStatement> out, IncludeReader reader) throws CommandException {
        for (ScriptVariables.Item item : ScriptVariables.items(statements, flavor)) {
            int start = anchor == null ? item.start() : anchor[0];
            int end = anchor == null ? item.end() : anchor[1];
            switch (item) {
                case ScriptVariables.Command c when isInclude(c.text()) -> {
                    String written = argument(c.text()).orElseThrow(() -> new CommandException(
                            I18n.t("exec.cmd.includeMissing")));
                    Path file = resolve(written, base);
                    Path real = real(file);
                    if (stack.contains(real)) {
                        throw new CommandException(I18n.t("exec.cmd.recursive", chain(stack, real)));
                    }
                    if (stack.size() >= MAX_DEPTH) {
                        throw new CommandException(I18n.t("exec.cmd.tooDeep", MAX_DEPTH));
                    }
                    String text;
                    try {
                        text = reader.read(real);
                    } catch (NoSuchFileException e) {
                        throw new CommandException(I18n.t("exec.cmd.notFound", file));
                    } catch (IOException e) {
                        // Anche un percorso che non è un file (una cartella): per chi scrive non c'è.
                        throw new CommandException(Files.isRegularFile(file)
                                ? I18n.t("exec.cmd.unreadable", file, Fx.message(e))
                                : I18n.t("exec.cmd.notFound", file));
                    }
                    ScriptRunner.requireSupportedBatchSeparators(text, flavor, 0, text.length());
                    stack.push(real);
                    expand(ResultNames.attach(new SqlScriptSplitter(flavor).split(text), text), real.getParent(),
                            file.getParent(), flavor, stack, new int[] {start, end}, out, reader);
                    stack.pop();
                }
                // Un comando di un file incluso tiene la sua cartella: i suoi percorsi partono da lì.
                case ScriptVariables.Command c -> out.add(new SqlStatement(c.text(), start, end).withFolder(folder));
                case ScriptVariables.Sql s -> out.add(anchor == null ? s.statement()
                        : new SqlStatement(s.statement().text(), start, end).withResultName(s.statement().resultName()));
            }
        }
    }

    /** La catena delle inclusioni, dalla prima, fino al file che chiude il giro. */
    private static String chain(Deque<Path> stack, Path again) {
        List<String> names = new ArrayList<>();
        for (Iterator<Path> it = stack.descendingIterator(); it.hasNext();) {
            Path p = it.next();
            names.add(p.getFileName() == null ? p.toString() : p.getFileName().toString());
        }
        names.add(again.getFileName() == null ? again.toString() : again.getFileName().toString());
        return String.join(" → ", names);
    }
}
