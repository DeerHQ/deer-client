package deer.client.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * La struttura del codice procedurale: routine, parametri, variabili, cursori,
 * tipi e blocchi, con il loro ambito. Legge i soli token, così funziona anche
 * sul codice incompleto: ciò che precede un errore resta. La forma del codice
 * la decide il dialetto: con i lotti ({@code GO}) è T-SQL, altrimenti PL/SQL e
 * i linguaggi che gli somigliano.
 */
public final class CodeStructure {
    /** Il tipo di un elemento. */
    public enum Kind {
        SCRIPT, PACKAGE, PACKAGE_BODY, TYPE_SPEC, TYPE_BODY, PROCEDURE, FUNCTION, TRIGGER, BLOCK, CURSOR, TYPE,
        VARIABLE, CONSTANT, PARAMETER
    }

    /** Un parametro di una routine: la direzione e il predefinito sono vuoti se non scritti. */
    public record Param(String name, String direction, String type, String defaultValue) {
        /** Il parametro come si legge nella firma. */
        public String text() {
            String s = (name + " " + direction + " " + type).replaceAll(" +", " ").strip();
            return defaultValue.isEmpty() ? s : s + " = " + defaultValue;
        }
    }

    /** Un elemento della struttura. */
    public static final class Node {
        private final Kind kind;
        private final String name;
        private final int start;
        private final int line;
        private int end;
        private String type = "";
        private Node parent;
        private final List<Param> params = new ArrayList<>();
        private final List<Node> children = new ArrayList<>();

        private Node(Kind kind, String name, int start, int line, int end) {
            this.kind = kind;
            this.name = name;
            this.start = start;
            this.line = line;
            this.end = end;
        }

        public Kind kind() {
            return kind;
        }

        public String name() {
            return name;
        }

        /** La posizione del nome (o dell'inizio del blocco) nel testo. */
        public int start() {
            return start;
        }

        /** La riga, da 0. */
        public int line() {
            return line;
        }

        /** Il tipo di una variabile o quello restituito da una funzione. */
        public String type() {
            return type;
        }

        public List<Param> params() {
            return params;
        }

        public List<Node> children() {
            return children;
        }

        public Node parent() {
            return parent;
        }

        public boolean routine() {
            return kind == Kind.PROCEDURE || kind == Kind.FUNCTION;
        }

        /** Il nome con parametri e tipo, per elenchi e descrizioni. */
        public String signature() {
            StringBuilder s = new StringBuilder(name);
            if (routine() || !params.isEmpty()) {
                s.append('(').append(String.join(", ", params.stream().map(Param::text).toList())).append(')');
            }
            if (!type.isEmpty()) {
                s.append(kind == Kind.FUNCTION ? " RETURN " : " ").append(type);
            }
            return s.toString();
        }
    }

    /** Una chiamata che si sta scrivendo: le versioni conosciute e il parametro corrente, da 0. */
    public record Call(List<Node> overloads, int argument) {}

