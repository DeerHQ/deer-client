package deer.client.engine.script;

import deer.client.core.Explanation;
import deer.client.db.ScriptDialect;
import deer.client.engine.EngineProblem;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Uno script letto per intero, con i file che chiama, prima di toccare il database: le istruzioni, i comandi del
 * client e ciò che si deve sapere prima di partire (errori, avvisi, variabili da riempire, file che saranno
 * sovrascritti, connessioni). Delle righe di {@code CONNECT} tiene il solo nome della connessione: la password
 * scritta nel testo non lascia il lettore.
 */
public final class ScriptProgram {
    private static final int MAX_DEPTH = 16;
    private static final int MAX_NODES = 200_000;

    /** Come si legge un file chiamato. */
    @FunctionalInterface
    public interface Reader {
        String read(Path file) throws IOException;
    }

    /** I comandi del client. */
    public enum Kind {
        SQL, DEFINE, UNDEFINE, ACCEPT, PROMPT, SET, SPOOL, WHENEVER, EXIT, CONNECT, DESCRIBE, SHOW_ERRORS,
        VARIABLE, PRINT, LAYOUT
    }

    /**
     * Un passo dello script.
     *
     * @param kind che cosa
     * @param text l'istruzione, o l'argomento del comando
     * @param value il secondo argomento: il valore di una variabile, o il modo
     * @param file il file che lo contiene, vuoto per il testo di partenza
     * @param line la riga, da 1
     */
    public record Node(Kind kind, String text, String value, String file, int line) {}

    /**
     * Qualcosa da dire prima di partire.
     *
     * @param what il motivo
     * @param file il file, vuoto per il testo di partenza
     * @param line la riga
     * @param blocking vero se lo script non può partire
     */
    public record Issue(Explanation what, String file, int line, boolean blocking) {}

    /**
     * Le scelte di lettura.
     *
     * @param dialect i comandi del dialetto
     * @param flavor il dialetto per dividere le istruzioni
     * @param sqlcmd vero se la modalità sqlcmd è accesa
     * @param script il file dello script, o {@code null}
     * @param reader come leggere i file chiamati
     */
    public record Options(ScriptDialect dialect, SqlFlavor flavor, boolean sqlcmd, Path script, Reader reader) {}

    private final Options options;
    private final ScriptDialect.Style style;
    private final Path root;
    private final List<Node> nodes = new ArrayList<>();
    private final List<Issue> issues = new ArrayList<>();
    private final Map<String, String> asked = new LinkedHashMap<>();
    private final Set<Path> outputs = new LinkedHashSet<>();
    private final Set<String> connections = new LinkedHashSet<>();
    private final Map<String, String> known = new LinkedHashMap<>();
    private final Deque<Path> stack = new ArrayDeque<>();
    private boolean define = true;

    private ScriptProgram(Options options) {
        this.options = options;
        ScriptDialect.Style s = options.dialect().style();
        this.style = s == ScriptDialect.Style.SQLCMD && !options.sqlcmd() ? ScriptDialect.Style.NONE : s;
        this.root = options.script() == null ? null : options.script().toAbsolutePath().getParent();
    }

    /** Legge lo script e i file che chiama. */
    public static ScriptProgram parse(String text, Options options) {
        ScriptProgram p = new ScriptProgram(options);
        if (options.script() != null) {
            p.stack.push(options.script().toAbsolutePath().normalize());
        }
        p.read(text, "", p.root);
        return p;
    }

    public List<Node> nodes() {
        return List.copyOf(nodes);
    }

    public List<Issue> issues() {
        return List.copyOf(issues);
    }

    public boolean blocked() {
        return issues.stream().anyMatch(Issue::blocking);
    }

    /** Le variabili da chiedere prima di partire, con il testo della domanda (vuoto se non c'è). */
    public Map<String, String> variables() {
        return new LinkedHashMap<>(asked);
    }

    /** I file di uscita che esistono già. */
    public List<Path> overwritten() {
        return outputs.stream().filter(Files::exists).toList();
    }

    /** I nomi delle connessioni salvate a cui lo script passa. */
    public List<String> connections() {
        return List.copyOf(connections);
    }

    /** Le istruzioni che andranno al database, com'erano scritte. */
    public List<String> statements() {
        return nodes.stream().filter(n -> n.kind() == Kind.SQL).map(Node::text).toList();
    }

    ScriptDialect.Style style() {
        return style;
    }

