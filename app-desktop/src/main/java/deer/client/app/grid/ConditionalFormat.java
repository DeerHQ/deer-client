package deer.client.app.grid;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Una formattazione condizionale di una colonna numerica, accanto alle
 * {@link ColorRule regole di colore}: una barra dentro la cella lunga quanto
 * il valore, una scala di due o tre colori dal minimo al massimo, o
 * un'icona (giù, medio, su) per il terzo in cui cade il valore. Minimo e
 * massimo sono quelli delle righe caricate. Come le regole di colore, vale
 * per la vista in cui è scritta.
 *
 * @param column nome della colonna, come la chiama il risultato
 * @param kind il tipo
 * @param low il colore del minimo (o della barra), {@code #rrggbb}
 * @param middle il colore del valore centrale, per la scala di tre colori
 * @param high il colore del massimo
 */
public record ConditionalFormat(String column, Kind kind, String low, String middle, String high) {
    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");

    /** Il tipo di formattazione. */
    public enum Kind {
        /** Barra orizzontale dentro la cella. */
        DATA_BAR,
        /** Scala di due colori. */
        TWO_COLOR_SCALE,
        /** Scala di tre colori. */
        THREE_COLOR_SCALE,
        /** Icone: giù, medio, su. */
        ICONS
    }

    /** I colori predefiniti: rosso, giallo, verde, e l'azzurro della barra. */
    public static final String RED = "#e06666";
    /** Giallo. */
    public static final String YELLOW = "#f1c232";
    /** Verde. */
    public static final String GREEN = "#6aa84f";
    /** Azzurro, il colore predefinito della barra. */
    public static final String BLUE = "#5b9bd5";

    /** Controlla i colori e la colonna. */
    public ConditionalFormat {
        Objects.requireNonNull(column, "column");
        Objects.requireNonNull(kind, "kind");
        low = color(low);
        middle = color(middle);
        high = color(high);
    }

    /** Una formattazione con i colori predefiniti del tipo. */
    public static ConditionalFormat of(String column, Kind kind) {
        return switch (kind) {
            case DATA_BAR -> new ConditionalFormat(column, kind, BLUE, BLUE, BLUE);
            case TWO_COLOR_SCALE -> new ConditionalFormat(column, kind, RED, YELLOW, GREEN);
            case THREE_COLOR_SCALE, ICONS -> new ConditionalFormat(column, kind, RED, YELLOW, GREEN);
        };
    }

    private static String color(String c) {
        if (c == null || !HEX.matcher(c).matches()) {
            throw new IllegalArgumentException("Colore non valido: " + c);
        }
        return c.toLowerCase(Locale.ROOT);
    }

    /** I canali rosso, verde e blu di un colore {@code #rrggbb}. */
    static int[] rgb(String hex) {
        int v = Integer.parseInt(hex.substring(1), 16);
        return new int[] {(v >> 16) & 0xff, (v >> 8) & 0xff, v & 0xff};
    }
}
