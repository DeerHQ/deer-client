package deer.client.app.sqleditor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * I nomi {@code database.schema.oggetto}. Il completamento ragiona per schema e tabella: si toglie il database
 * scritto davanti, si completa con il catalogo di quel database e le posizioni si riportano sul testo vero.
 */
public final class ThreePartNames {
    private static final String NAME = "\\[(?:[^\\]]|\\]\\])*\\]|\"(?:[^\"]|\"\")*\"|[\\p{L}\\p{N}_$#]+";
    /** Un database seguito da punto, poi lo schema (anche vuoto) e un altro punto. */
    private static final Pattern QUALIFIED = Pattern.compile("(?<![\\w$#\\]\".])(" + NAME + ")\\.(?=(?:" + NAME
            + ")?\\.)");

    private ThreePartNames() {}

    private record Cut(int start, int length) {}

    /** Il testo senza il database, il cursore spostato di conseguenza e il database tolto. */
    public static final class Stripped {
        private final String text;
        private final int caret;
        private final String database;
        private final List<Cut> cuts;

        private Stripped(String text, int caret, String database, List<Cut> cuts) {
            this.text = text;
            this.caret = caret;
            this.database = database;
            this.cuts = cuts;
        }

        public String text() {
            return text;
        }

        public int caret() {
            return caret;
        }

        public String database() {
            return database;
        }

        /** Una posizione del testo accorciato, sul testo vero. */
        public int original(int position) {
            int out = position;
            for (Cut cut : cuts) {
                if (cut.start() < out) {
                    out += cut.length();
                }
            }
            return out;
        }
    }

    /**
     * Toglie, dall'istruzione del cursore, il database del nome che si sta scrivendo; se lì non c'è, quello
     * nominato nell'istruzione, quando è uno solo.
     *
     * @param databases i database del server; altri primi nomi restano come sono
     */
    public static Optional<Stripped> strip(String text, int caret, Collection<String> databases) {
        int from = text.lastIndexOf(';', Math.max(0, caret - 1)) + 1;
        int end = text.indexOf(';', caret);
        int to = end < 0 ? text.length() : end;
        Matcher m = QUALIFIED.matcher(text).region(from, to);
        record Found(int start, int end, String database) {}
        List<Found> found = new ArrayList<>();
        while (m.find()) {
            String written = IdentifierAt.unquote(m.group(1)).replace("]]", "]");
            databases.stream().filter(written::equalsIgnoreCase).findFirst()
                    .ifPresent(d -> found.add(new Found(m.start(), m.end(), d)));
        }
        int typed = caret;
        while (typed > from && (Character.isLetterOrDigit(text.charAt(typed - 1))
                || "_$#.[]\"".indexOf(text.charAt(typed - 1)) >= 0)) {
            typed--;
        }
        int start = typed;
        String chosen = found.stream().filter(f -> f.start() >= start && f.end() <= caret).map(Found::database)
                .findFirst().orElse(found.stream().map(Found::database).distinct().count() == 1
                        ? found.getFirst().database() : null);
        if (chosen == null) {
            return Optional.empty();
        }
        StringBuilder out = new StringBuilder(text);
        List<Cut> cuts = new ArrayList<>();
        int removed = 0;
        int moved = caret;
        for (Found f : found) {
            if (!f.database().equals(chosen)) {
                continue;
            }
            int length = f.end() - f.start();
            out.delete(f.start() - removed, f.end() - removed);
            cuts.add(new Cut(f.start() - removed, length));
            if (f.end() <= caret) {
                moved -= length;
            }
            removed += length;
        }
        return Optional.of(new Stripped(out.toString(), moved, chosen, cuts));
    }
}
