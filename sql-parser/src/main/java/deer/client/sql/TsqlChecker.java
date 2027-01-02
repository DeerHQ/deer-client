package deer.client.sql;

import deer.client.sql.TsqlProblem.Code;
import deer.client.sql.tsql.TsqlParser;
import deer.client.sql.tsql.TsqlSyntaxError;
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
        checker.grammar(script);
        checker.out.sort(Comparator.comparingInt(TsqlProblem::start));
        return checker.out;
    }

    /** Gli errori dell'albero, dove gli altri controlli non hanno già detto qualcosa. */
    private void grammar(String original) {
        List<TsqlProblem> found = List.copyOf(out);
        for (TsqlSyntaxError e : TsqlParser.parse(original).errors()) {
            int line = script.indexOf('\n', e.start());
            int to = line < 0 ? script.length() : line;
            // Nella stessa istruzione o sulla stessa riga è lo stesso errore visto da un altro controllo.
            if (found.stream().noneMatch(p -> p.certain() && p.start() >= e.from() && p.start() <= to)) {
                add(e.start(), e.end(), e.expected().isEmpty() ? Code.SYNTAX_VALUE : Code.SYNTAX_EXPECTED,
                        e.expected().isEmpty() ? e.found().isEmpty() ? "GO" : e.found() : e.expected());
            }
        }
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
            // Il separatore porta con sé il numero di ripetizioni.
            if (c.type() == TokenType.SLASH_TERMINATOR) {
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
            if (type == TokenType.SLASH_TERMINATOR) {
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
                // AS ROW END delle colonne di periodo non chiude nulla.
                if (next.equals("CONVERSATION") || word(t, i - 1).equals("ROW") && word(t, i - 2).equals("AS")) {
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
                // OPTION (LOOP JOIN, …) è un suggerimento, non un join.
                boolean hint = (prev.equals("LOOP") || prev.equals("HASH") || prev.equals("MERGE"))
                        && (next.equals(",") || next.equals(")"));
                if (!hint && (stop || next.equals(",") || next.equals("WHERE") || next.equals("GROUP") || next.equals("ORDER")
                        || next.equals("ON"))) {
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
            // Una funzione può aprire il corpo senza AS.
            if (header && depth <= 0 && k.is("BEGIN")) {
                header = false;
            }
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
            } else if (k.is("TABLE") && prev.equals("ALTER") && i + 1 < t.size()) {
                altered(t, i + 1, to);
            } else if (k.is("INTO") && !word(t, from).equals("INSERT") && !prev.equals("INSERT")
                    && !prev.equals("MERGE")) {
                if (i + 1 < t.size()) {
                    selectedInto(t, from, i);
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
        unqualified(t, from, to);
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

    /** Le colonne dopo {@code ALTER TABLE #t ADD} o {@code DROP COLUMN}; con altro restano quelle che erano. */
    private void altered(List<Tok> t, int name, int to) {
        String table = t.get(name).text().toLowerCase(Locale.ROOT);
        Set<String> known = temps.get(table);
        if (known == null) {
            return;
        }
        // DROP e ADD aprono un'istruzione nuova: le colonne si leggono oltre il taglio.
        int i = name + 1;
        boolean add = word(t, i).equals("ADD");
        boolean drop = word(t, i).equals("DROP") && word(t, i + 1).equals("COLUMN");
        if (!add && !drop) {
            return;
        }
        int depth = 0;
        for (int j = i + (add ? 1 : 2); j < t.size(); j++) {
            Tok k = t.get(j);
            String prev = word(t, j - 1);
            if (depth == 0 && (k.is(";") || NEW_STATEMENT.contains(k.word()) && !prev.equals(","))) {
                break;
            }
            boolean first = depth == 0 && (j == i + (add ? 1 : 2) || prev.equals(",")
                    || drop && prev.equals("EXISTS"));
            if (first && k.name() && !NOT_A_COLUMN.contains(k.word()) && !k.is("IF")) {
                if (add) {
                    known.add(bare(k.text()));
                } else {
                    known.remove(bare(k.text()));
                }
            }
            depth += k.is("(") ? 1 : k.is(")") ? -1 : 0;
        }
    }

    /** Le colonne di {@code SELECT … INTO #t}; se un nome non si ricava, la tabella resta sconosciuta. */
    private void selectedInto(List<Tok> t, int from, int into) {
        String table = t.get(into + 1).text().toLowerCase(Locale.ROOT);
        temps.remove(table);
        if (!t.get(into + 1).temp()) {
            return;
        }
        int select = into - 1;
        while (select >= from && !t.get(select).is("SELECT")) {
            select--;
        }
        if (select < from) {
            return;
        }
        int item = select + 1;
        if (word(t, item).equals("DISTINCT") || word(t, item).equals("ALL")) {
            item++;
        }
        if (word(t, item).equals("TOP")) {
            item += 2;
            if (word(t, item - 1).equals("(")) {
                while (item < into && !word(t, item - 1).equals(")")) {
                    item++;
                }
            }
        }
        Set<String> found = new HashSet<>();
        int depth = 0;
        for (int i = item; i <= into; i++) {
            String w = i == into ? "," : word(t, i);
            if (depth == 0 && w.equals(",")) {
                if (i == item) {
                    return;
                }
                Tok last = t.get(i - 1);
                String before = i - 2 >= item ? word(t, i - 2) : "";
                if (word(t, item + 1).equals("=")) {
                    found.add(bare(t.get(item).text()));
                } else if (last.name() && !last.is("END") && (i - 1 == item || !before.matches("[-+*/%=&|^]"))) {
                    found.add(bare(last.text()));
                } else {
                    return;
                }
                item = i + 1;
            }
            depth += w.equals("(") ? 1 : w.equals(")") ? -1 : 0;
        }
        temps.put(table, found);
    }

    /** Parole che stanno al posto di una colonna senza esserlo. */
    private static final Set<String> NILADIC = words("NULL CURRENT_TIMESTAMP CURRENT_USER SESSION_USER SYSTEM_USER"
            + " USER CURRENT_DATE DEFAULT");

    /**
     * Le colonne senza nome davanti, quando l'istruzione legge o modifica una sola tabella temporanea. Si
     * guardano solo i posti dove un nome è di sicuro una colonna.
     */
    private void unqualified(List<Tok> t, int from, int to) {
        String first = word(t, from);
        int table = -1;
        int selects = 0;
        for (int i = from; i < to; i++) {
            String w = word(t, i);
            selects += w.equals("SELECT") ? 1 : 0;
            if (w.equals("JOIN") || w.equals("APPLY") || w.equals("UNION") || w.equals("EXISTS")) {
                return;
            }
            if (table < 0 && i + 1 < to && (first.equals("SELECT") && w.equals("FROM")
                    || first.equals("UPDATE") && i == from || first.equals("DELETE") && i == from)) {
                table = first.equals("DELETE") && word(t, i + 1).equals("FROM") ? i + 2 : i + 1;
            }
        }
        if (table < 0 || table >= to || selects > (first.equals("SELECT") ? 1 : 0)) {
            return;
        }
        Set<String> columns = temps.get(t.get(table).text().toLowerCase(Locale.ROOT));
        int after = table + 1;
        // Un'altra sorgente dopo la virgola: il nome potrebbe essere suo.
        if (columns == null || word(t, after).equals(",") || word(t, after + 1).equals(",")
                || word(t, after + 2).equals(",")) {
            return;
        }
        for (int i = from + 1; i < to; i++) {
            Tok k = t.get(i);
            if (!k.name() || NILADIC.contains(k.word()) || k.text().startsWith("$") || k.text().startsWith("@")) {
                continue;
            }
            String prev = word(t, i - 1);
            String next = word(t, i + 1);
            boolean listed = first.equals("SELECT") && i < table && (prev.equals("SELECT") || prev.equals(","))
                    && (next.equals(",") || next.equals("FROM") || next.equals("INTO"));
            boolean compared = (prev.equals("WHERE") || prev.equals("AND") || prev.equals("OR")
                    || first.equals("UPDATE") && (prev.equals("SET") || prev.equals(",")))
                    && (next.equals("=") || next.equals("<") || next.equals(">"));
            if ((listed || compared) && !columns.contains(bare(k.text()))) {
                add(k, Code.UNKNOWN_TEMP_COLUMN, k.text());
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
