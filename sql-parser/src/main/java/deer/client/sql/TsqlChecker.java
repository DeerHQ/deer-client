package deer.client.sql;

import deer.client.sql.TsqlProblem.Code;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il controllo del T-SQL mentre si scrive. Non è una grammatica completa:
 * riconosce lotti, blocchi, variabili e tabelle dello script, e segnala solo
 * ciò che il server rifiuterebbe di sicuro. Ogni controllo guarda pochi token
 * vicini, quindi un errore non nasconde quelli dopo; un'istruzione di forma
 * sconosciuta riceve una nota e nessun errore di forma.
 */
public final class TsqlChecker {
    private static final Pattern CLIENT_LINE = Pattern.compile("(?im)^[ \\t]*@(set|include)\\b[^\\r\\n]*");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{[A-Za-z_][A-Za-z0-9_.]*}");

    private static final Set<String> STARTERS = words("SELECT INSERT UPDATE DELETE MERGE WITH CREATE ALTER DROP"
            + " TRUNCATE DECLARE SET IF ELSE WHILE BEGIN END RETURN BREAK CONTINUE GOTO PRINT RAISERROR THROW EXEC"
            + " EXECUTE USE GRANT REVOKE DENY COMMIT ROLLBACK SAVE WAITFOR OPEN CLOSE FETCH DEALLOCATE BACKUP"
            + " RESTORE DBCC KILL CHECKPOINT BULK RECONFIGURE SHUTDOWN ENABLE DISABLE ADD SEND RECEIVE MOVE GET"
            + " REVERT LINENO READTEXT WRITETEXT UPDATETEXT SETUSER COPY RENAME");
    /** Le parole che chiudono l'elenco di un DECLARE o un'istruzione senza punto e virgola. */
    private static final Set<String> NEW_STATEMENT = words("SELECT INSERT UPDATE DELETE MERGE CREATE ALTER DROP"
            + " TRUNCATE DECLARE SET IF WHILE BEGIN END RETURN PRINT RAISERROR THROW EXEC EXECUTE OPEN FETCH"
            + " COMMIT ROLLBACK ELSE");
    private static final Set<String> CLAUSES = words("FROM WHERE GROUP ORDER HAVING");
    private static final Set<String> TYPES = words("INT BIGINT SMALLINT TINYINT BIT DECIMAL NUMERIC MONEY"
            + " SMALLMONEY FLOAT REAL DATE DATETIME DATETIME2 SMALLDATETIME TIME DATETIMEOFFSET CHAR VARCHAR NCHAR"
            + " NVARCHAR BINARY VARBINARY UNIQUEIDENTIFIER XML SYSNAME");
    private static final Set<String> NOT_A_COLUMN = words("CONSTRAINT PRIMARY UNIQUE INDEX FOREIGN CHECK PERIOD");

    /** Un token significativo: {@code word} è in maiuscolo, vuoto per nomi tra parentesi e stringhe. */
    private record Tok(int start, int end, TokenType type, String text, String word) {
        boolean is(String w) {
            return word.equals(w);
        }

        boolean variable() {
            return text.length() > 1 && text.charAt(0) == '@' && text.charAt(1) != '@';
        }

        boolean temp() {
            return text.length() > 1 && text.charAt(0) == '#';
        }

        boolean name() {
            return type == TokenType.IDENTIFIER || type == TokenType.KEYWORD || type == TokenType.QUOTED_IDENTIFIER;
        }
    }

    /**
     * Un lotto dello script.
     *
     * @param start dove comincia nello script
     * @param line la riga, da 1, della sua prima riga
     * @param text il testo, senza la riga {@code GO}
     */
    public record Batch(int start, int line, String text) {}

    private final String script;
    private final List<TsqlProblem> out = new ArrayList<>();
    private final Map<String, Set<String>> temps = new HashMap<>();
    private final Set<String> earlier = new HashSet<>();

    private TsqlChecker(String script) {
        this.script = script;
    }

    /** I problemi dello script, nell'ordine del testo. */
    public static List<TsqlProblem> check(String script) {
        TsqlChecker checker = new TsqlChecker(mask(script));
        for (List<Tok> batch : checker.tokens()) {
            checker.batch(batch);
        }
        checker.out.sort(Comparator.comparingInt(TsqlProblem::start));
        return checker.out;
    }

