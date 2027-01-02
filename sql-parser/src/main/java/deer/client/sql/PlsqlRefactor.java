package deer.client.sql;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Le modifiche guidate al codice PL/SQL: rinomina, estrazione, variabili non
 * usate e stampe di traccia. Lavora sul testo e restituisce il testo nuovo:
 * niente si salva qui. Dove non è sicura si rifiuta, con il motivo.
 */
public final class PlsqlRefactor {
    /** Perché una modifica non si può fare. */
    public enum Reason {
        NOT_A_NAME, NOT_LOCAL, INVALID_NAME, NAME_TAKEN, PARTIAL_SELECTION, EARLY_RETURN, JUMP, LOOP_EXIT, RERAISE,
        LOOP_VARIABLE, INNER_DECLARATION, NO_ROUTINE, NOT_ONE_RESULT
    }

    /** La modifica è rifiutata. */
    public static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final Reason reason;

        Refused(Reason reason) {
            super(reason.name(), null, false, false);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    private static final String MARK = "/*dc-trace*/";
    private static final Pattern TRACES = Pattern.compile("\\r?\\n[ \\t]*/\\*dc-trace\\*/"
            + "DBMS_OUTPUT\\.PUT_LINE\\('[^'\\n]*' \\|\\| [^;\\n]*\\);/\\*dc-trace\\*/");
    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_$#]{0,127}");

    private final String text;
    private final SqlFlavor flavor;
    private final CodeStructure code;
    private final List<Token> tokens;

    public PlsqlRefactor(String text, SqlFlavor flavor) {
        this.text = text;
        this.flavor = flavor;
        this.code = CodeStructure.parse(text, flavor);
        this.tokens = new SqlLexer(flavor).tokenize(text).stream().filter(Token::significant).toList();
    }

    // ------------------------------------------------------------ nomi

    private String word(int i) {
        return i >= 0 && i < tokens.size() ? tokens.get(i).text().toUpperCase(Locale.ROOT) : "";
    }

    private boolean isName(int i) {
        TokenType type = tokens.get(i).type();
        return type == TokenType.IDENTIFIER || type == TokenType.KEYWORD;
    }

    private static boolean renamable(CodeStructure.Node n) {
        return n.routine() || n.kind() == CodeStructure.Kind.VARIABLE || n.kind() == CodeStructure.Kind.CONSTANT
                || n.kind() == CodeStructure.Kind.PARAMETER || n.kind() == CodeStructure.Kind.CURSOR;
    }

    private static boolean nested(CodeStructure.Node n) {
        return n.parent() != null && n.parent().kind() != CodeStructure.Kind.SCRIPT;
    }

    /** Il testo con la variabile, il parametro, il cursore o la routine sotto il cursore rinominati. */
    public String rename(int offset, String newName) {
        CodeStructure.Node target = null;
        for (Token t : tokens) {
            if (t.start() <= offset && offset <= t.end()) {
                target = code.declarationAt(t.start()).orElse(null);
                if (target != null) {
                    break;
                }
            }
        }
        if (target == null || !renamable(target)) {
            throw new Refused(Reason.NOT_A_NAME);
        }
        // Una routine a sé è un oggetto del database: si rinomina dal navigator, non nel testo.
        if (target.routine() && !nested(target)) {
            throw new Refused(Reason.NOT_LOCAL);
        }
        if (!NAME.matcher(newName).matches()) {
            throw new Refused(Reason.INVALID_NAME);
        }
        List<Token> found = uses(target);
        for (Token t : found) {
            if (!newName.equalsIgnoreCase(target.name())
                    && !code.declarations(null, newName, t.start()).isEmpty()) {
                throw new Refused(Reason.NAME_TAKEN);
            }
        }
        StringBuilder out = new StringBuilder(text);
        for (int i = found.size() - 1; i >= 0; i--) {
            out.replace(found.get(i).start(), found.get(i).end(), newName);
        }
        return out.toString();
    }

    /** I punti del testo che si riferiscono alla dichiarazione, lei compresa. */
    private List<Token> uses(CodeStructure.Node target) {
        List<Token> out = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (!isName(i) || !t.text().equalsIgnoreCase(target.name())) {
                continue;
            }
            if (word(i - 1).equals(".")) {
                // «campo» di un record o colonna: solo il nome qualificato con il suo proprietario.
                if (target.parent() != null && target.parent().name().equalsIgnoreCase(word(i - 2))) {
                    out.add(t);
                }
                continue;
            }
            boolean named = word(i + 1).equals("=>") || word(i + 1).equals("=") && word(i + 2).equals(">");
            if (named) {
                if (target.kind() == CodeStructure.Kind.PARAMETER && calls(i, target.parent().name())) {
                    out.add(t);
                }
                continue;
            }
            var declared = code.declarationAt(t.start());
            if (declared.isPresent() && (declared.get() == target || target.routine() && declared.get().routine()
                    && declared.get().parent() == target.parent())) {
                out.add(t);
            }
        }
        return out;
    }

