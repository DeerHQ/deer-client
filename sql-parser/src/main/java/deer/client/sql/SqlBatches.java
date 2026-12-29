package deer.client.sql;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Tiene insieme le istruzioni di SQL Server che devono arrivare al server con
 * un invio solo. Una variabile vive fino alla fine del suo lotto: un
 * {@code DECLARE} si unisce alle istruzioni che seguono fino all'ultima che ne
 * usa una variabile o un cursore, e comunque non oltre il {@code GO}. Le
 * istruzioni dopo l'ultimo uso restano a sé: chi esegue quella sotto il
 * cursore non fa partire anche ciò che non c'entra. Una volta incontrato un
 * {@code RETURN}, anche le istruzioni successive fino a {@code GO} fanno parte
 * dello stesso invio: il server deve poter terminare il lotto.
 */
final class SqlBatches implements SqlScriptSplitter.Sink {
    private static final Pattern DECLARE = Pattern.compile("\\bDECLARE\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RETURN = Pattern.compile("\\bRETURN\\b", Pattern.CASE_INSENSITIVE);

    private static final Set<String> UNITED = Set.of("UNION", "ALL", "EXCEPT", "INTERSECT");

    /** Un'istruzione come la divide il punto e virgola. */
    private record Piece(int start, int end) {}

    private final SqlLexer lexer;
    private final String script;
    private final SqlScriptSplitter.Sink out;
    private final List<Piece> pieces = new ArrayList<>();
    /** Ciò che si è già letto di ogni istruzione: più {@code DECLARE} guardano le stesse. */
    private final Map<Integer, Facts> facts = new HashMap<>();

    SqlBatches(SqlLexer lexer, String script, SqlScriptSplitter.Sink out) {
        this.lexer = lexer;
        this.script = script;
        this.out = out;
    }

    /**
     * Vero se un'istruzione conserva le variabili o il flusso di controllo di un lotto.
     *
     * @param sql l'istruzione
     * @param flavor il dialetto
     * @return vero se contiene un {@code DECLARE} o un {@code RETURN} fuori dal corpo di una routine
     */
    static boolean needsBatch(String sql, SqlFlavor flavor) {
        if (!flavor.batches() || (!DECLARE.matcher(sql).find() && !RETURN.matcher(sql).find())) {
            return false;
        }
        Facts facts = Facts.of(words(new SqlLexer(flavor), sql, 0, sql.length()));
        return facts.exitsBatch() || facts.declares() && !facts.routine();
    }

    /** Quante {@code SELECT} ci sono fuori dalle parentesi, contando una volta quelle unite da {@code UNION}. */
    static int reads(String sql, SqlFlavor flavor) {
        int depth = 0;
        int reads = 0;
        String before = "";
        for (Token t : words(new SqlLexer(flavor), sql, 0, sql.length())) {
            String word = t.type() == TokenType.QUOTED_IDENTIFIER ? "" : t.text().toUpperCase(Locale.ROOT);
            if (word.equals("(")) {
                depth++;
            } else if (word.equals(")")) {
                depth--;
            } else if (depth == 0 && word.equals("SELECT") && !UNITED.contains(before)) {
                reads++;
            }
            before = word;
        }
        return reads;
    }

    @Override
    public boolean begins(int start) {
        return true;
    }

    @Override
    public void statement(int start, int end) {
        pieces.add(new Piece(start, end));
    }

    /** Fine del lotto: ciò che è stato raccolto si unisce dove serve e si consegna. */
    @Override
    public void separator() {
        int i = 0;
        while (i < pieces.size()) {
            Piece first = pieces.get(i);
            int last = lastPiece(i);
            if (!out.begins(first.start())) {
                return;
            }
            out.statement(first.start(), pieces.get(last).end());
            i = last + 1;
        }
        pieces.clear();
        facts.clear();
    }

    private int lastPiece(int from) {
        Piece first = pieces.get(from);
        int last = DECLARE.matcher(script).region(first.start(), first.end()).find() ? lastUse(from) : from;
        for (int i = from; i <= last; i++) {
            Piece piece = pieces.get(i);
            if (RETURN.matcher(script).region(piece.start(), piece.end()).find() && facts(i).exitsBatch()) {
                return pieces.size() - 1;
            }
        }
        return last;
    }

    /** L'ultima istruzione del lotto che usa ciò che dichiara {@code from}, o che si unisce per strada. */
    private int lastUse(int from) {
        Facts own = facts(from);
        if (!own.declares()) {
            return from;
        }
        if (own.routine()) {
            // Un corpo senza BEGIN … END arriva fino alla fine del lotto.
            return pieces.size() - 1;
        }
        Set<String> names = new HashSet<>(own.names());
        Set<String> declared = new HashSet<>(own.declared());
        int last = from;
        for (int i = from + 1; i < pieces.size(); i++) {
            Facts next = facts(i);
            if (next.declared().stream().anyMatch(declared::contains)) {
                // Lo stesso nome dichiarato di nuovo: in un lotto solo il server lo rifiuta.
                break;
            }
            boolean otherwise = i == last + 1 && next.first().equals("ELSE");
            if (!otherwise && next.uses().stream().noneMatch(names::contains)) {
                continue;
            }
            if (next.routine()) {
                // Il parametro di una routine con lo stesso nome: una routine comincia un lotto suo.
                break;
            }
            for (int j = last + 1; j <= i; j++) {
                names.addAll(facts(j).names());
                declared.addAll(facts(j).declared());
            }
            last = i;
        }
        return last;
    }

    private Facts facts(int piece) {
        return facts.computeIfAbsent(piece,
                i -> Facts.of(words(lexer, script, pieces.get(i).start(), pieces.get(i).end())));
    }

    private static List<Token> words(SqlLexer lexer, String text, int from, int to) {
        List<Token> tokens = new ArrayList<>();
        SqlLexer.Cursor c = lexer.cursor(text, from);
        while (c.next() && c.start() < to) {
            if (c.type() != TokenType.WHITESPACE && c.type() != TokenType.COMMENT) {
                tokens.add(new Token(c.type(), c.start(), c.end(), text.substring(c.start(), c.end())));
            }
        }
        return tokens;
    }

    /**
     * Ciò che un'istruzione dice delle variabili.
     *
     * @param first la prima parola, in maiuscolo
     * @param declared i nomi scritti subito dopo un {@code DECLARE}
     * @param names i nomi che un'istruzione dopo può usare: quelli dichiarati e, dove c'è un
     *     {@code DECLARE}, ogni variabile nominata (le altre dello stesso elenco)
     * @param uses le parole e le variabili nominate
     */
    private record Facts(String first, Set<String> declared, Set<String> names, Set<String> uses) {
        boolean declares() {
            return !declared.isEmpty();
        }

        boolean exitsBatch() {
            return !routine() && uses.contains("return");
        }

        /** Vero per {@code CREATE} e {@code ALTER}: un {@code DECLARE} lì sta nel corpo di una routine. */
        boolean routine() {
            return first.equals("CREATE") || first.equals("ALTER");
        }

        static Facts of(List<Token> tokens) {
            Set<String> declared = new HashSet<>();
            Set<String> variables = new HashSet<>();
            Set<String> uses = new HashSet<>();
            String first = tokens.isEmpty() ? "" : tokens.getFirst().text().toUpperCase(Locale.ROOT);
            boolean routine = first.equals("CREATE") || first.equals("ALTER");
            int depth = 0;
            boolean declaring = false;
            for (int i = 0; i < tokens.size(); i++) {
                Token t = tokens.get(i);
                String word = t.text().toLowerCase(Locale.ROOT);
                String name = word;
                if (word.equals("@") && i + 1 < tokens.size() && tokens.get(i + 1).start() == t.end()) {
                    i++;
                    if (tokens.get(i).text().equals("@")) {
                        // @@ROWCOUNT e le altre funzioni del server non si dichiarano.
                        i++;
                        continue;
                    }
                    name = "@" + tokens.get(i).text().toLowerCase(Locale.ROOT);
                    variables.add(name);
                } else if (t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER) {
                    if (word.equals("declare")) {
                        // Nel corpo di una routine tra BEGIN ed END la variabile resta lì.
                        declaring = !routine || depth == 0;
                        continue;
                    }
                    if (word.equals("case") || word.equals("begin") && !transaction(tokens, i + 1)) {
                        depth++;
                    } else if (word.equals("end") && depth > 0) {
                        depth--;
                    }
                } else if (t.type() != TokenType.QUOTED_IDENTIFIER) {
                    continue;
                }
                uses.add(name);
                if (declaring) {
                    declared.add(name);
                    declaring = false;
                }
            }
            Set<String> names = new HashSet<>(declared);
            if (!declared.isEmpty()) {
                names.addAll(variables);
            }
            return new Facts(first, declared, names, uses);
        }

        private static boolean transaction(List<Token> tokens, int i) {
            String next = i < tokens.size() ? tokens.get(i).text().toUpperCase(Locale.ROOT) : "";
            return next.equals("TRAN") || next.equals("TRANSACTION") || next.equals("DISTRIBUTED");
        }
    }
}