    /**
     * Il testo senza ciò che è del client: le righe {@code @set} diventano spazi
     * e ogni {@code ${nome}} un nome, della stessa lunghezza.
     */
    public static String mask(String script) {
        StringBuilder sb = new StringBuilder(script);
        Matcher m = CLIENT_LINE.matcher(script);
        while (m.find()) {
            for (int i = m.start(); i < m.end(); i++) {
                sb.setCharAt(i, ' ');
            }
        }
        m = PLACEHOLDER.matcher(script);
        while (m.find()) {
            for (int i = m.start(); i < m.end(); i++) {
                sb.setCharAt(i, 'v');
            }
        }
        return sb.toString();
    }

    /** I lotti separati da {@code GO}, anche con il numero di ripetizioni; quelli vuoti non contano. */
    public static List<Batch> batches(String script) {
        List<Batch> found = new ArrayList<>();
        SqlLexer.Cursor c = new SqlLexer(SqlFlavor.SQLSERVER).cursor(script, 0);
        int from = 0;
        int line = 1;
        int counted = 0;
        boolean content = false;
        while (c.next()) {
            boolean go = c.end() - c.start() == 2 && script.regionMatches(true, c.start(), "GO", 0, 2)
                    && SqlLexer.lineStartAt(script, c.start());
            if (go) {
                if (content) {
                    found.add(new Batch(from, line, script.substring(from, c.start())));
                }
                int next = script.indexOf('\n', c.end());
                int to = next < 0 ? script.length() : next + 1;
                for (int i = counted; i < to; i++) {
                    line += script.charAt(i) == '\n' ? 1 : 0;
                }
                counted = to;
                from = to;
                content = false;
                while (c.start() < to && c.end() < to && c.next()) {
                    // il resto della riga del GO
                }
            } else if (c.type() != TokenType.WHITESPACE && c.type() != TokenType.COMMENT) {
                content = true;
            }
        }
        if (content) {
            found.add(new Batch(from, line, script.substring(from)));
        }
        return found;
    }

    private List<List<Tok>> tokens() {
        List<List<Tok>> batches = new ArrayList<>();
        List<Tok> current = new ArrayList<>();
        SqlLexer.Cursor c = new SqlLexer(SqlFlavor.SQLSERVER).cursor(script, 0);
        while (c.next()) {
            TokenType type = c.type();
            int start = c.start();
            int end = c.end();
            if (type == TokenType.WHITESPACE) {
                continue;
            }
            if (type == TokenType.COMMENT) {
                if (script.startsWith("/*", start) && !closedComment(start, end)) {
                    add(start, start + 2, Code.UNTERMINATED_COMMENT, "*/");
                }
                continue;
            }
            boolean counted = type == TokenType.NUMBER && !current.isEmpty() && current.getLast().is("GO")
                    && SqlLexer.lineStartAt(script, current.getLast().start());
            if (type == TokenType.SLASH_TERMINATOR || counted) {
                if (counted) {
                    current.removeLast();
                }
                if (!current.isEmpty()) {
                    batches.add(current);
                    current = new ArrayList<>();
                }
                continue;
            }
            String text = script.substring(start, end);
            // @nome, @@nome, #nome e ##nome arrivano dal lexer in pezzi.
            if ((text.equals("@") || text.equals("#")) && !current.isEmpty() && current.getLast().end() == start
                    && current.getLast().text().equals(text)) {
                Tok first = current.removeLast();
                start = first.start();
                text = first.text() + text;
            } else if (!current.isEmpty() && current.getLast().end() == start
                    && current.getLast().text().matches("@{1,2}|#{1,2}") && text.matches("[\\p{L}\\p{N}_$#]+")) {
                Tok first = current.removeLast();
                start = first.start();
                text = first.text() + text;
                type = TokenType.IDENTIFIER;
            }
            String word = type == TokenType.STRING || type == TokenType.QUOTED_IDENTIFIER ? ""
                    : text.toUpperCase(Locale.ROOT);
            if (type == TokenType.STRING && !closed(text.substring(text.indexOf('\'') + 1), "'")) {
                add(start, start + 1, Code.UNTERMINATED_STRING, "'");
            } else if (type == TokenType.QUOTED_IDENTIFIER) {
                String close = text.startsWith("[") ? "]" : "\"";
                if (!closed(text.substring(1), close)) {
                    add(start, start + 1, Code.UNTERMINATED_NAME, close);
                }
            }
            current.add(new Tok(start, end, type, text, word));
        }
        if (!current.isEmpty()) {
            batches.add(current);
        }
        return batches;
    }