    /** Vero se il token è un argomento di una chiamata alla routine. */
    private boolean calls(int at, String routine) {
        int depth = 0;
        for (int i = at - 1; i > 0; i--) {
            if (word(i).equals(")")) {
                depth++;
            } else if (word(i).equals("(") && depth-- == 0) {
                return word(i - 1).equalsIgnoreCase(routine);
            }
        }
        return false;
    }

    // ------------------------------------------------------------ variabili non usate

    /** Le variabili e costanti dichiarate qui e mai nominate altrove; quelle di specifica restano. */
    public List<CodeStructure.Node> unused() {
        List<CodeStructure.Node> out = new ArrayList<>();
        collectUnused(code.roots(), out);
        return out;
    }

    private void collectUnused(List<CodeStructure.Node> nodes, List<CodeStructure.Node> out) {
        for (CodeStructure.Node n : nodes) {
            if ((n.kind() == CodeStructure.Kind.VARIABLE || n.kind() == CodeStructure.Kind.CONSTANT) && nested(n)
                    && n.parent().kind() != CodeStructure.Kind.PACKAGE
                    && n.parent().kind() != CodeStructure.Kind.TYPE_SPEC) {
                // Nel dubbio (un nome dopo il punto, un ambito non riconosciuto) la variabile è usata.
                if (uses(n).stream().allMatch(t -> t.start() == n.start())) {
                    out.add(n);
                }
            }
            collectUnused(n.children(), out);
        }
    }

    /** Il testo senza le dichiarazioni scelte. */
    public String remove(List<CodeStructure.Node> chosen) {
        StringBuilder out = new StringBuilder(text);
        chosen.stream().sorted(Comparator.comparingInt(CodeStructure.Node::start).reversed()).forEach(n -> {
            int depth = 0;
            for (Token t : tokens) {
                if (t.start() < n.start()) {
                    continue;
                }
                depth += t.text().equals("(") ? 1 : t.text().equals(")") ? -1 : 0;
                if (depth == 0 && t.type() == TokenType.SEMICOLON) {
                    int from = n.start();
                    int to = t.end();
                    while (from > 0 && " \t".indexOf(text.charAt(from - 1)) >= 0) {
                        from--;
                    }
                    int after = to;
                    while (after < text.length() && " \t\r".indexOf(text.charAt(after)) >= 0) {
                        after++;
                    }
                    if ((from == 0 || text.charAt(from - 1) == '\n') && after < text.length()
                            && text.charAt(after) == '\n') {
                        to = after + 1;
                    } else {
                        from = n.start();
                    }
                    out.delete(from, to);
                    return;
                }
            }
        });
        return out.toString();
    }

    // ------------------------------------------------------------ tracce

    /** Le variabili e i parametri di cui si può stampare il valore. */
    public List<CodeStructure.Node> traceable() {
        List<CodeStructure.Node> out = new ArrayList<>();
        collectTraceable(code.roots(), out);
        return out;
    }

