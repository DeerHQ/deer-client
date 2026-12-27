package deer.client.db.nosql;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DbProblem;
import java.util.ArrayList;
import java.util.List;

/** La sintassi dei comandi di un archivio chiave-valore. Non apre connessioni: si prova senza server. */
public interface KeyValueDialect {

    /** Il rischio del comando: un comando che non si conosce conta come scrittura. */
    CommandRisk classify(List<String> command);

    /**
     * Perché la console non esegue il comando, se non lo esegue: per esempio
     * un comando che lascerebbe la connessione in uno stato che
     * l'interfaccia non segue, o che porterebbe una password nel testo.
     * Vuoto se si può eseguire.
     */
    default java.util.Optional<String> unsupported(List<String> command) {
        return java.util.Optional.empty();
    }

    /**
     * Il motivo di {@link #unsupported} come dato, per dirlo nella lingua dell'interfaccia. Chi non lo dà
     * resta con il testo di {@link #unsupported}.
     */
    default java.util.Optional<Explanation> unsupportedReason(List<String> command) {
        return java.util.Optional.empty();
    }

    /** Il comando del motore che fa la modifica. */
    List<String> render(KeyEdit edit);

    /** La modifica come la si mostra prima della conferma: di solito il comando di {@link #render}. */
    default String preview(KeyEdit edit) {
        return display(render(edit));
    }

    /**
     * Divide una riga della console in argomenti: spazi come separatori,
     * virgolette doppie o semplici per gli argomenti con spazi, barra
     * rovesciata come escape dentro le doppie.
     *
     * @throws IllegalArgumentException se una virgoletta non si chiude
     */
    default List<String> tokenize(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inToken = false;
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                if (c == '\\' && quote == '"' && i + 1 < line.length()) {
                    char n = line.charAt(++i);
                    cur.append(switch (n) {
                        case 'n' -> '\n';
                        case 't' -> '\t';
                        case 'r' -> '\r';
                        default -> n;
                    });
                } else if (c == quote) {
                    quote = 0;
                } else {
                    cur.append(c);
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
                inToken = true;
            } else if (Character.isWhitespace(c)) {
                if (inToken) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    inToken = false;
                }
            } else {
                cur.append(c);
                inToken = true;
            }
        }
        if (quote != 0) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.UNCLOSED_QUOTES));
        }
        if (inToken) {
            out.add(cur.toString());
        }
        return out;
    }

    /** Il comando come riga da mostrare: gli argomenti con spazi o virgolette tra doppie virgolette. */
    default String display(List<String> command) {
        StringBuilder b = new StringBuilder();
        for (String a : command) {
            if (!b.isEmpty()) {
                b.append(' ');
            }
            if (a.isEmpty() || a.chars().anyMatch(c -> Character.isWhitespace(c) || c == '"' || c == '\''
                    || c == '\\')) {
                b.append('"');
                for (char c : a.toCharArray()) {
                    switch (c) {
                        case '"' -> b.append("\\\"");
                        case '\\' -> b.append("\\\\");
                        case '\n' -> b.append("\\n");
                        case '\t' -> b.append("\\t");
                        case '\r' -> b.append("\\r");
                        default -> b.append(c);
                    }
                }
                b.append('"');
            } else {
                b.append(a);
            }
        }
        return b.toString();
    }
}