    private boolean closedComment(int start, int end) {
        int depth = 0;
        for (int i = start; i + 1 < end; i++) {
            if (script.startsWith("/*", i)) {
                depth++;
                i++;
            } else if (script.startsWith("*/", i)) {
                depth--;
                i++;
            }
        }
        return depth == 0;
    }

    private static boolean closed(String rest, String quote) {
        return rest.replace(quote + quote, "").endsWith(quote);
    }

    private void batch(List<Tok> t) {
        Set<Integer> unknown = forms(t);
        parens(t);
        blocks(t);
        for (int i = 0; i < t.size(); i++) {
            if (!unknown.contains(i)) {
                local(t, i);
            }
        }
        variables(t);
        temporaries(t);
    }

    /** Segna le istruzioni che cominciano con una parola sconosciuta e ne restituisce i token. */
    private Set<Integer> forms(List<Tok> t) {
        Set<Integer> unknown = new HashSet<>();
        for (int i = 0; i < t.size(); i++) {
            boolean first = i == 0;
            if (!first && !t.get(i - 1).is(";")) {
                continue;
            }
            Tok k = t.get(i);
            if (STARTERS.contains(k.word()) || k.is("(") || k.is(";") || word(t, i + 1).equals(":")) {
                continue;
            }
            // All'inizio di un lotto una procedura si chiama anche senza EXEC.
            Tok next = i + 1 < t.size() ? t.get(i + 1) : null;
            if (first && (next == null || next.variable() || next.type() == TokenType.STRING
                    || next.type() == TokenType.NUMBER || next.is(".") || k.word().startsWith("SP_")
                    || k.word().startsWith("XP_"))) {
                continue;
            }
            add(k.start(), k.end(), Code.UNRECOGNIZED, k.text());
            for (int j = i; j < t.size() && !t.get(j).is(";"); j++) {
                unknown.add(j);
            }
        }
        return unknown;
    }

    private void parens(List<Tok> t) {
        Deque<Tok> open = new ArrayDeque<>();
        for (Tok k : t) {
            if (k.is("(")) {
                open.push(k);
            } else if (k.is(")")) {
                if (open.isEmpty()) {
                    add(k, Code.UNOPENED_PAREN, "(");
                } else {
                    open.pop();
                }
            } else if (k.is(";") && !open.isEmpty()) {
                add(k, Code.UNCLOSED_PAREN, ")");
                open.clear();
            }
        }
        if (!open.isEmpty()) {
            add(t.getLast(), Code.UNCLOSED_PAREN, ")");
        }
    }

    private void blocks(List<Tok> t) {
        Deque<String> open = new ArrayDeque<>();
        for (int i = 0; i < t.size(); i++) {
            Tok k = t.get(i);
            String next = word(t, i + 1);
            if (k.is("CASE")) {
                open.push("CASE");
            } else if (k.is("BEGIN")) {
                if (next.equals("TRAN") || next.equals("TRANSACTION") || next.equals("DISTRIBUTED")
                        || next.equals("DIALOG") || next.equals("CONVERSATION")) {
                    continue;
                }
                open.push(next.equals("TRY") || next.equals("CATCH") ? next : "BEGIN");
                int after = next.equals("TRY") || next.equals("CATCH") ? i + 2 : i + 1;
                if (word(t, after).equals("END")) {
                    // Un CATCH vuoto è ammesso, un blocco o un TRY vuoti no.
                    if (!next.equals("CATCH")) {
                        add(t.get(after), Code.EMPTY_BLOCK, "END");
                    }
                }
            } else if (k.is("END")) {
                if (next.equals("CONVERSATION")) {
                    continue;
                }
                String kind = next.equals("TRY") || next.equals("CATCH") ? next : "";
                String top = open.peek();
                if (top == null || !kind.isEmpty() && !kind.equals(top)
                        || kind.isEmpty() && (top.equals("TRY") || top.equals("CATCH"))) {
                    add(k, Code.END_WITHOUT_BEGIN, "BEGIN");
                    continue;
                }
                open.pop();
                if (kind.equals("TRY")) {
                    int after = word(t, i + 2).equals(";") ? i + 3 : i + 2;
                    if (!word(t, after).equals("BEGIN") || !word(t, after + 1).equals("CATCH")) {
                        add(t.get(Math.min(after, t.size() - 1)), Code.MISSING_CATCH, "BEGIN CATCH");
                    }
                }
            }
        }
        if (!open.isEmpty()) {
            String top = open.peek();
            add(t.getLast(), Code.MISSING_END, top.equals("TRY") || top.equals("CATCH") ? "END " + top : "END");
        }
    }