    private void collectTraceable(List<CodeStructure.Node> nodes, List<CodeStructure.Node> out) {
        for (CodeStructure.Node n : nodes) {
            String type = n.type().toUpperCase(Locale.ROOT);
            if ((n.kind() == CodeStructure.Kind.VARIABLE || n.kind() == CodeStructure.Kind.PARAMETER)
                    && nested(n) && type.matches("(?s).*(CHAR|NUMBER|INTEGER|INT|DATE|TIMESTAMP|BOOLEAN|BINARY_"
                            + "|FLOAT|DECIMAL|STRING|%TYPE|CLOB).*") && !type.contains("%ROWTYPE")) {
                out.add(n);
            }
            collectTraceable(n.children(), out);
        }
    }

    /** Il testo con una stampa dopo ogni assegnazione delle scelte; per un parametro anche all'inizio. */
    public String addTraces(List<CodeStructure.Node> chosen) {
        Map<Integer, StringBuilder> inserts = new LinkedHashMap<>();
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        for (CodeStructure.Node n : chosen) {
            String print = n.type().toUpperCase(Locale.ROOT).contains("BOOLEAN")
                    ? "CASE WHEN " + n.name() + " THEN 'TRUE' WHEN NOT " + n.name() + " THEN 'FALSE' ELSE 'NULL' END"
                    : n.name();
            String line = MARK + "DBMS_OUTPUT.PUT_LINE('" + n.name() + " = ' || " + print + ");" + MARK;
            List<Integer> places = new ArrayList<>();
            if (n.kind() == CodeStructure.Kind.PARAMETER) {
                int begin = beginOf(n.parent());
                if (begin >= 0) {
                    places.add(begin);
                }
            }
            for (Token use : uses(n)) {
                int i = index(use.start());
                if (use.start() != n.start() && writes(i)) {
                    int end = semicolon(i);
                    if (end >= 0) {
                        places.add(end);
                    }
                }
            }
            for (int at : places.stream().distinct().toList()) {
                Token t = tokens.get(at);
                int start = text.lastIndexOf('\n', t.start()) + 1;
                int indent = start;
                while (indent < text.length() && " \t".indexOf(text.charAt(indent)) >= 0) {
                    indent++;
                }
                String spaces = text.substring(start, indent) + (word(at).equals("BEGIN") ? "    " : "");
                inserts.computeIfAbsent(t.end(), k -> new StringBuilder()).append(newline).append(spaces)
                        .append(line);
            }
        }
        StringBuilder out = new StringBuilder(text);
        inserts.keySet().stream().sorted(Comparator.reverseOrder()).forEach(at -> out.insert((int) at,
                inserts.get(at)));
        return out.toString();
    }

    /** Il testo senza le stampe messe da {@link #addTraces}. */
    public static String removeTraces(String text) {
        return TRACES.matcher(text).replaceAll("");
    }

    private int index(int start) {
        for (int i = 0; i < tokens.size(); i++) {
            if (tokens.get(i).start() == start) {
                return i;
            }
        }
        return -1;
    }

    private boolean assigns(int i) {
        return word(i).startsWith(":=") || word(i).equals(":") && word(i + 1).startsWith("=");
    }

    /** Vero se l'istruzione scrive il nome: assegnazione, anche di un campo, o lista dopo INTO. */
    private boolean writes(int i) {
        int after = i + 1;
        while (word(after).equals(".")) {
            after += 2;
        }
        if (assigns(after)) {
            return true;
        }
        int back = i - 1;
        while (word(back).equals(",") || word(back).equals(".")) {
            back -= 2;
        }
        return word(back).equals("INTO");
    }

