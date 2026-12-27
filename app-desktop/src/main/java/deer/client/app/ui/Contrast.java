package deer.client.app.ui;

import java.util.Locale;

/**
 * Il contrasto tra due colori secondo WCAG 2.1, e i colori che lo
 * rispettano. Serve dove un colore non viene dal tema ma dai dati, come il
 * colore dell'ambiente di una connessione: il testo sopra e il pallino nel
 * navigator devono leggersi in chiaro e in scuro.
 */
public final class Contrast {
    /** Il contrasto minimo del testo normale (WCAG 2.1 AA, criterio 1.4.3). */
    public static final double TEXT = 4.5;
    /** Il contrasto minimo del testo grande, dei bordi dei controlli e del segno del fuoco (1.4.3 e 1.4.11). */
    public static final double GRAPHIC = 3.0;
    /** Il testo scuro dei due temi. */
    public static final String DARK_TEXT = "#1d1d1f";
    /** Il testo chiaro sopra un colore pieno. */
    public static final String LIGHT_TEXT = "#ffffff";
    /** La superficie dei pannelli nel tema chiaro ({@code -dc-surface} di light.css). */
    public static final String LIGHT_SURFACE = "#f7f7f5";
    /** La superficie dei pannelli nel tema scuro ({@code -dc-surface} di dark.css). */
    public static final String DARK_SURFACE = "#1a1b1f";
    /** Lo sfondo dei controlli nel tema chiaro ({@code -dc-bg} di light.css). */
    public static final String LIGHT_BG = "#ffffff";
    /** Lo sfondo dei controlli nel tema scuro ({@code -dc-bg} di dark.css). */
    public static final String DARK_BG = "#1e1f24";

    private Contrast() {}

    /** Il rapporto di contrasto tra due colori {@code #rrggbb}, da 1 a 21. */
    public static double ratio(String a, String b) {
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    /** La luminanza relativa di un colore {@code #rrggbb}, da 0 (nero) a 1 (bianco). */
    public static double luminance(String color) {
        int[] c = rgb(color);
        return 0.2126 * channel(c[0]) + 0.7152 * channel(c[1]) + 0.0722 * channel(c[2]);
    }

    private static double channel(int value) {
        double v = value / 255.0;
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static int[] rgb(String color) {
        String hex = color.strip();
        if (hex.length() != 7 || hex.charAt(0) != '#') {
            throw new IllegalArgumentException("Colore non #rrggbb: " + color);
        }
        return new int[] {Integer.parseInt(hex.substring(1, 3), 16), Integer.parseInt(hex.substring(3, 5), 16),
            Integer.parseInt(hex.substring(5, 7), 16)};
    }

    /** Il colore del testo che si legge sopra questo sfondo: bianco se basta, altrimenti il testo scuro. */
    public static String textOn(String background) {
        return ratio(LIGHT_TEXT, background) >= TEXT ? LIGHT_TEXT : DARK_TEXT;
    }

    /**
     * Lo stesso colore, schiarito o scurito del poco che serve perché stacchi
     * dallo sfondo almeno di {@code min}. Se stacca già, torna com'è.
     */
    public static String against(String color, String background, double min) {
        if (ratio(color, background) >= min) {
            return color;
        }
        int[] c = rgb(color);
        boolean lighten = luminance(background) < 0.18;
        for (int step = 1; step <= 100; step++) {
            double t = step / 100.0;
            int[] mixed = new int[3];
            for (int i = 0; i < 3; i++) {
                mixed[i] = (int) Math.round(c[i] + ((lighten ? 255 : 0) - c[i]) * t);
            }
            String candidate = String.format(Locale.ROOT, "#%02x%02x%02x", mixed[0], mixed[1], mixed[2]);
            if (ratio(candidate, background) >= min) {
                return candidate;
            }
        }
        return lighten ? LIGHT_TEXT : "#000000";
    }

    /**
     * Uno stile CSS per un segno colorato (un pallino, un bordo) che stacca
     * dalla superficie in tutti e due i temi: la scala sceglie la variante
     * secondo la luminosità di {@code -dc-surface}.
     */
    public static String onSurface(String color) {
        return "ladder(-dc-surface, " + against(color, DARK_SURFACE, GRAPHIC) + " 49%, "
                + against(color, LIGHT_SURFACE, GRAPHIC) + " 50%)";
    }

    /**
     * Lo stesso colore, corretto del poco che serve perché stacchi almeno di
     * {@code min} da ognuno degli sfondi, tutti chiari o tutti scuri. Ogni
     * correzione va nella stessa direzione, quindi non disfa le precedenti.
     */
    public static String readable(String color, double min, String... backgrounds) {
        String result = color;
        for (int round = 0; round < 3; round++) {
            for (String background : backgrounds) {
                result = against(result, background, min);
            }
            String current = result;
            if (java.util.Arrays.stream(backgrounds).allMatch(b -> ratio(current, b) >= min)) {
                return result;
            }
        }
        return result;
    }

    /**
     * Uno stile CSS per un testo nel colore dei dati (la sigla del motore nel
     * colore dell'ambiente) che si legge in tutti e due i temi, sia sulla
     * superficie dei pannelli sia sullo sfondo dei controlli ({@code -dc-bg}).
     */
    public static String textOnPanel(String color) {
        return "ladder(-dc-surface, " + readable(color, TEXT, DARK_BG, DARK_SURFACE) + " 49%, "
                + readable(color, TEXT, LIGHT_BG, LIGHT_SURFACE) + " 50%)";
    }
}