    /** I controlli che guardano pochi token vicini. */
    private void local(List<Tok> t, int i) {
        Tok k = t.get(i);
        String prev = word(t, i - 1);
        String next = word(t, i + 1);
        Tok after = i + 1 < t.size() ? t.get(i + 1) : k;
        boolean stop = i + 1 >= t.size() || next.equals(")") || next.equals(";");
        // I permessi nominano SELECT, INSERT e le altre senza che siano istruzioni.
        if (sawWord(t, i, "GRANT") || sawWord(t, i, "DENY") || sawWord(t, i, "REVOKE")) {
            return;
        }
        switch (k.word()) {
            case "," -> {
                if (prev.equals("(") || prev.equals("SELECT")) {
                    add(k, Code.EXPECTED_ITEM, ",");
                } else if (next.equals(",") || CLAUSES.contains(next) || stop && !(next.equals(")") && tableList(t, i))) {
                    add(after, Code.EXPECTED_ITEM, ",");
                }
            }
            case "SELECT" -> {
                if (stop || next.equals(",") || next.equals("FROM") || next.equals("WHERE")) {
                    add(after, Code.EXPECTED_AFTER, "SELECT");
                }
            }
            case "FROM", "JOIN" -> {
                if (stop || next.equals(",") || next.equals("WHERE") || next.equals("GROUP") || next.equals("ORDER")
                        || next.equals("ON")) {
                    add(after, Code.EXPECTED_AFTER, k.word());
                }
            }
            case "WHERE", "AND", "OR" -> {
                if (stop || next.equals("GROUP") || next.equals("ORDER") || next.equals("AND") || next.equals("OR")) {
                    add(after, Code.EXPECTED_VALUE, k.word());
                }
            }
            case "=", "<", ">", "+", "-", "/", "%" -> {
                if (stop || next.equals(",") || CLAUSES.contains(next)) {
                    add(after, Code.EXPECTED_VALUE, k.word());
                }
            }
            case "ORDER" -> {
                if (!next.equals("BY") && !next.equals("(") && !prev.equals("FORCE") && i + 1 < t.size()
                        && after.name()) {
                    add(after, Code.EXPECTED_BY, "ORDER");
                } else if (next.equals("BY") && (i + 2 >= t.size() || word(t, i + 2).equals(")")
                        || word(t, i + 2).equals(";"))) {
                    add(t.get(Math.min(i + 2, t.size() - 1)), Code.EXPECTED_AFTER, "ORDER BY");
                }
            }
            case "GROUP" -> {
                if (!next.equals("BY") && after != k && after.name() && after.word().length() != 0
                        && !Set.of("WITHIN", "HASH", "ORDER", "WORKLOAD", "AVAILABILITY", "RESOURCE").contains(prev)
                        && sawSelect(t, i)) {
                    add(after, Code.EXPECTED_BY, "GROUP");
                }
            }
            case "IF", "WHILE" -> {
                if (stop) {
                    add(after, Code.EXPECTED_VALUE, k.word());
                }
            }
            case "VALUES" -> {
                if (!prev.equals("DEFAULT") && !next.equals("(") && sawWord(t, i, "INSERT")) {
                    add(after, Code.EXPECTED_VALUES, "(");
                }
            }
            case "SET" -> {
                if (after.variable() && i + 2 < t.size()) {
                    Tok value = t.get(i + 2);
                    if (value.type() == TokenType.NUMBER || value.type() == TokenType.STRING || value.variable()) {
                        add(value, Code.EXPECTED_ASSIGNMENT, "=");
                    }
                }
            }
            case "DECLARE" -> {
                if (after != k && !after.variable() && TYPES.contains(word(t, i + 2))) {
                    add(after, Code.EXPECTED_VARIABLE, "@");
                } else if (after.variable()) {
                    String type = word(t, i + 2);
                    if (i + 2 >= t.size() || type.equals(";") || type.equals(",") || type.equals("=")) {
                        add(t.get(Math.min(i + 2, t.size() - 1)), Code.EXPECTED_TYPE, after.text());
                    }
                }
            }
            case "CREATE", "ALTER" -> {
                int at = next.equals("OR") && word(t, i + 2).equals("ALTER") ? i + 3 : i + 1;
                String what = word(t, at);
                if (i > 0 && (what.equals("PROC") || what.equals("PROCEDURE") || what.equals("FUNCTION")
                        || what.equals("TRIGGER") || what.equals("VIEW"))
                        && !Set.of("GRANT", "DENY", "REVOKE", "OR", ",").contains(prev)) {
                    add(k, Code.MUST_BE_FIRST, k.word() + " " + what);
                }
            }
            default -> {
            }
        }
    }

