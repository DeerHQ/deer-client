package deer.client.app.sqleditor;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.TokenType;
import deer.client.sqltools.SqlFormatter;
import java.util.function.UnaryOperator;

/**
 * Formatta uno script lasciando com'è scritta ogni riga di un comando del
 * client: unite, o con il percorso riscritto, cambierebbero significato. Le
 * righe dei comandi sono quelle che riconosce l'esecuzione, quindi una riga
 * con {@code @} dentro una stringa, un commento o un'istruzione si formatta
 * come il resto.
 */
public final class ScriptFormatter {
    private ScriptFormatter() {}

    /**
     * Formatta un pezzo dello script.
     *
     * @param script il testo intero, per sapere quali righe sono comandi
     * @param from inizio del pezzo da formattare
     * @param to fine del pezzo da formattare
     * @param flavor il dialetto
     * @param formatter il formattatore dell'SQL
     * @return il pezzo formattato
     */
    public static String format(String script, int from, int to, SqlFlavor flavor, SqlFormatter formatter) {
        return format(script, from, to, flavor, part -> formatter.format(part, flavor));
    }

    /** Come sopra, con chi formatta ogni pezzo di SQL. */
    public static String format(String script, int from, int to, SqlFlavor flavor, UnaryOperator<String> formatter) {
        StringBuilder out = new StringBuilder();
        int done = from;
        for (ScriptVariables.Item item : ScriptVariables.items(new SqlScriptSplitter(flavor).split(script), flavor)) {
            if (!(item instanceof ScriptVariables.Command c)) {
                continue;
            }
            int start = Math.max(c.start(), done);
            int end = Math.min(lineTail(script, c.end(), flavor), to);
            if (start < end) {
                sql(script.substring(done, start), out, flavor, formatter);
                out.append(script, start, end);
                done = end;
            }
        }
        if (done == from) {
            return formatter.apply(script.substring(from, to));
        }
        sql(script.substring(done, to), out, flavor, formatter);
        return out.toString();
    }

    /** La fine di ciò che sta sulla riga dopo un comando senza essere SQL: punto e virgola e commenti. */
    private static int lineTail(String script, int from, SqlFlavor flavor) {
        SqlLexer.Cursor t = new SqlLexer(flavor).cursor(script, from);
        int end = from;
        while (t.next()) {
            boolean oneLine = script.substring(t.start(), t.end()).indexOf('\n') < 0;
            if (oneLine && (t.type() == TokenType.SEMICOLON || t.type() == TokenType.COMMENT)) {
                end = t.end();
            } else if (!oneLine || t.type() != TokenType.WHITESPACE) {
                break;
            }
        }
        return end;
    }

    /** L'SQL fra due comandi, formattato senza toccare gli a capo che lo separano da loro. */
    private static void sql(String part, StringBuilder out, SqlFlavor flavor, UnaryOperator<String> formatter) {
        if (ScriptVariables.codeStart(part, 0, flavor) == part.length()) {
            // Solo spazi e commenti: anche le righe vuote restano.
            out.append(part);
            return;
        }
        String body = part.substring(0, blankTail(part, flavor)).strip();
        int lead = part.indexOf(body);
        // Il rientro della prima istruzione si toglie, ma non lo spazio sulla riga di un comando.
        int newline = part.lastIndexOf('\n', lead);
        out.append(part, 0, newline >= 0 ? newline + 1 : out.isEmpty() ? 0 : lead);
        out.append(formatter.apply(body));
        out.append(part, lead + body.length(), part.length());
    }

    /**
     * Dove comincia, dopo l'ultima istruzione, la prima riga vuota: quella e i
     * commenti che seguono restano come sono. Il formattatore la toglierebbe, e
     * senza un punto e virgola il comando dopo finirebbe dentro l'istruzione.
     */
    private static int blankTail(String part, SqlFlavor flavor) {
        SqlLexer.Cursor t = new SqlLexer(flavor).cursor(part, 0);
        int tail = part.length();
        while (t.next()) {
            if (t.type() == TokenType.WHITESPACE) {
                if (tail == part.length() && part.substring(t.start(), t.end()).chars()
                        .filter(c -> c == '\n').count() > 1) {
                    tail = t.start();
                }
            } else if (t.type() != TokenType.COMMENT) {
                tail = part.length();
            }
        }
        return tail;
    }
}