    private int semicolon(int i) {
        int depth = 0;
        for (int j = i; j < tokens.size(); j++) {
            depth += word(j).equals("(") ? 1 : word(j).equals(")") ? -1 : 0;
            if (depth <= 0 && tokens.get(j).type() == TokenType.SEMICOLON) {
                return j;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------ blocchi

    /** I BEGIN con il loro END, come indici dei token. */
    private List<int[]> blocks() {
        List<int[]> out = new ArrayList<>();
        List<Integer> open = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) {
            String w = word(i);
            if (w.equals("BEGIN") || w.equals("CASE") || w.equals("LOOP")
                    || w.equals("IF") && !word(i + 1).equals("EXISTS")) {
                open.add(i);
            } else if (w.equals("END") && !open.isEmpty()) {
                int from = open.removeLast();
                if (word(from).equals("BEGIN")) {
                    out.add(new int[] {from, i});
                }
                if (Set.of("IF", "LOOP", "CASE").contains(word(i + 1))) {
                    i++;
                }
            }
        }
        return out;
    }

    /** Il BEGIN del corpo di una routine: il primo, dopo il suo nome, che non è di una routine annidata. */
    private int beginOf(CodeStructure.Node routine) {
        int from = routine.start();
        for (CodeStructure.Node child : routine.children()) {
            if (child.routine()) {
                int begin = beginOf(child);
                if (begin >= 0) {
                    from = Math.max(from, blocks().stream().filter(b -> b[0] == begin)
                            .mapToInt(b -> tokens.get(b[1]).end()).findFirst().orElse(from));
                }
            }
        }
        for (int i = 0; i < tokens.size(); i++) {
            if (tokens.get(i).start() >= from && word(i).equals("BEGIN")) {
                return i;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------ estrazione

    /** Il testo con la selezione spostata in una procedura locale chiamata al suo posto. */
    public String extract(int from, int to, String name) {
        return extract(from, to, name, false);
    }

    /** Come {@link #extract(int, int, String)}; con {@code function} serve una sola variabile scritta. */
    public String extract(int from, int to, String name, boolean function) {
        if (!NAME.matcher(name).matches()) {
            throw new Refused(Reason.INVALID_NAME);
        }
        if (!code.declarations(null, name, from).isEmpty()) {
            throw new Refused(Reason.NAME_TAKEN);
        }
        int first = -1;
        int last = -1;
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.end() > from && t.start() < to) {
                first = first < 0 ? i : first;
                last = i;
            }
        }
        if (first <= 0 || !Set.of(";", "BEGIN", "THEN", "ELSE", "LOOP", ">>").contains(word(first - 1))
                || tokens.get(last).type() != TokenType.SEMICOLON) {
            throw new Refused(Reason.PARTIAL_SELECTION);
        }
        checkExits(first, last);
        int start = tokens.get(first).start();
        int end = tokens.get(last).end();
        CodeStructure.Node routine = routineAt(start);
        int begin = routine == null ? -1 : routine.routine() ? beginOf(routine) : outerBlock(first);
        if (begin < 0 || begin >= first) {
            throw new Refused(Reason.NO_ROUTINE);
        }
        Map<String, String> full = new LinkedHashMap<>();
        Map<String, String> parameters = parameters(first, last, routine, full);
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        int beginLine = text.lastIndexOf('\n', tokens.get(begin).start()) + 1;
        int startLine = text.lastIndexOf('\n', start) + 1;
        String outer = text.substring(beginLine, tokens.get(begin).start());
        outer = outer.isBlank() ? outer : "";
        String inner = text.substring(startLine, start);
        inner = inner.isBlank() ? inner : "";
        String unit = "    ";
        StringBuilder body = new StringBuilder();
        for (String line : text.substring(start, end).split("\r?\n", -1)) {
            String bare = line.startsWith(inner) ? line.substring(inner.length()) : line;
            body.append(outer).append(unit).append(unit).append(unit).append(bare).append(newline);
        }
        String result = null;
        if (function) {
            List<String> written = parameters.entrySet().stream().filter(p -> p.getValue().startsWith("IN OUT "))
                    .map(Map.Entry::getKey).toList();
            if (written.size() != 1) {
                throw new Refused(Reason.NOT_ONE_RESULT);
            }
            result = written.getFirst();
        }
        List<String> declared = new ArrayList<>();
        for (var p : parameters.entrySet()) {
            // Il risultato entra con un altro nome e torna con RETURN.
            declared.add(p.getKey().equals(result) ? "p_" + p.getKey() + " IN " + p.getValue().substring(7)
                    : p.getKey() + " " + p.getValue());
        }
        String header = (function ? "FUNCTION " : "PROCEDURE ") + name
                + (declared.isEmpty() ? "" : "(" + String.join(", ", declared) + ")")
                + (function ? " RETURN " + parameters.get(result).substring(7) : "") + " IS";
        String local = function ? outer + unit + unit + result + " " + full.get(result) + " := p_" + result + ";"
                + newline : "";
        String back = function ? outer + unit + unit + "RETURN " + result + ";" + newline : "";
        String procedure = outer + unit + header + newline + local + outer + unit + "BEGIN" + newline + body + back
                + outer + unit + "END " + name + ";" + newline;
        String call = (function ? result + " := " : "") + name
                + (parameters.isEmpty() ? "" : "(" + String.join(", ", parameters.keySet()) + ")") + ";";
        StringBuilder out = new StringBuilder(text).replace(start, end, call);
        // Un blocco senza sezione DECLARE la riceve.
        boolean declare = !routine.routine() && routine.children().isEmpty()
                && routine.start() == tokens.get(begin).start();
        out.insert(beginLine, declare ? outer + "DECLARE" + newline + procedure : procedure);
        return out.toString();
    }

    private void checkExits(int first, int last) {
        List<String> open = new ArrayList<>();
        for (int i = first; i <= last; i++) {
            String w = word(i);
            if (w.equals("BEGIN") || w.equals("CASE") || w.equals("LOOP")
                    || w.equals("IF") && !word(i + 1).equals("EXISTS")) {
                open.add(w);
            } else if (w.equals("END")) {
                if (open.isEmpty()) {
                    throw new Refused(Reason.PARTIAL_SELECTION);
                }
                open.removeLast();
                if (Set.of("IF", "LOOP", "CASE").contains(word(i + 1))) {
                    i++;
                }
            } else if (open.isEmpty() && (w.equals("ELSE") || w.equals("ELSIF") || w.equals("WHEN")
                    && !word(i - 2).equals("EXIT") || w.equals("EXCEPTION"))) {
                if (!(w.equals("WHEN") && (word(i - 1).equals("EXIT") || word(i - 1).equals("CONTINUE")))) {
                    throw new Refused(Reason.PARTIAL_SELECTION);
                }
            } else if (w.equals("RETURN")) {
                throw new Refused(Reason.EARLY_RETURN);
            } else if (w.equals("GOTO")) {
                throw new Refused(Reason.JUMP);
            } else if ((w.equals("EXIT") || w.equals("CONTINUE")) && !open.contains("LOOP")) {
                throw new Refused(Reason.LOOP_EXIT);
            } else if (w.equals("RAISE") && word(i + 1).equals(";") && !open.contains("BEGIN")) {
                throw new Refused(Reason.RERAISE);
            }
        }
        if (!open.isEmpty()) {
            throw new Refused(Reason.PARTIAL_SELECTION);
        }
    }

    /** La routine, o il blocco di primo livello, che contiene la posizione. */
    private CodeStructure.Node routineAt(int offset) {
        CodeStructure.Node found = null;
        List<CodeStructure.Node> level = code.roots();
        boolean deeper = true;
        while (deeper) {
            deeper = false;
            for (CodeStructure.Node n : level) {
                if (n.start() <= offset) {
                    if (n.routine() && beginOf(n) >= 0 && encloses(beginOf(n), offset)
                            || n.kind() == CodeStructure.Kind.TRIGGER
                            || n.kind() == CodeStructure.Kind.BLOCK && found == null) {
                        found = n;
                    }
                    if (!n.children().isEmpty()) {
                        level = n.children();
                        deeper = true;
                    }
                }
                if (deeper) {
                    break;
                }
            }
        }
        if (found != null) {
            return found;
        }
        // Struttura con più routine sorelle: si cerca quella il cui corpo contiene il punto.
        return all(code.roots()).stream().filter(n -> n.routine() && beginOf(n) >= 0 && encloses(beginOf(n), offset))
                .max(Comparator.comparingInt(CodeStructure.Node::start)).orElse(null);
    }

    private static List<CodeStructure.Node> all(List<CodeStructure.Node> nodes) {
        List<CodeStructure.Node> out = new ArrayList<>();
        for (CodeStructure.Node n : nodes) {
            out.add(n);
            out.addAll(all(n.children()));
        }
        return out;
    }

    private boolean encloses(int begin, int offset) {
        return blocks().stream().anyMatch(b -> b[0] == begin && tokens.get(begin).start() < offset
                && offset < tokens.get(b[1]).start());
    }

    private int outerBlock(int at) {
        return blocks().stream().filter(b -> b[0] < at && at < b[1]).mapToInt(b -> b[0]).min().orElse(-1);
    }

    /** I parametri della procedura estratta: le variabili locali usate nella selezione, con il loro verso. */
    private Map<String, String> parameters(int first, int last, CodeStructure.Node routine,
            Map<String, String> full) {
        int start = tokens.get(first).start();
        int end = tokens.get(last).end();
        Map<CodeStructure.Node, Boolean> used = new LinkedHashMap<>();
        for (int i = first; i <= last; i++) {
            if (!isName(i) || word(i - 1).equals(".")) {
                continue;
            }
            var declared = code.declarationAt(tokens.get(i).start());
            if (declared.isEmpty()) {
                if (loopVariable(i, first)) {
                    throw new Refused(Reason.LOOP_VARIABLE);
                }
                continue;
            }
            CodeStructure.Node n = declared.get();
            if (n.start() >= start && n.start() < end || !inside(n, routine)) {
                continue;
            }
            boolean value = n.kind() == CodeStructure.Kind.VARIABLE || n.kind() == CodeStructure.Kind.CONSTANT
                    || n.kind() == CodeStructure.Kind.PARAMETER;
            if (!value) {
                // Cursori, tipi e routine restano visibili solo se dichiarati nella routine stessa.
                if (n.parent() != routine) {
                    throw new Refused(Reason.INNER_DECLARATION);
                }
                continue;
            }
            // Un argomento nudo di una chiamata può essere di uscita.
            boolean argument = (word(i - 1).equals("(") || word(i - 1).equals(","))
                    && (word(i + 1).equals(")") || word(i + 1).equals(","));
            boolean written = writes(i) || argument && n.kind() == CodeStructure.Kind.VARIABLE;
            used.merge(n, written, Boolean::logicalOr);
        }
        Map<String, String> out = new LinkedHashMap<>();
        used.forEach((n, written) -> {
            String type = n.type().replaceFirst("(?i)^\\s*(IN\\s+OUT|IN|OUT)\\s+", "")
                    .replaceFirst("(?is)\\s*(NOT\\s+NULL|:=|\\bDEFAULT\\b).*$", "")
                    .replaceFirst("(?i)^CONSTANT\\s+", "").replaceAll("\\s*\\([^)]*\\)", "").strip();
            out.put(n.name(), (written ? "IN OUT " : "IN ") + type);
            full.put(n.name(), n.type().replaceFirst("(?i)^\\s*(IN\\s+OUT|IN|OUT)\\s+", "")
                    .replaceFirst("(?is)\\s*(NOT\\s+NULL|:=|\\bDEFAULT\\b).*$", "")
                    .replaceFirst("(?i)^CONSTANT\\s+", "").strip());
        });
        return out;
    }

    private static boolean inside(CodeStructure.Node n, CodeStructure.Node routine) {
        for (CodeStructure.Node p = n.parent(); p != null; p = p.parent()) {
            if (p == routine) {
                return true;
            }
        }
        return false;
    }

    /** Vero se il nome è l'indice di un ciclo FOR aperto prima della selezione. */
    private boolean loopVariable(int at, int first) {
        for (int i = first - 1; i > 0; i--) {
            if (word(i - 1).equals("FOR") && word(i).equals(word(at)) && word(i + 1).equals("IN")) {
                return true;
            }
        }
        return false;
    }
}