    /** SQL Server accetta una virgola finale solo nell'elenco delle colonne di una tabella. */
    private static boolean tableList(List<Tok> t, int i) {
        int depth = 0;
        for (int j = i - 1; j >= 0; j--) {
            if (t.get(j).is(")")) {
                depth++;
            } else if (t.get(j).is("(")) {
                if (depth == 0) {
                    for (int k = j - 1; k >= Math.max(0, j - 8); k--) {
                        if (t.get(k).is("TABLE")) {
                            return true;
                        }
                    }
                    return false;
                }
                depth--;
            }
        }
        return false;
    }

    private static boolean sawSelect(List<Tok> t, int i) {
        return sawWord(t, i, "SELECT");
    }

    private static boolean sawWord(List<Tok> t, int i, String word) {
        for (int j = i - 1; j >= 0 && !t.get(j).is(";"); j--) {
            if (t.get(j).is(word)) {
                return true;
            }
        }
        return false;
    }

    private void variables(List<Tok> t) {
        if (word(t, 0).equals("CREATE") && word(t, 1).equals("RULE")) {
            earlier.clear();
            return;
        }
        Set<String> declared = new HashSet<>();
        int at = word(t, 1).equals("OR") ? 3 : 1;
        boolean header = (word(t, 0).equals("CREATE") || word(t, 0).equals("ALTER"))
                && Set.of("PROC", "PROCEDURE", "FUNCTION", "AGGREGATE").contains(word(t, at));
        boolean declaring = false;
        boolean exec = false;
        int depth = 0;
        for (int i = 0; i < t.size(); i++) {
            Tok k = t.get(i);
            String prev = word(t, i - 1);
            depth += k.is("(") ? 1 : k.is(")") ? -1 : 0;
            if (header && depth <= 0 && k.is("AS") && !prev.equals("EXEC") && !prev.equals("EXECUTE")
                    && !(i > 0 && t.get(i - 1).variable())) {
                header = false;
            }
            // END ed ELSE stanno anche dentro un CASE, nel valore iniziale di una variabile.
            if (k.is(";") || depth <= 0 && NEW_STATEMENT.contains(k.word()) && !k.is("END") && !k.is("ELSE")) {
                declaring = false;
                exec = false;
            }
            if (k.is("DECLARE")) {
                declaring = true;
                depth = 0;
            } else if ((k.is("EXEC") || k.is("EXECUTE")) && !header) {
                exec = true;
            }
            if (!k.variable()) {
                continue;
            }
            String name = k.text().toLowerCase(Locale.ROOT);
            if (header || declaring && depth <= 0 && (prev.equals("DECLARE") || prev.equals(","))) {
                if (!declared.add(name)) {
                    add(k, Code.DECLARED_TWICE, k.text());
                }
            } else if (exec && word(t, i + 1).equals("=") && !prev.equals("EXEC") && !prev.equals("EXECUTE")) {
                continue;
            } else if (!declared.contains(name)) {
                add(k, earlier.contains(name) ? Code.OTHER_BATCH : Code.UNDECLARED, k.text());
            }
        }
        earlier.addAll(declared);
    }

