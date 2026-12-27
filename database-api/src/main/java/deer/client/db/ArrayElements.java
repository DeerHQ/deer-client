package deer.client.db;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Gli elementi dell'array scritto come testo dalla griglia: {@code {1,"a,b",NULL,{2,3}}}. */
public final class ArrayElements {
    private final String text;
    private int at;

    private ArrayElements(String text) {
        this.text = text;
    }

    /** Stringhe, {@code null} e altri {@code Object[]} per gli array annidati; vuoto se il testo non è un array. */
    public static Optional<Object[]> parse(String text) {
        ArrayElements reader = new ArrayElements(text.strip());
        try {
            Object[] items = reader.array();
            return reader.at == reader.text.length() ? Optional.of(items) : Optional.empty();
        } catch (IllegalArgumentException | StringIndexOutOfBoundsException e) {
            return Optional.empty();
        }
    }

    private Object[] array() {
        expect('{');
        List<Object> items = new ArrayList<>();
        spaces();
        if (text.charAt(at) == '}') {
            at++;
            return items.toArray();
        }
        while (true) {
            spaces();
            items.add(switch (text.charAt(at)) {
                case '{' -> array();
                case '"' -> quoted();
                default -> plain();
            });
            spaces();
            if (text.charAt(at) == '}') {
                at++;
                return items.toArray();
            }
            expect(',');
        }
    }

    private String quoted() {
        expect('"');
        StringBuilder out = new StringBuilder();
        for (char c = text.charAt(at++); c != '"'; c = text.charAt(at++)) {
            out.append(c == '\\' ? text.charAt(at++) : c);
        }
        return out.toString();
    }

    private String plain() {
        int from = at;
        while (",{}\"\\".indexOf(text.charAt(at)) < 0) {
            at++;
        }
        String item = text.substring(from, at).strip();
        if (item.isEmpty()) {
            throw new IllegalArgumentException("elemento vuoto senza virgolette");
        }
        return item.equalsIgnoreCase("NULL") ? null : item;
    }

    private void spaces() {
        while (Character.isWhitespace(text.charAt(at))) {
            at++;
        }
    }

    private void expect(char c) {
        if (text.charAt(at) != c) {
            throw new IllegalArgumentException("atteso " + c);
        }
        at++;
    }
}