    private static final Set<String> TSQL_STARTS = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "SET", "IF",
            "WHILE", "BEGIN", "END", "DECLARE", "EXEC", "EXECUTE", "RETURN", "PRINT", "WITH", "MERGE", "OPEN", "FETCH");

    private final Node root;
    private final List<Token> tokens;

    private CodeStructure(Node root, List<Token> tokens) {
        this.root = root;
        this.tokens = tokens;
    }

    /** Analizza il testo. */
    public static CodeStructure parse(String text, SqlFlavor flavor) {
        Node root = new Node(Kind.SCRIPT, "", 0, 0, text.length());
        List<Token> tokens = significant(text, flavor);
        new Parser(text, flavor, tokens, root).run();
        return new CodeStructure(root, tokens);
    }

    /** Gli elementi di primo livello. */
    public List<Node> roots() {
        return root.children;
    }

    private Node innermost(int offset) {
        Node node = root;
        boolean deeper = true;
        while (deeper) {
            deeper = false;
            for (Node child : node.children) {
                boolean scope = !child.children.isEmpty() || child.routine() || child.kind == Kind.BLOCK;
                if (scope && child.start <= offset && offset <= child.end) {
                    node = child;
                    deeper = true;
                    break;
                }
            }
        }
        return node;
    }

    /** Gli elementi visibili nella posizione, dall'ambito più interno; il nome più vicino nasconde gli altri. */
    public List<Node> visible(int offset) {
        List<Node> out = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (Node scope = innermost(offset); scope != null; scope = scope.parent) {
            Set<String> here = new java.util.HashSet<>();
            for (Node n : members(scope)) {
                boolean declared = n.routine() || n.start <= offset;
                if (n.kind != Kind.BLOCK && declared && !seen.contains(key(n.name))) {
                    out.add(n);
                    here.add(key(n.name));
                }
            }
            seen.addAll(here);
        }
        return out;
    }

    /** I membri di un ambito: al corpo di un package si aggiunge ciò che la specifica dichiara. */
    private List<Node> members(Node scope) {
        if (scope.kind != Kind.PACKAGE_BODY) {
            return scope.children;
        }
        List<Node> out = new ArrayList<>(scope.children);
        for (Node n : scope.parent.children) {
            if (n.kind == Kind.PACKAGE && key(n.name).equals(key(scope.name))) {
                for (Node m : n.children) {
                    if (!m.routine()) {
                        out.add(m);
                    }
                }
            }
        }
        return out;
    }

    /**
     * Le dichiarazioni di un nome visibile nella posizione: più d'una per le
     * routine sovraccaricate. Con un qualificatore si cerca tra i membri del
     * package o della routine con quel nome.
     */
    public List<Node> declarations(String qualifier, String name, int offset) {
        List<Node> found = new ArrayList<>();
        if (qualifier != null && !qualifier.isEmpty()) {
            for (Node owner : all()) {
                if (owner.kind != Kind.BLOCK && key(owner.name).equals(key(qualifier))) {
                    owner.children.stream().filter(n -> key(n.name).equals(key(name))).forEach(found::add);
                }
            }
            return found;
        }
        return visible(offset).stream().filter(n -> key(n.name).equals(key(name))).toList();
    }

    /** La dichiarazione del nome scritto nella posizione, se è nel testo. */
    public Optional<Node> declarationAt(int offset) {
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (offset < t.start() || offset >= t.end() || !word(t)) {
                continue;
            }
            String qualifier = i >= 2 && tokens.get(i - 1).text().equals(".") ? tokens.get(i - 2).text() : null;
            List<Node> found = declarations(qualifier, t.text(), offset);
            if (found.isEmpty() && qualifier != null) {
                found = declarations(null, t.text(), offset);
            }
            // Sulla definizione o sulla dichiarazione stessa si resta lì.
            for (Node n : found) {
                if (n.start == t.start()) {
                    return Optional.of(n);
                }
            }
            // Di una routine dichiarata e definita conta la definizione.
            Node first = found.isEmpty() ? null : found.getFirst();
            return found.stream().filter(n -> !n.children.isEmpty()).findFirst().or(() -> Optional.ofNullable(first));
        }
        return Optional.empty();
    }

    /** La chiamata aperta nella posizione: tra parentesi, o dopo {@code EXEC} nome. */
    public Optional<Call> callAt(int offset) {
        return invocationAt(offset).flatMap(i -> call(i, offset));
    }

    /**
     * La chiamata che si sta scrivendo, anche se la routine non è dichiarata nel testo.
     *
     * @param qualifier il nome prima del punto, o {@code null}
     * @param name il nome della routine
     * @param argument l'indice del parametro corrente
     * @param exec vero dopo {@code EXEC}: gli argomenti stanno senza parentesi
     */
    public record Invocation(String qualifier, String name, int argument, boolean exec) {}

    /** La chiamata alla posizione: nome e argomento corrente. */
    public Optional<Invocation> invocationAt(int offset) {
        int last = -1;
        while (last + 1 < tokens.size() && tokens.get(last + 1).end() <= offset) {
            last++;
        }
        int depth = 0;
        int commas = 0;
        for (int i = last; i >= 0; i--) {
            Token t = tokens.get(i);
            String s = t.text().toUpperCase(Locale.ROOT);
            if (t.type() == TokenType.SEMICOLON || t.type() == TokenType.SLASH_TERMINATOR) {
                break;
            }
            if (s.equals(")")) {
                depth++;
            } else if (s.equals("(")) {
                if (depth == 0) {
                    return i == 0 ? Optional.empty() : invocation(i - 1, commas, false);
                }
                depth--;
            } else if (s.equals(",") && depth == 0) {
                commas++;
            } else if (depth == 0 && (s.equals("EXEC") || s.equals("EXECUTE"))) {
                int name = i + 1;
                while (name + 2 <= last && tokens.get(name + 1).text().equals(".")) {
                    name += 2;
                }
                return name <= last ? invocation(name, commas, true) : Optional.empty();
            }
        }
        return Optional.empty();
    }

    private Optional<Invocation> invocation(int name, int argument, boolean exec) {
        Token t = tokens.get(name);
        if (!word(t)) {
            return Optional.empty();
        }
        String qualifier = name >= 2 && tokens.get(name - 1).text().equals(".") ? tokens.get(name - 2).text() : null;
        return Optional.of(new Invocation(qualifier, t.text(), argument, exec));
    }

    private Optional<Call> call(Invocation i, int offset) {
        List<Node> found = declarations(i.qualifier(), i.name(), offset);
        if (found.isEmpty() && i.qualifier() != null) {
            found = declarations(null, i.name(), offset);
        }
        List<Node> routines = found.stream().filter(Node::routine).toList();
        return routines.isEmpty() ? Optional.empty() : Optional.of(new Call(routines, i.argument()));
    }

    private List<Node> all() {
        List<Node> out = new ArrayList<>();
        collect(root, out);
        return out;
    }

    private static void collect(Node node, List<Node> out) {
        for (Node n : node.children) {
            out.add(n);
            collect(n, out);
        }
    }

    /**
     * La specifica e il corpo di un package o di un tipo scritti nello stesso
     * testo, ognuno intero; un solo elemento se il testo non li ha entrambi.
     */
    public static List<String> specAndBody(String text, SqlFlavor flavor) {
        List<Token> t = significant(text, flavor);
        boolean spec = false;
        for (int i = 0; i < t.size(); i++) {
            if (!t.get(i).text().equalsIgnoreCase("CREATE")) {
                continue;
            }
            int j = afterModifiers(t, i + 1);
            String what = upper(t, j);
            if (what.equals("PACKAGE") || what.equals("TYPE")) {
                if (!upper(t, j + 1).equals("BODY")) {
                    spec = true;
                } else if (spec) {
                    int at = t.get(i).start();
                    return List.of(text.substring(0, at).strip() + "\n", text.substring(at).strip() + "\n");
                }
            }
        }
        return List.of(text);
    }

    /**
     * Il codice di un oggetto nuovo a partire da uno scritto: cambia il nome
     * nell'intestazione e dopo {@code END}, e l'istruzione diventa un
     * {@code CREATE} semplice, che non sostituisce nulla.
     */
    public static String renamed(String text, String newName, SqlFlavor flavor) {
        List<Token> t = significant(text, flavor);
        record Change(int start, int end, String with) {}
        List<Change> changes = new ArrayList<>();
        String old = null;
        for (int i = 0; i < t.size(); i++) {
            String s = upper(t, i);
            if (s.equals("ALTER") && upper(t, i + 1).equals("TRIGGER")) {
                // DBMS_METADATA aggiunge ENABLE o DISABLE: deve riguardare la copia, non l'originale.
                int j = i + 2;
                while (upper(t, j + 1).equals(".")) {
                    j += 2;
                }
                if (Set.of("ENABLE", "DISABLE").contains(upper(t, j + 1))) {
                    changes.add(new Change(t.get(j).start(), t.get(j).end(), newName));
                }
            } else if (s.equals("CREATE") && header(t, i)) {
                int j = afterModifiers(t, i + 1);
                changes.add(new Change(t.get(i).start(), t.get(j - 1).end(), "CREATE"));
                j++;
                if (upper(t, j).equals("BODY")) {
                    j++;
                }
                while (upper(t, j + 1).equals(".")) {
                    j += 2;
                }
                if (j < t.size()) {
                    old = unquoted(t.get(j).text());
                    changes.add(new Change(t.get(j).start(), t.get(j).end(), newName));
                    i = j;
                }
            } else if (s.equals("END") && old != null && i + 1 < t.size() && key(t.get(i + 1).text()).equals(key(old))) {
                changes.add(new Change(t.get(i + 1).start(), t.get(i + 1).end(), newName));
            }
        }
        StringBuilder out = new StringBuilder(text);
        for (int i = changes.size() - 1; i >= 0; i--) {
            out.replace(changes.get(i).start(), changes.get(i).end(), changes.get(i).with());
        }
        return out.toString();
    }

    private static boolean header(List<Token> t, int create) {
        return Set.of("PACKAGE", "TYPE", "PROCEDURE", "PROC", "FUNCTION", "TRIGGER")
                .contains(upper(t, afterModifiers(t, create + 1)));
    }

    private static int afterModifiers(List<Token> t, int i) {
        while (Set.of("OR", "REPLACE", "ALTER", "EDITIONABLE", "NONEDITIONABLE").contains(upper(t, i))) {
            i++;
        }
        return i;
    }

    private static String upper(List<Token> t, int i) {
        return i >= 0 && i < t.size() ? t.get(i).text().toUpperCase(Locale.ROOT) : "";
    }

    private static boolean word(Token t) {
        if (t.type() == TokenType.IDENTIFIER || t.type() == TokenType.KEYWORD
                || t.type() == TokenType.QUOTED_IDENTIFIER) {
            return true;
        }
        return t.text().startsWith("@");
    }

    private static String unquoted(String name) {
        if (name.length() > 1 && "\"[`".indexOf(name.charAt(0)) >= 0) {
            return name.substring(1, name.length() - 1);
        }
        return name;
    }

    private static String key(String name) {
        return unquoted(name).toUpperCase(Locale.ROOT);
    }

    /** I token che contano, con {@code @nome} in un pezzo solo. */
    private static List<Token> significant(String text, SqlFlavor flavor) {
        List<Token> out = new ArrayList<>();
        for (Token t : new SqlLexer(flavor).tokenize(text)) {
            if (!t.significant()) {
                continue;
            }
            if (!out.isEmpty()) {
                Token before = out.getLast();
                if (before.end() == t.start() && (before.text().equals("@") || before.text().equals("@@"))) {
                    out.set(out.size() - 1, new Token(t.text().equals("@") ? TokenType.OPERATOR : TokenType.IDENTIFIER,
                            before.start(), t.end(), before.text() + t.text()));
                    continue;
                }
            }
            out.add(t);
        }
        return out;
    }

    private static final class Parser {
        private static final class Frame {
            private final Node node;
            private boolean declaring;
            private int cases;

            private Frame(Node node, boolean declaring) {
                this.node = node;
                this.declaring = declaring;
            }
        }

        private final String text;
        private final SqlFlavor flavor;
        private final List<Token> t;
        private final List<Frame> stack = new ArrayList<>();
        private final int[] lines;

        Parser(String text, SqlFlavor flavor, List<Token> tokens, Node root) {
            this.text = text;
            this.flavor = flavor;
            this.t = tokens;
            stack.add(new Frame(root, false));
            lines = text.chars().filter(c -> c == '\n').count() == 0 ? new int[0] : newlines(text);
        }

        private static int[] newlines(String text) {
            return java.util.stream.IntStream.range(0, text.length()).filter(i -> text.charAt(i) == '\n').toArray();
        }

        private int line(int offset) {
            int at = java.util.Arrays.binarySearch(lines, offset);
            return at >= 0 ? at : -at - 1;
        }

        private Frame top() {
            return stack.getLast();
        }

        private String at(int i) {
            return upper(t, i);
        }

        private Node add(Kind kind, String name, int start) {
            Node parent = top().node;
            Node n = new Node(kind, name, start, line(start), text.length());
            n.parent = parent;
            parent.children.add(n);
            return n;
        }

        private void pop(int end) {
            if (stack.size() > 1) {
                stack.removeLast().node.end = end;
            }
        }

        void run() {
            boolean start = true;
            for (int i = 0; i < t.size(); i++) {
                Token token = t.get(i);
                if (token.type() == TokenType.SLASH_TERMINATOR) {
                    while (stack.size() > 1) {
                        pop(token.start());
                    }
                    start = true;
                    continue;
                }
                if (token.type() == TokenType.SEMICOLON) {
                    if (top().node.kind == Kind.TYPE_SPEC) {
                        pop(token.end());
                    }
                    start = true;
                    continue;
                }
                boolean wasStart = start;
                start = false;
                String s = at(i);
                if (s.equals("BEGIN")) {
                    if (begin(i)) {
                        start = true;
                    }
                } else if (s.equals("CASE")) {
                    top().cases++;
                } else if (s.equals("END")) {
                    i = end(i);
                } else if (flavor.batches()) {
                    i = transact(i);
                } else if (s.equals("DECLARE")) {
                    if (top().node.kind == Kind.TRIGGER && !top().declaring) {
                        top().declaring = true;
                    } else {
                        Node block = add(Kind.BLOCK, "DECLARE", token.start());
                        stack.add(new Frame(block, true));
                    }
                    start = true;
                } else if (s.equals("CREATE")) {
                    i = create(i);
                    start = true;
                } else if ((s.equals("PROCEDURE") || s.equals("FUNCTION")) && i + 1 < t.size() && word(t.get(i + 1))
                        && !Set.of("END", "DROP", "ALTER", "ON").contains(at(i - 1))) {
                    i = routine(i);
                    start = true;
                } else if (top().declaring && wasStart && word(token)) {
                    i = declaration(i);
                }
            }
        }

        private boolean begin(int i) {
            String next = at(i + 1);
            if (next.equals(";") || Set.of("TRAN", "TRANSACTION", "DISTRIBUTED", "DIALOG", "CONVERSATION", "WORK")
                    .contains(next)) {
                return false;
            }
            Frame f = top();
            boolean header = f.node.kind == Kind.TRIGGER && f.node.children.isEmpty();
            if (!flavor.batches() && (f.declaring || header)) {
                f.declaring = false;
            } else {
                String name = next.equals("TRY") || next.equals("CATCH") ? "BEGIN " + next : "BEGIN";
                stack.add(new Frame(add(Kind.BLOCK, name, t.get(i).start()), false));
            }
            return true;
        }

        private int end(int i) {
            String next = at(i + 1);
            if (next.equals("IF") || next.equals("LOOP") || next.equals("CONVERSATION")) {
                return i + 1;
            }
            Frame f = top();
            if (next.equals("CASE")) {
                f.cases = Math.max(0, f.cases - 1);
                return i + 1;
            }
            if (f.cases > 0) {
                f.cases--;
                return i;
            }
            // In T-SQL una routine finisce con il lotto, non con END.
            if (!flavor.batches() || f.node.kind == Kind.BLOCK) {
                pop(t.get(i).end());
            }
            return next.equals("TRY") || next.equals("CATCH") ? i + 1 : i;
        }

        private int create(int i) {
            int j = afterModifiers(t, i + 1);
            String what = at(j);
            if (what.equals("PROCEDURE") || what.equals("FUNCTION")) {
                return j + 1 < t.size() ? routine(j) : j;
            }
            if (!what.equals("PACKAGE") && !what.equals("TYPE") && !what.equals("TRIGGER")) {
                return j - 1;
            }
            j++;
            boolean body = at(j).equals("BODY");
            if (body) {
                j++;
            }
            while (at(j + 1).equals(".")) {
                j += 2;
            }
            if (j >= t.size()) {
                return j;
            }
            // Un CREATE nuovo chiude ciò che il precedente ha lasciato aperto.
            while (stack.size() > 1) {
                pop(t.get(i).start());
            }
            Kind kind = what.equals("TRIGGER") ? Kind.TRIGGER
                    : what.equals("PACKAGE") ? body ? Kind.PACKAGE_BODY : Kind.PACKAGE
                    : body ? Kind.TYPE_BODY : Kind.TYPE_SPEC;
            Node n = add(kind, unquoted(t.get(j).text()), t.get(j).start());
            stack.add(new Frame(n, kind != Kind.TRIGGER && kind != Kind.TYPE_SPEC));
            if (kind == Kind.TRIGGER) {
                return j;
            }
            while (j + 1 < t.size() && !at(j).equals("IS") && !at(j).equals("AS")
                    && t.get(j + 1).type() != TokenType.SEMICOLON) {
                j++;
            }
            return j;
        }

        /** Da {@code PROCEDURE} o {@code FUNCTION}: la firma e, se c'è un corpo, il suo ambito. */
        private int routine(int i) {
            Kind kind = at(i).equals("FUNCTION") ? Kind.FUNCTION : Kind.PROCEDURE;
            int j = i + 1;
            while (at(j + 1).equals(".")) {
                j += 2;
            }
            if (j >= t.size()) {
                return j;
            }
            Node n = add(kind, unquoted(t.get(j).text()), t.get(j).start());
            stack.add(new Frame(n, true));
            j++;
            if (at(j).equals("(")) {
                j = parameters(j, n);
            }
            int returns = -1;
            int depth = 0;
            for (; j < t.size(); j++) {
                String s = at(j);
                if (s.equals("(")) {
                    depth++;
                } else if (depth > 0) {
                    depth -= s.equals(")") ? 1 : 0;
                } else if (s.equals("RETURN") || s.equals("RETURNS")) {
                    returns = j + 1;
                } else if (s.equals("IS") || s.equals("AS") || s.equals(";") || s.equals(",") || s.equals(")")) {
                    break;
                } else if (t.get(j).type() == TokenType.SLASH_TERMINATOR) {
                    break;
                }
            }
            if (returns > 0 && returns < t.size()) {
                n.type = at(returns);
            }
            if (!at(j).equals("IS") && !at(j).equals("AS")) {
                // Solo la dichiarazione, senza corpo.
                pop(j < t.size() ? t.get(j).start() : text.length());
                return j - 1;
            }
            if (flavor.dollarQuotes() && j + 1 < t.size() && t.get(j + 1).text().startsWith("$")) {
                dollarBody(t.get(j + 1));
                pop(t.get(j + 1).end());
                return j + 1;
            }
            return j;
        }

        /** Il corpo tra {@code $$} è codice: si legge dentro la routine. */
        private void dollarBody(Token body) {
            String s = body.text();
            int open = s.indexOf('$', 1) + 1;
            int close = s.lastIndexOf('$', s.length() - 2);
            if (open <= 0 || close < open) {
                return;
            }
            String inner = " ".repeat(body.start() + open)
                    + s.substring(open, close);
            // Gli a capo di prima restano al loro posto, per avere le righe giuste.
            char[] padded = inner.toCharArray();
            for (int i = 0; i < body.start(); i++) {
                if (text.charAt(i) == '\n') {
                    padded[i] = '\n';
                }
            }
            String whole = new String(padded);
            Parser p = new Parser(whole, flavor, significant(whole, flavor), top().node);
            p.stack.getFirst().declaring = false;
            p.run();
        }

        /** Dalla parentesi aperta: i parametri PL/SQL, fino alla parentesi che la chiude. */
        private int parameters(int open, Node routine) {
            int depth = 0;
            int from = open + 1;
            for (int j = open; j < t.size(); j++) {
                String s = at(j);
                if (s.equals("(")) {
                    depth++;
                } else if (s.equals(")")) {
                    depth--;
                }
                if (depth == 0 || depth == 1 && s.equals(",")) {
                    parameter(from, j, routine);
                    from = j + 1;
                    if (depth == 0) {
                        return j + 1;
                    }
                } else if (t.get(j).type() == TokenType.SEMICOLON) {
                    return j;
                }
            }
            parameter(from, t.size(), routine);
            return t.size();
        }

        private void parameter(int from, int to, Node routine) {
            if (from >= to || !word(t.get(from))) {
                return;
            }
            int j = from + 1;
            StringBuilder direction = new StringBuilder();
            while (j < to && Set.of("IN", "OUT", "INOUT", "NOCOPY", "AS").contains(at(j))) {
                if (!at(j).equals("AS")) {
                    direction.append(direction.isEmpty() ? "" : " ").append(at(j));
                }
                j++;
            }
            int type = j;
            while (j < to && !Set.of("DEFAULT", "=", "OUTPUT", "OUT", "READONLY").contains(at(j))
                    && !(at(j).equals(":") && at(j + 1).equals("="))) {
                j++;
            }
            String typeText = source(type, j);
            if (j < to && (at(j).equals("OUTPUT") || at(j).equals("OUT") || at(j).equals("READONLY"))) {
                direction.append(at(j));
                j++;
            }
            String value = "";
            if (j < to) {
                int after = at(j).equals(":") ? j + 2 : j + 1;
                int last = to;
                if (last > after && (at(last - 1).equals("OUTPUT") || at(last - 1).equals("OUT"))) {
                    direction.append(at(last - 1));
                    last--;
                }
                value = source(after, last);
            }
            Param param = new Param(t.get(from).text(), direction.toString(), typeText, value);
            routine.params.add(param);
            Node n = add(Kind.PARAMETER, param.name(), t.get(from).start());
            n.type = (param.direction() + " " + param.type()).strip();
        }

        private String source(int from, int to) {
            return from < to && to <= t.size()
                    ? text.substring(t.get(from).start(), t.get(to - 1).end()).replaceAll("\\s+", " ") : "";
        }

        private int semicolon(int i) {
            int depth = 0;
            for (int j = i; j < t.size(); j++) {
                depth += at(j).equals("(") ? 1 : at(j).equals(")") ? -1 : 0;
                if (depth <= 0 && t.get(j).type() == TokenType.SEMICOLON
                        || t.get(j).type() == TokenType.SLASH_TERMINATOR) {
                    return j;
                }
            }
            return t.size();
        }

        private int declaration(int i) {
            String s = at(i);
            if (Set.of("PRAGMA", "MEMBER", "STATIC", "CONSTRUCTOR", "MAP", "ORDER", "OVERRIDING", "FINAL", "NOT",
                    "INSTANTIABLE", "LANGUAGE", "PROCEDURE", "FUNCTION").contains(s)) {
                return i;
            }
            int end = semicolon(i);
            if ((s.equals("CURSOR") || s.equals("TYPE") || s.equals("SUBTYPE")) && i + 1 < end) {
                add(s.equals("CURSOR") ? Kind.CURSOR : Kind.TYPE, unquoted(t.get(i + 1).text()), t.get(i + 1).start());
            } else if (i + 1 < end && (word(t.get(i + 1)))) {
                boolean constant = at(i + 1).equals("CONSTANT");
                int type = constant ? i + 2 : i + 1;
                int j = type;
                while (j < end && !at(j).equals("DEFAULT") && !at(j).equals(":")) {
                    j++;
                }
                Node n = add(constant ? Kind.CONSTANT : Kind.VARIABLE, t.get(i).text(), t.get(i).start());
                n.type = source(type, j);
            } else {
                return i;
            }
            return end - 1;
        }

        /** Le istruzioni T-SQL che dichiarano qualcosa. */
        private int transact(int i) {
            String s = at(i);
            if (s.equals("DECLARE")) {
                return declare(i);
            }
            if (!s.equals("CREATE") && !s.equals("ALTER")) {
                return i;
            }
            int j = afterModifiers(t, i + 1);
            String what = at(j);
            if (!Set.of("PROCEDURE", "PROC", "FUNCTION", "TRIGGER").contains(what)) {
                return i;
            }
            j++;
            while (at(j + 1).equals(".")) {
                j += 2;
            }
            if (j >= t.size()) {
                return j;
            }
            Kind kind = what.equals("FUNCTION") ? Kind.FUNCTION
                    : what.equals("TRIGGER") ? Kind.TRIGGER : Kind.PROCEDURE;
            while (stack.size() > 1) {
                pop(t.get(i).start());
            }
            Node n = add(kind, unquoted(t.get(j).text()), t.get(j).start());
            stack.add(new Frame(n, false));
            j++;
            if (kind == Kind.TRIGGER) {
                return j - 1;
            }
            boolean wrapped = at(j).equals("(");
            if (wrapped) {
                j++;
            }
            int from = j;
            int depth = 0;
            for (; j < t.size() && t.get(j).type() != TokenType.SLASH_TERMINATOR; j++) {
                String w = at(j);
                if (depth == 0 && (wrapped ? w.equals(")") : w.equals("AS") || w.equals("WITH") || w.equals("FOR"))) {
                    break;
                }
                depth += w.equals("(") ? 1 : w.equals(")") ? -1 : 0;
                if (depth == 0 && w.equals(",")) {
                    parameter(from, j, n);
                    from = j + 1;
                }
            }
            parameter(from, Math.min(j, t.size()), n);
            while (j < t.size() && !at(j).equals("AS") && !at(j).equals("BEGIN")
                    && t.get(j).type() != TokenType.SLASH_TERMINATOR) {
                if (at(j).equals("RETURNS")) {
                    n.type = at(j + 1);
                }
                j++;
            }
            return at(j).equals("AS") ? j : j - 1;
        }

        private int declare(int i) {
            int j = i + 1;
            while (j < t.size() && word(t.get(j))) {
                Token name = t.get(j);
                boolean cursor = at(j + 1).equals("CURSOR");
                int type = j + 1;
                int depth = 0;
                int k = type;
                int value = -1;
                for (; k < t.size(); k++) {
                    String w = at(k);
                    if (depth == 0 && (w.equals(",") || w.equals(";") || k > type && TSQL_STARTS.contains(w)
                            || t.get(k).type() == TokenType.SLASH_TERMINATOR)) {
                        break;
                    }
                    depth += w.equals("(") ? 1 : w.equals(")") ? -1 : 0;
                    if (depth == 0 && w.equals("=") && value < 0) {
                        value = k;
                    }
                }
                // Le variabili T-SQL valgono fino alla fine del lotto, non del blocco.
                Frame block = null;
                List<Frame> blocks = new ArrayList<>();
                while (top().node.kind == Kind.BLOCK) {
                    block = stack.removeLast();
                    blocks.add(block);
                }
                Node n = add(cursor ? Kind.CURSOR : Kind.VARIABLE, name.text(), name.start());
                n.type = cursor ? "" : source(type, value < 0 ? k : value);
                stack.addAll(blocks.reversed());
                if (!at(k).equals(",")) {
                    return k - 1;
                }
                j = k + 1;
            }
            return j - 1;
        }
    }
}