    /** Le colonne di tabelle temporanee e variabili tabella, e le colonne qualificate che non hanno. */
    private void temporaries(List<Tok> t) {
        temps.keySet().removeIf(name -> name.startsWith("@"));
        int from = 0;
        int depth = 0;
        for (int i = 0; i <= t.size(); i++) {
            String w = word(t, i);
            depth += w.equals("(") ? 1 : w.equals(")") ? -1 : 0;
            boolean cut = i == t.size() || w.equals(";") || depth <= 0 && NEW_STATEMENT.contains(w) && !w.equals("SET")
                    && !w.equals("END") && !w.equals("ELSE");
            if (cut && i > from) {
                statement(t, from, i);
                from = i;
            }
        }
    }

    private void statement(List<Tok> t, int from, int to) {
        // Alias e nomi delle sorgenti dell'istruzione; null se lo stesso nome indica due cose.
        Map<String, String> sources = new HashMap<>();
        for (int i = from; i < to; i++) {
            Tok k = t.get(i);
            String prev = word(t, i - 1);
            if (k.is("TABLE") && (prev.equals("CREATE") && i + 1 < to && t.get(i + 1).temp()
                    || i > 0 && t.get(i - 1).variable())) {
                Tok name = prev.equals("CREATE") ? t.get(i + 1) : t.get(i - 1);
                columns(t, prev.equals("CREATE") ? i + 2 : i + 1, name.text().toLowerCase(Locale.ROOT));
            } else if (k.is("TABLE") && prev.equals("ALTER") || k.is("INTO") && !word(t, from).equals("INSERT")) {
                if (i + 1 < t.size()) {
                    temps.remove(t.get(i + 1).text().toLowerCase(Locale.ROOT));
                }
            } else if ((k.is("FROM") || k.is("JOIN")) && i + 1 < t.size()) {
                int j = i + 1;
                String source = t.get(j).text().toLowerCase(Locale.ROOT);
                String visible = source;
                int a = word(t, j + 1).equals("AS") ? j + 2 : j + 1;
                if (a < t.size() && t.get(a).name() && !NEW_STATEMENT.contains(t.get(a).word())
                        && !Set.of("WHERE", "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS", "OUTER", "ON", "GROUP",
                                "ORDER", "WITH", "UNION").contains(t.get(a).word())) {
                    visible = t.get(a).text().toLowerCase(Locale.ROOT);
                }
                if (sources.containsKey(visible) && !source.equals(sources.get(visible))) {
                    sources.put(visible, null);
                } else {
                    sources.put(visible, source);
                }
            }
        }
        for (int i = from; i + 2 < to; i++) {
            if (!word(t, i + 1).equals(".") || word(t, i - 1).equals(".") || word(t, i + 3).equals(".")
                    || word(t, i + 3).equals("(")) {
                continue;
            }
            String source = sources.get(t.get(i).text().toLowerCase(Locale.ROOT));
            Set<String> columns = source == null ? null : temps.get(source);
            Tok column = t.get(i + 2);
            if (columns != null && column.name() && !column.text().startsWith("$")
                    && !columns.contains(bare(column.text()))) {
                add(column, Code.UNKNOWN_TEMP_COLUMN, column.text());
            }
        }
    }

    private void columns(List<Tok> t, int open, String table) {
        if (!word(t, open).equals("(")) {
            temps.remove(table);
            return;
        }
        Set<String> found = new HashSet<>();
        int depth = 0;
        for (int i = open; i < t.size(); i++) {
            Tok k = t.get(i);
            if (depth == 1 && (word(t, i - 1).equals("(") || word(t, i - 1).equals(",")) && k.name()
                    && !NOT_A_COLUMN.contains(k.word())) {
                found.add(bare(k.text()));
            }
            depth += k.is("(") ? 1 : k.is(")") ? -1 : 0;
            if (depth == 0) {
                break;
            }
        }
        temps.put(table, found);
    }

    private static String bare(String name) {
        String n = name.startsWith("[") || name.startsWith("\"")
                ? name.substring(1, Math.max(1, name.length() - 1)) : name;
        return n.toLowerCase(Locale.ROOT);
    }

    private static String word(List<Tok> t, int i) {
        return i >= 0 && i < t.size() ? t.get(i).word() : "";
    }

    private static Set<String> words(String list) {
        return Set.of(list.split(" "));
    }

    private void add(Tok at, Code code, String detail) {
        add(at.start(), at.end(), code, detail);
    }

    private void add(int start, int end, Code code, String detail) {
        out.add(new TsqlProblem(start, end, code, detail));
    }
}
