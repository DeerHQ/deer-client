package deer.client.sqltools.editing;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** Trova dove si aprono e si chiudono BEGIN, IF, LOOP, CASE, WHILE e REPEAT, e che cosa si può piegare. */
public final class CodeBlocks {
    /** Le parole di apertura e di chiusura di un blocco; le fini sono escluse. */
    public record Block(int openStart, int openEnd, int closeStart, int closeEnd) {}

    /** Righe (da zero) che si piegano: resta visibile la prima. */
    public record Fold(int first, int last) {}

    private static final Set<String> AFTER_END = Set.of("IF", "LOOP", "CASE", "WHILE", "REPEAT", "TRY", "CATCH");
    private static final Set<String> BEFORE_IF = Set.of("", ";", "BEGIN", "THEN", "ELSE", "LOOP", "DO", "AS", "TRY",
            "CATCH", "DECLARE");
    private static final Set<String> TRANSACTION = Set.of(";", "TRANSACTION", "TRAN", "WORK", "DEFERRED",
            "IMMEDIATE", "EXCLUSIVE", "DISTRIBUTED", "ISOLATION", "READ");

    private record Open(String kind, Token token, int base) {}

    private CodeBlocks() {}

    /** I blocchi del testo, anche annidati, nell'ordine in cui si chiudono. */
    public static List<Block> find(String text, SqlFlavor flavor) {
        List<Block> out = new ArrayList<>();
        scan(text, 0, flavor, out);
        return out;
    }

    private static void scan(String text, int base, SqlFlavor flavor, List<Block> out) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(text).stream().filter(Token::significant).toList();
        Deque<Open> open = new ArrayDeque<>();
        String previous = "";
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.type() == TokenType.STRING && t.text().startsWith("$")) {
                // Il corpo di una funzione tra $$ è codice: i suoi blocchi contano.
                int tag = t.text().indexOf('$', 1) + 1;
                if (tag > 0 && t.text().length() >= 2 * tag) {
                    scan(t.text().substring(tag, t.text().length() - tag), base + t.start() + tag, flavor, out);
                }
            }
            String word = word(t);
            String next = i + 1 < tokens.size() ? word(tokens.get(i + 1)) : ";";
            switch (word) {
                case "BEGIN" -> {
                    if (!TRANSACTION.contains(next)) {
                        open.push(new Open("BEGIN", t, base));
                    }
                }
                case "CASE" -> open.push(new Open("CASE", t, base));
                case "LOOP" -> open.push(new Open("LOOP", t, base));
                case "IF" -> {
                    if (BEFORE_IF.contains(previous) && follows(tokens, i, "THEN")) {
                        open.push(new Open("IF", t, base));
                    }
                }
                case "WHILE" -> {
                    if (follows(tokens, i, "DO")) {
                        open.push(new Open("WHILE", t, base));
                    }
                }
                case "REPEAT" -> {
                    if (BEFORE_IF.contains(previous) && !next.equals("(")) {
                        open.push(new Open("REPEAT", t, base));
                    }
                }
                case "END" -> {
                    boolean qualified = AFTER_END.contains(next);
                    String kind = next.equals("TRY") || next.equals("CATCH") ? "BEGIN" : next;
                    Token last = qualified ? tokens.get(i + 1) : t;
                    for (var it = open.iterator(); it.hasNext();) {
                        Open o = it.next();
                        boolean match = qualified ? o.kind().equals(kind)
                                : o.kind().equals("BEGIN") || o.kind().equals("CASE");
                        if (match) {
                            // Ciò che è rimasto aperto più dentro non si è mai chiuso.
                            while (open.peek() != o) {
                                open.pop();
                            }
                            open.pop();
                            out.add(new Block(o.base() + o.token().start(), o.base() + o.token().end(),
                                    base + t.start(), base + last.end()));
                            break;
                        }
                    }
                    if (qualified) {
                        i++;
                    }
                }
                default -> { }
            }
            previous = word;
        }
    }

    private static String word(Token t) {
        return t.type() == TokenType.STRING || t.type() == TokenType.QUOTED_IDENTIFIER ? "'"
                : t.text().toUpperCase(Locale.ROOT);
    }

    private static boolean follows(List<Token> tokens, int from, String word) {
        for (int i = from + 1; i < tokens.size(); i++) {
            String w = word(tokens.get(i));
            if (w.equals(";")) {
                return false;
            }
            if (w.equals(word)) {
                return true;
            }
        }
        return false;
    }

    /** Il blocco la cui parola di apertura o di chiusura tocca il cursore. */
    public static Optional<Block> at(List<Block> blocks, int caret) {
        return blocks.stream().filter(b -> caret >= b.openStart() && caret <= b.openEnd()
                || caret >= b.closeStart() && caret <= b.closeEnd()).findFirst();
    }

    /** Dove salta il cursore: dall'apertura alla chiusura e viceversa; da dentro, alla fine del blocco. */
    public static Optional<Integer> jump(List<Block> blocks, int caret) {
        Optional<Block> on = at(blocks, caret);
        if (on.isPresent()) {
            Block b = on.get();
            return Optional.of(caret <= b.openEnd() ? b.closeStart() : b.openStart());
        }
        return blocks.stream().filter(b -> caret > b.openStart() && caret < b.closeEnd()).findFirst()
                .map(Block::closeStart);
    }

    /**
     * Ciò che si può piegare: blocchi, commenti, istruzioni su più righe e zone fra {@code -- region} e
     * {@code -- endregion}.
     *
     * @param statements le istruzioni, come coppie inizio e fine
     */
    public static List<Fold> folds(String text, SqlFlavor flavor, List<int[]> statements) {
        int[] starts = lineStarts(text);
        List<Fold> out = new ArrayList<>();
        for (Block b : find(text, flavor)) {
            // La riga della chiusura resta in vista.
            add(out, line(starts, b.openStart()), line(starts, b.closeStart()) - 1);
        }
        Deque<Integer> regions = new ArrayDeque<>();
        for (Token t : new SqlLexer(flavor).tokenize(text)) {
            if (t.type() != TokenType.COMMENT) {
                continue;
            }
            String body = t.text().replaceFirst("^(--|#|/\\*)\\s*", "").toLowerCase(Locale.ROOT);
            if (body.startsWith("region")) {
                regions.push(line(starts, t.start()));
            } else if (body.startsWith("endregion") && !regions.isEmpty()) {
                add(out, regions.pop(), line(starts, t.start()));
            } else if (t.text().startsWith("/*")) {
                add(out, line(starts, t.start()), line(starts, t.end() - 1));
            }
        }
        for (int[] s : statements) {
            add(out, line(starts, s[0]), line(starts, Math.max(s[0], s[1] - 1)));
        }
        return out;
    }

    private static void add(List<Fold> out, int first, int last) {
        if (last > first) {
            out.add(new Fold(first, last));
        }
    }

    private static int[] lineStarts(String text) {
        return java.util.stream.IntStream.concat(java.util.stream.IntStream.of(0),
                java.util.stream.IntStream.range(0, text.length()).filter(i -> text.charAt(i) == '\n')
                        .map(i -> i + 1)).toArray();
    }

    private static int line(int[] starts, int offset) {
        int at = java.util.Arrays.binarySearch(starts, offset);
        return at >= 0 ? at : -at - 2;
    }
}
