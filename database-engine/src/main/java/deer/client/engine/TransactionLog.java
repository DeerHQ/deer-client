package deer.client.engine;

import deer.client.sql.IdentifierCase;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Le modifiche della transazione aperta, in ordine. Per la memoria tiene le prime {@code limit}, ma le conta
 * tutte: chi le mostra deve poter dire quante ne mancano. Si legge da qualunque thread.
 */
final class TransactionLog {
    private record Point(String name, int count, boolean pending) {}

    private final int limit;
    private final List<String> kept = new ArrayList<>();
    private final List<Point> points = new ArrayList<>();
    private int total;

    TransactionLog(int limit) {
        this.limit = limit;
    }

    synchronized void add(String sql) {
        if (kept.size() < limit) {
            kept.add(sql);
        }
        total++;
    }

    synchronized void clear() {
        kept.clear();
        points.clear();
        total = 0;
    }

    /** Quante sono, anche oltre il limite. */
    synchronized int total() {
        return total;
    }

    /** Dimentica le ultime, annullate, finché ne restano {@code count}. */
    synchronized void keepFirst(int count) {
        total = Math.min(total, Math.max(count, 0));
        while (kept.size() > total) {
            kept.removeLast();
        }
        while (!points.isEmpty() && points.getLast().count() > total) {
            points.removeLast();
        }
    }

    /**
     * Un comando di transazione riuscito che la lascia aperta. Al ritorno a un savepoint tornano sia
     * il conteggio (anche oltre il limite) sia lo stato delle modifiche che c'erano a quel punto.
     * Il punto resta disponibile per un altro ritorno. RELEASE lo toglie e conserva le modifiche.
     */
    synchronized boolean afterControl(String sql, SqlFlavor flavor, IdentifierCase names, boolean pending) {
        List<Token> words = new SqlLexer(flavor).tokenize(sql).stream()
                .filter(t -> t.significant() && t.type() != TokenType.SEMICOLON).toList();
        if (words.size() < 2) {
            return pending;
        }
        String verb = words.getFirst().text().toUpperCase(Locale.ROOT);
        if (verb.equals("SAVEPOINT")) {
            points.add(new Point(name(words.get(1), names), total, pending));
        } else if (verb.equals("ROLLBACK") || verb.equals("RELEASE")) {
            // ROLLBACK [WORK | TRANSACTION] TO [SAVEPOINT] nome, RELEASE [SAVEPOINT] nome.
            String target = name(words.getLast(), names);
            for (int i = points.size() - 1; i >= 0; i--) {
                Point point = points.get(i);
                if (point.name().equals(target)) {
                    // Tra punti omonimi vale il più recente. In entrambi i casi si perdono i punti interni.
                    boolean rollback = verb.equals("ROLLBACK");
                    points.subList(rollback ? i + 1 : i, points.size()).clear();
                    if (rollback) {
                        keepFirst(point.count());
                        return point.pending();
                    }
                    break;
                }
            }
        }
        return pending;
    }

    private static String name(Token token, IdentifierCase names) {
        String text = token.text();
        boolean quoted = token.type() == TokenType.QUOTED_IDENTIFIER || token.type() == TokenType.STRING;
        if (quoted && text.length() >= 2) {
            String end = text.substring(text.length() - 1);
            text = text.substring(1, text.length() - 1).replace(end + end, end);
        }
        if (names == IdentifierCase.PRESERVED) {
            // I nomi conservano la grafia, ma il confronto ignora le maiuscole ASCII anche tra virgolette.
            return IdentifierCase.LOWER.stored(text, false).orElseThrow();
        }
        return names.stored(text, quoted).orElse(text);
    }

    /** Le istruzioni tenute. */
    synchronized List<String> statements() {
        return List.copyOf(kept);
    }

    /** Quante delle ultime non sono tra quelle tenute. */
    synchronized int omitted() {
        return total - kept.size();
    }
}
