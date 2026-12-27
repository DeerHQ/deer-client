package deer.client.driver.trino;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Gli elementi di un array di valori semplici, dal testo che ne fa la griglia: {@code {1,"a,b",NULL}}. */
final class TrinoArrayText {
    private TrinoArrayText() {}

    /** Gli elementi nell'ordine; vuoto per un {@code NULL}, che senza virgolette è il valore mancante. */
    static List<Optional<String>> items(String text) {
        List<Optional<String>> out = new ArrayList<>();
        int end = text.length() - 1;
        if (end < 1 || text.charAt(0) != '{' || text.charAt(end) != '}') {
            throw new IllegalArgumentException(text);
        }
        int i = 1;
        while (i < end) {
            StringBuilder item = new StringBuilder();
            boolean quoted = text.charAt(i) == '"';
            if (quoted) {
                for (i++; text.charAt(i) != '"'; i++) {
                    if (text.charAt(i) == '\\') {
                        i++;
                    }
                    item.append(text.charAt(i));
                }
                i++;
            } else {
                for (; i < end && text.charAt(i) != ','; i++) {
                    item.append(text.charAt(i));
                }
            }
            out.add(!quoted && item.toString().equals("NULL") ? Optional.empty() : Optional.of(item.toString()));
            i++;
        }
        return out;
    }
}
