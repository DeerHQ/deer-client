package deer.client.db.events;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * I testi registrati possono contenere dati personali: finché non li si chiede,
 * i valori scritti nelle istruzioni non si mostrano. Si mostrano com'è solo i
 * campi che non ne portano; di ogni altro campo sconosciuto non si mostra nulla.
 */
public final class EventValues {
    /** Ciò che sta al posto di un campo nascosto per intero. */
    public static final String HIDDEN = "…";

    private static final Set<String> PLAIN = Set.of("session_id", "duration", "cpu_time", "logical_reads",
            "physical_reads", "writes", "row_count", "spills", "result", "database_id", "database_name",
            "client_app_name", "client_hostname", "client_pid", "username", "server_principal_name", "nt_username",
            "error_number", "severity", "state", "category", "user_defined", "is_intercepted", "destination",
            "object_id", "object_type", "transaction_id", "lock_mode", "resource_type", "wait_type", "opcode",
            "request_id", "line_number", "offset", "offset_end", "nest_level");
    private static final Pattern IN_MESSAGE = Pattern.compile("'(?:[^']|'')*'|\"[^\"]*\"|\\([^()]*\\)|\\d+");

    private EventValues() {}

    /** Il testo di un'istruzione senza stringhe, numeri e commenti. */
    public static String sql(String text, SqlFlavor flavor) {
        StringBuilder out = new StringBuilder(text.length());
        for (Token t : new SqlLexer(flavor).tokenize(text)) {
            String s = t.text();
            if (t.type() == TokenType.STRING) {
                out.append("'?'");
            } else if (t.type() == TokenType.NUMBER) {
                out.append('?');
            } else if (t.type() == TokenType.COMMENT) {
                out.append("/* … */");
            } else if (s.startsWith("\"") || s.startsWith("'")) {
                out.append("'?'");
            } else if (t.type() == TokenType.UNKNOWN && s.length() > 1) {
                out.append(HIDDEN);
            } else {
                out.append(s);
            }
        }
        return out.toString();
    }

    /** Un messaggio del server senza ciò che sta fra apici o parentesi e senza numeri. */
    public static String message(String text) {
        return IN_MESSAGE.matcher(text).replaceAll("?");
    }

    /** L'evento con i valori nascosti. */
    public static CapturedEvent masked(CapturedEvent event, SqlFlavor flavor) {
        Map<String, String> fields = new LinkedHashMap<>();
        event.fields().forEach((name, value) -> {
            String shown;
            if (value.isEmpty() || PLAIN.contains(name)) {
                shown = value;
            } else if (value.stripLeading().startsWith("<")) {
                shown = HIDDEN;
            } else if (name.equals("statement") || name.equals("batch_text") || name.equals("sql_text")) {
                shown = sql(value, flavor);
            } else if (name.equals("message")) {
                shown = message(value);
            } else {
                shown = HIDDEN;
            }
            fields.put(name, shown);
        });
        return new CapturedEvent(event.name(), event.time(), fields);
    }
}