    Path root() {
        return root;
    }

    private static final Pattern COMMAND_LINE = Pattern.compile("(?im)^\\h*(@@?(?!include\\b|set\\b|export\\b)\\S"
            + "|(?:def|define|undef|undefine|acc|accept|pro|prompt|spo|spool|whenever|exec|execute|desc|describe|sho"
            + "|show|rem|remark|var|variable|print|col|column|host|ho)\\b|!!"
            + "|set\\h+(?:define|serveroutput|echo|feedback)\\b)|&&?[A-Za-z_]");

    /** Vero se il testo Oracle usa comandi o variabili di SQL*Plus, e va quindi eseguito come script. */
    public static boolean hasClientCommands(String text) {
        Matcher m = COMMAND_LINE.matcher(text);
        if (!m.find()) {
            return false;
        }
        List<Token> tokens = new SqlLexer(SqlFlavor.ORACLE).tokenize(text);
        do {
            int at = m.group(1) == null ? m.start() : m.start(1);
            if (tokens.stream().noneMatch(t -> t.start() <= at && at < t.end()
                    && (t.type() == TokenType.COMMENT || t.type() == TokenType.STRING))) {
                return true;
            }
        } while (m.find());
        return false;
    }

    private void read(String text, String file, Path folder) {
        StringBuilder sql = new StringBuilder();
        int sqlLine = 1;
        int line = 0;
        for (String raw : (Iterable<String>) text.lines()::iterator) {
            line++;
            if (nodes.size() > MAX_NODES) {
                return;
            }
            String command = raw.strip();
            if (style != ScriptDialect.Style.NONE && looksLikeCommand(command) && !insideText(sql)
                    && (style == ScriptDialect.Style.SQLCMD || alwaysCommand(command) || closed(sql))) {
                flush(sql, file, sqlLine);
                sql.setLength(0);
                sqlLine = line + 1;
                if (style == ScriptDialect.Style.SQLCMD) {
                    sqlcmd(command, file, line, folder);
                } else {
                    sqlplus(command, file, line, folder);
                }
                continue;
            }
            if (style == ScriptDialect.Style.NONE && command.startsWith("@") && !insideText(sql) && closed(sql)
                    && command.matches("(?i)@(include|set|export)\\b.*")) {
                issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, command.split("\\s+")[0]);
                continue;
            }
            sql.append(raw).append('\n');
        }
        flush(sql, file, sqlLine);
    }

    private boolean looksLikeCommand(String line) {
        if (style == ScriptDialect.Style.SQLCMD) {
            return line.startsWith("!!") || line.matches(":[A-Za-z].*");
        }
        if (line.startsWith("@") || line.startsWith("!") || line.startsWith("$")) {
            return true;
        }
        String word = word(line);
        if (word.equals("SET")) {
            return !line.matches("(?i)set\\s+(transaction|role|constraints?)\\b.*");
        }
        if (word.equals("CONNECT")) {
            return !line.matches("(?i)\\S+\\s+by\\b.*");
        }
        return canonical(word) != null || UNSUPPORTED.contains(word) || LAYOUT.contains(word)
                || HOST.contains(word);
    }

    /** {@code CONNECT} con una password non deve mai finire nel testo per il database. */
    private static boolean alwaysCommand(String line) {
        return line.matches("(?i)(conn|connect)\\s+\\S*/\\S*.*");
    }

    private static final Set<String> HOST = Set.of("HOST", "HO");
    private static final Set<String> LAYOUT = Set.of("COL", "COLUMN", "BRE", "BREAK", "TTI", "TTITLE", "BTI",
            "BTITLE", "CLEAR", "CL");
    private static final Set<String> UNSUPPORTED = Set.of("COMPUTE", "DISCONNECT",
            "DISC", "PAUSE", "EDIT", "PASSWORD", "STARTUP", "SHUTDOWN", "STORE", "REPFOOTER", "REPHEADER");

    private static String word(String line) {
        int i = 0;
        while (i < line.length() && Character.isLetter(line.charAt(i))) {
            i++;
        }
        return line.substring(0, i).toUpperCase(Locale.ROOT);
    }

    private static String canonical(String word) {
        return switch (word) {
            case "DEF", "DEFINE" -> "DEFINE";
            case "VAR", "VARIABLE" -> "VARIABLE";
            case "PRI", "PRINT" -> "PRINT";
            case "UNDEF", "UNDEFINE" -> "UNDEFINE";
            case "ACC", "ACCEPT" -> "ACCEPT";
            case "PRO", "PROMPT" -> "PROMPT";
            case "SPO", "SPOOL" -> "SPOOL";
            case "EXEC", "EXECUTE" -> "EXECUTE";
            case "DESC", "DESCRIBE" -> "DESCRIBE";
            case "SHO", "SHOW" -> "SHOW";
            case "REM", "REMARK" -> "REMARK";
            case "CONN", "CONNECT" -> "CONNECT";
            case "WHENEVER", "SET", "START", "EXIT", "QUIT" -> word;
            default -> null;
        };
    }

    /** Vero se la riga che segue starebbe dentro una stringa, un commento o un nome tra virgolette. */
    private boolean insideText(CharSequence sql) {
        String probe = sql + "\u0001";
        List<Token> tokens = new SqlLexer(options.flavor()).tokenize(probe);
        TokenType type = tokens.getLast().type();
        return tokens.getLast().end() == probe.length() && tokens.getLast().text().length() > 1
                && (type == TokenType.COMMENT || type == TokenType.STRING || type == TokenType.QUOTED_IDENTIFIER);
    }

    /** Vero se ciò che si è letto è finito: la riga che segue comincerebbe un'istruzione nuova. */
    private boolean closed(CharSequence sql) {
        if (sql.toString().isBlank()) {
            return true;
        }
        var statements = new SqlScriptSplitter(options.flavor()).split(sql + "zzz_mark");
        return !statements.isEmpty() && statements.getLast().text().equals("zzz_mark");
    }

    private void flush(CharSequence sql, String file, int firstLine) {
        String text = sql.toString();
        var splitter = new SqlScriptSplitter(options.flavor());
        List<SqlStatement> statements = splitter.split(text);
        try {
            statements = splitter.repeated(text, statements);
        } catch (IllegalArgumentException e) {
            issue(EngineProblem.SCRIPT_UNSUPPORTED, file, firstLine, true, e.getMessage());
        }
        int at = 0;
        int line = firstLine;
        for (SqlStatement s : statements) {
            if (s.start() < at) {
                at = 0;
                line = firstLine;
            }
            line += (int) text.substring(at, s.start()).chars().filter(c -> c == '\n').count();
            at = s.start();
            references(s.text(), file, line);
            nodes.add(new Node(Kind.SQL, s.text(), "", file, line));
        }
    }

    static final Pattern AMPERSAND = Pattern.compile("&&?([A-Za-z_][A-Za-z0-9_$#]*)\\.?");
    static final Pattern DOLLAR = Pattern.compile("\\$\\(([A-Za-z_][A-Za-z0-9_-]*)\\)");

    /** Le variabili nominate e non ancora definite: si chiedono prima di partire. */
    private void references(String text, String file, int line) {
        if (style == ScriptDialect.Style.NONE || style == ScriptDialect.Style.SQLPLUS && !define) {
            return;
        }
        StringBuilder code = new StringBuilder();
        for (Token t : new SqlLexer(options.flavor()).tokenize(text)) {
            code.append(t.type() == TokenType.COMMENT ? " " : t.text());
        }
        Matcher m = (style == ScriptDialect.Style.SQLPLUS ? AMPERSAND : DOLLAR).matcher(code);
        while (m.find()) {
            String name = m.group(1).toUpperCase(Locale.ROOT);
            if (!known.containsKey(name)) {
                asked.putIfAbsent(name, "");
            }
        }
    }

    /** Il testo con i valori già noti, per i nomi dei file. */
    private String expand(String text) {
        Matcher m = (style == ScriptDialect.Style.SQLPLUS ? AMPERSAND : DOLLAR).matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value = known.get(m.group(1).toUpperCase(Locale.ROOT));
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? m.group() : value));
        }
        return m.appendTail(out).toString();
    }

    private static String unquote(String s) {
        String t = s.strip();
        if (t.length() >= 2 && (t.startsWith("\"") && t.endsWith("\"") || t.startsWith("'") && t.endsWith("'"))) {
            return t.substring(1, t.length() - 1);
        }
        return t;
    }

    private static String[] first(String text) {
        String t = text.strip();
        int i = 0;
        if (t.startsWith("\"")) {
            i = t.indexOf('"', 1) + 1;
        }
        while (i < t.length() && !Character.isWhitespace(t.charAt(i))) {
            i++;
        }
        return new String[] {t.substring(0, i), t.substring(i).strip()};
    }

    private void add(Kind kind, String text, String value, String file, int line) {
        nodes.add(new Node(kind, text, value, file, line));
    }

    private void issue(EngineProblem problem, String file, int line, boolean blocking, Object... args) {
        issues.add(new Issue(Explanation.of(problem, args), file, line, blocking));
    }

    private boolean accepts(String command, String file, int line) {
        if (options.dialect().commands().contains(command)) {
            return true;
        }
        issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, command);
        return false;
    }

    private void sqlplus(String command, String file, int line, Path folder) {
        if (command.startsWith("!") || command.startsWith("$") || HOST.contains(word(command))) {
            issue(EngineProblem.SCRIPT_HOST, file, line, false);
            return;
        }
        if (command.startsWith("@")) {
            if (command.matches("(?i)@(set|export)\\b.*")) {
                issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, command.split("\\s+")[0]);
            } else if (command.matches("(?i)@include\\b.*")) {
                include(command.substring(8), folder, file, line);
            } else if (command.startsWith("@@")) {
                include(command.substring(2), folder, file, line);
            } else {
                include(command.substring(1), root, file, line);
            }
            return;
        }
        String word = word(command);
        if (LAYOUT.contains(word)) {
            layout(word, command.substring(word.length()).strip(), file, line);
            return;
        }
        String name = canonical(word);
        if (name == null) {
            issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, word);
            return;
        }
        String rest = command.substring(word.length()).strip();
        if (!name.equals("PROMPT") && !name.equals("REMARK")) {
            while (rest.endsWith(";") && !name.equals("EXECUTE")) {
                rest = rest.substring(0, rest.length() - 1).strip();
            }
        }
        switch (name) {
            case "REMARK" -> { }
            case "START" -> include(rest, root, file, line);
            case "EXIT", "QUIT" -> add(Kind.EXIT, "", rest.toUpperCase(Locale.ROOT).contains("ROLLBACK")
                    ? "ROLLBACK" : "COMMIT", file, line);
            default -> {
                if (!accepts(name, file, line)) {
                    return;
                }
                sqlplusCommand(name, rest, file, line);
            }
        }
    }

    private void sqlplusCommand(String name, String rest, String file, int line) {
        String[] parts = first(rest);
        switch (name) {
            case "DEFINE" -> {
                int equals = rest.indexOf('=');
                if (equals < 0) {
                    issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, "DEFINE " + rest);
                    return;
                }
                define(rest.substring(0, equals).strip(), unquote(rest.substring(equals + 1)), file, line);
            }
            case "UNDEFINE" -> {
                for (String v : rest.split("\\s+")) {
                    known.remove(v.toUpperCase(Locale.ROOT));
                    add(Kind.UNDEFINE, v.toUpperCase(Locale.ROOT), "", file, line);
                }
            }
            case "ACCEPT" -> {
                String variable = parts[0].toUpperCase(Locale.ROOT);
                Matcher prompt = Pattern.compile("(?i)\\bprompt\\s+('[^']*'|\"[^\"]*\"|\\S+)").matcher(parts[1]);
                // La risposta si raccoglie prima di partire, insieme alle altre variabili.
                asked.put(variable, prompt.find() ? unquote(prompt.group(1)) : "");
                known.put(variable, null);
                add(Kind.ACCEPT, variable, "", file, line);
            }
            case "PROMPT" -> add(Kind.PROMPT, rest, "", file, line);
            case "SET" -> set(parts[0].toUpperCase(Locale.ROOT), parts[1], file, line);
            case "SPOOL" -> output(expand(rest), file, line);
            case "EXECUTE" -> {
                String call = rest.endsWith(";") ? rest.substring(0, rest.length() - 1) : rest;
                references(call, file, line);
                add(Kind.SQL, "BEGIN " + call + "; END;", "", file, line);
            }
            case "DESCRIBE" -> add(Kind.DESCRIBE, rest, "", file, line);
            case "SHOW" -> {
                String[] w = rest.split("\\s+");
                if (w.length > 0 && (w[0].equalsIgnoreCase("ERRORS") || w[0].equalsIgnoreCase("ERR"))) {
                    String object = rest.substring(w[0].length()).strip();
                    add(Kind.SHOW_ERRORS, object, "", file, line);
                } else {
                    issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, "SHOW " + rest);
                }
            }
            case "WHENEVER" -> whenever(rest.toUpperCase(Locale.ROOT), file, line);
            case "CONNECT" -> {
                int at = rest.lastIndexOf('@');
                // Utente e password scritti qui si buttano subito.
                String target = at >= 0 ? rest.substring(at + 1) : rest.contains("/") ? "" : rest;
                connect(unquote(target), file, line);
            }
            case "VARIABLE" -> variable(rest, file, line);
            case "PRINT" -> add(Kind.PRINT, rest, "", file, line);
            default -> issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, name);
        }
    }

    private static final Pattern VARIABLE = Pattern.compile(
            "(?i)([A-Za-z_][A-Za-z0-9_$#]*)\\s+([A-Za-z0-9_]+(?:\\s*\\([^)]*\\))?)(?:\\s*=\\s*(.+))?");

    private void variable(String rest, String file, int line) {
        Matcher m = VARIABLE.matcher(rest);
        if (!m.matches() || ScriptVariables.type(m.group(2)).isEmpty()) {
            issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, "VARIABLE " + rest);
            return;
        }
        String initial = m.group(3) == null ? "" : unquote(m.group(3));
        add(Kind.VARIABLE, m.group(1) + " " + m.group(2).replaceAll("\\s+", ""), initial, file, line);
    }

    private void layout(String word, String rest, String file, int line) {
        String name = word.startsWith("COL") ? "COLUMN" : word.startsWith("BRE") ? "BREAK"
                : word.startsWith("TTI") ? "TTITLE" : word.startsWith("BTI") ? "BTITLE" : "CLEAR";
        while (rest.endsWith(";")) {
            rest = rest.substring(0, rest.length() - 1).strip();
        }
        if (!new ScriptLayout().command(name, rest)) {
            issue(EngineProblem.SCRIPT_LAYOUT, file, line, false, name + " " + rest);
        }
        add(Kind.LAYOUT, name, rest, file, line);
    }

    private void define(String name, String value, String file, int line) {
        known.put(name.toUpperCase(Locale.ROOT), value);
        add(Kind.DEFINE, name.toUpperCase(Locale.ROOT), value, file, line);
    }

    private void set(String option, String value, String file, int line) {
        String v = value.strip().toUpperCase(Locale.ROOT);
        switch (option) {
            case "DEFINE", "DEF" -> {
                define = !v.equals("OFF");
                add(Kind.SET, "DEFINE", v, file, line);
            }
            case "SERVEROUTPUT", "SERVEROUT", "ECHO", "FEEDBACK", "FEED" -> add(Kind.SET,
                    option.startsWith("SERVER") ? "SERVEROUTPUT" : option.startsWith("FEED") ? "FEEDBACK" : option,
                    v, file, line);
            case "LINESIZE", "LIN", "PAGESIZE", "PAGES", "HEADING", "HEA", "TRIMSPOOL", "TRIMS", "TRIMOUT", "TRIM",
                    "TERMOUT", "TERM", "VERIFY", "VER", "TIMING", "TIMI", "TIME", "LONG", "WRAP", "TAB", "NEWPAGE",
                    "COLSEP", "NUMWIDTH", "NUMW" -> issue(EngineProblem.SCRIPT_LAYOUT, file, line, false,
                            "SET " + option);
            default -> issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, "SET " + option);
        }
    }

    private void whenever(String rest, String file, int line) {
        List<String> words = List.of(rest.split("\\s+"));
        if (words.size() < 2 || !words.getFirst().equals("SQLERROR")
                || !words.get(1).equals("EXIT") && !words.get(1).equals("CONTINUE")) {
            issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, "WHENEVER " + rest);
            return;
        }
        boolean exit = words.get(1).equals("EXIT");
        String action = words.contains("ROLLBACK") ? "ROLLBACK"
                : words.contains("COMMIT") || exit && !words.contains("NONE") ? "COMMIT" : "NONE";
        add(Kind.WHENEVER, exit ? "EXIT" : "CONTINUE", action, file, line);
        issue(!exit ? EngineProblem.SCRIPT_ON_ERROR_CONTINUE : action.equals("ROLLBACK")
                ? EngineProblem.SCRIPT_ON_ERROR_ROLLBACK : EngineProblem.SCRIPT_ON_ERROR_COMMIT, file, line, false);
    }

    private void sqlcmd(String command, String file, int line, Path folder) {
        if (command.startsWith("!!") || command.startsWith(":!!")) {
            issue(EngineProblem.SCRIPT_HOST, file, line, false);
            return;
        }
        String[] parts = first(command);
        String name = parts[0].toUpperCase(Locale.ROOT);
        if (!accepts(name, file, line)) {
            return;
        }
        String rest = parts[1];
        switch (name) {
            case ":SETVAR" -> {
                String[] v = first(rest);
                if (v[1].isEmpty()) {
                    known.remove(v[0].toUpperCase(Locale.ROOT));
                    add(Kind.UNDEFINE, v[0].toUpperCase(Locale.ROOT), "", file, line);
                } else {
                    define(v[0], unquote(v[1]), file, line);
                }
            }
            // Come sqlcmd, i percorsi relativi partono dalla cartella dello script di partenza.
            case ":R" -> include(rest, root, file, line);
            case ":OUT" -> output(rest.equalsIgnoreCase("stdout") ? "OFF" : expand(rest), file, line);
            case ":ON" -> {
                String v = rest.toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
                if (v.equals("ERROR EXIT") || v.equals("ERROR IGNORE")) {
                    boolean exit = v.endsWith("EXIT");
                    add(Kind.WHENEVER, exit ? "EXIT" : "CONTINUE", "NONE", file, line);
                    issue(exit ? EngineProblem.SCRIPT_ON_ERROR_STOP : EngineProblem.SCRIPT_ON_ERROR_CONTINUE, file,
                            line, false);
                } else {
                    issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, command);
                }
            }
            case ":CONNECT" -> connect(unquote(first(expand(rest))[0]), file, line);
            default -> {
                if (rest.isEmpty()) {
                    add(Kind.EXIT, "", "NONE", file, line);
                } else {
                    issue(EngineProblem.SCRIPT_UNSUPPORTED, file, line, true, name + "(…)");
                }
            }
        }
    }

    private void connect(String name, String file, int line) {
        if (name.isEmpty()) {
            issue(EngineProblem.SCRIPT_CONNECT_NAME, file, line, true);
            return;
        }
        connections.add(name);
        add(Kind.CONNECT, name, "", file, line);
    }

    private Path resolve(String written, Path base, String extension) {
        Path p = Path.of(written);
        if (!p.isAbsolute()) {
            if (base == null) {
                return null;
            }
            p = base.resolve(p);
        }
        p = p.toAbsolutePath().normalize();
        Path name = p.getFileName();
        return name == null || name.toString().contains(".") ? p : p.resolveSibling(name + extension);
    }

    private void output(String written, String file, int line) {
        String text = written.strip();
        if (text.equalsIgnoreCase("OFF") || text.equalsIgnoreCase("OUT")) {
            add(Kind.SPOOL, "", "", file, line);
            return;
        }
        String[] parts = text.startsWith("\"") ? first(text) : text.split("\\s+", 2);
        String mode = parts.length > 1 ? parts[1].strip().toUpperCase(Locale.ROOT) : "";
        try {
            Path target = text.isEmpty() ? null : resolve(unquote(parts[0]), root,
                    style == ScriptDialect.Style.SQLPLUS ? ".lst" : "");
            if (target == null) {
                issue(EngineProblem.SCRIPT_PATH, file, line, true, text);
                return;
            }
            boolean append = mode.startsWith("APP");
            if (!append) {
                outputs.add(target);
            }
            add(Kind.SPOOL, target.toString(), append ? "APPEND" : "", file, line);
        } catch (InvalidPathException e) {
            issue(EngineProblem.SCRIPT_PATH, file, line, true, text);
        }
    }

    private void include(String written, Path base, String file, int line) {
        String text = unquote(expand(first(written)[0]));
        Path target;
        try {
            target = text.isEmpty() ? null : resolve(text, base, ".sql");
        } catch (InvalidPathException e) {
            target = null;
        }
        if (target == null) {
            issue(EngineProblem.SCRIPT_PATH, file, line, true, text);
            return;
        }
        if (stack.contains(target) || stack.size() >= MAX_DEPTH) {
            issue(EngineProblem.SCRIPT_CYCLE, file, line, true, target.toString());
            return;
        }
        String content;
        try {
            content = options.reader().read(target);
        } catch (IOException e) {
            issue(EngineProblem.SCRIPT_MISSING_FILE, file, line, true, target.toString());
            return;
        }
        stack.push(target);
        read(content, target.getFileName().toString(), target.getParent());
        stack.pop();
    }
}
