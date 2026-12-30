package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Il contrasto dei colori dei due temi, secondo WCAG 2.1 AA: 4,5:1 per il
 * testo, 3:1 per i bordi dei controlli, le icone e il segno del fuoco. Legge
 * i colori da light.css e dark.css, così un colore cambiato lì viene
 * controllato senza toccare il test. Le coppie sono quelle che le regole dei
 * fogli di stile mettono davvero una sopra l'altra.
 */
class ThemeContrastTest {
    private static final String BASE = "/deer/client/app/";
    private static final List<String> THEMES = List.of("light.css", "dark.css");
    private static final List<String> RULES = List.of("app.css", "widgets.css", "features.css", "shell.css",
            "grid.css", "sqleditor.css", "objects.css", "tools.css");
    private static final Pattern VARIABLE = Pattern.compile("(-(?:dc|fx)-[\\w-]+):\\s*([^;]+);");
    private static final Pattern RGBA = Pattern.compile("rgba\\(([^)]+)\\)");

    /**
     * Testo sopra uno sfondo: colore, sfondi separati da virgole. Uno sfondo
     * scritto {@code a+b} è il velo {@code b} (passaggio del mouse, pulsante
     * premuto) steso sopra {@code a}.
     */
    private static final String TEXT = """
            -dc-text -dc-bg,-dc-surface,-dc-surface-alt,-dc-canvas,-dc-row-alt,-dc-header-bg,-dc-selection,\
            -dc-selection-dim,-dc-accent-soft,-dc-control,-dc-input-bg,-dc-popup,-dc-changed,-dc-row-new,\
            -dc-row-deleted,-dc-current-line,-dc-er-header,-dc-editor-bg,-dc-chrome,-dc-raised,-dc-bg+-dc-hover,-dc-surface+-dc-hover,\
            -dc-surface+-dc-pressed,-dc-control+-dc-hover,-dc-control+-dc-pressed,-dc-accent-soft+-dc-hover
            -dc-muted -dc-bg,-dc-surface,-dc-surface-alt,-dc-canvas,-dc-popup,-dc-header-bg,-dc-control,\
            -dc-input-bg,-dc-row-alt,-dc-chrome,-dc-raised,-dc-bg+-dc-hover
            -dc-null -dc-bg,-dc-row-alt
            -dc-accent-text -dc-accent,-dc-accent-hover,-dc-accent-pressed
            -dc-on-color -dc-green,-dc-blue,-dc-purple,-dc-teal,-dc-cyan,-dc-orange-text,-dc-amber-text,-dc-muted,-dc-red,\
            -dc-green+-dc-hover,-dc-green+-dc-pressed
            -dc-surface -dc-red
            -dc-tooltip-text -dc-tooltip-bg
            -dc-prod-text -dc-prod-soft,-dc-chrome,-dc-bg,-dc-surface
            -dc-uat-text -dc-uat-soft,-dc-chrome,-dc-bg,-dc-surface
            -dc-deleted-text -dc-row-deleted,-dc-bg
            -dc-red -dc-bg,-dc-surface,-dc-popup,-dc-control,-dc-row-alt
            -dc-green -dc-bg,-dc-surface,-dc-row-alt
            -dc-orange-text -dc-bg,-dc-surface,-dc-popup,-dc-row-alt
            -dc-amber-text -dc-bg,-dc-surface,-dc-popup
            -dc-purple -dc-bg,-dc-surface,-dc-row-alt
            -dc-link -dc-bg,-dc-surface,-dc-popup
            -dc-keyword -dc-editor-bg,-dc-current-line
            -dc-type -dc-editor-bg,-dc-current-line
            -dc-function -dc-editor-bg,-dc-current-line
            -dc-string -dc-editor-bg,-dc-current-line
            -dc-number -dc-editor-bg,-dc-current-line
            -dc-comment -dc-editor-bg,-dc-current-line
            -dc-quoted -dc-editor-bg,-dc-current-line
            -dc-parameter -dc-editor-bg,-dc-current-line,-dc-surface
            -dc-lineno -dc-editor-bg,-dc-gutter-bg
            -fx-selection-bar-text -fx-selection-bar,-fx-selection-bar-non-focused
            -fx-text-base-color -fx-base,-fx-background,-fx-control-inner-background
            -fx-mid-text-color -fx-background
            """;

    /**
     * Segni che non sono testo: fuoco, bordi dei controlli, icone, cursore
     * delle barre di scorrimento. Le icone stanno anche nelle righe scelte e
     * sotto il mouse.
     */
    private static final String GRAPHICS = """
            -dc-focus -dc-bg,-dc-surface,-dc-surface-alt,-dc-canvas,-dc-control,-dc-input-bg,-dc-editor-bg
            -fx-focus-color -dc-bg,-dc-surface,-dc-input-bg
            -dc-border-strong -dc-bg,-dc-surface,-dc-control,-dc-input-bg
            -fx-text-box-border -dc-bg,-dc-surface
            -fx-mark-color -dc-control,-dc-input-bg
            -dc-icon -dc-bg,-dc-surface,-dc-selection,-dc-selection-dim,-dc-surface+-dc-hover
            -dc-muted -dc-bg,-dc-surface,-dc-control,-dc-canvas,-dc-selection,-dc-selection-dim,-dc-surface+-dc-hover
            -dc-green -dc-bg,-dc-surface,-dc-selection,-dc-selection-dim,-dc-surface+-dc-hover
            -dc-red -dc-bg,-dc-surface,-dc-selection,-dc-selection-dim,-dc-surface+-dc-hover
            -dc-blue -dc-bg,-dc-surface,-dc-selection,-dc-selection-dim,-dc-surface+-dc-hover
            -dc-purple -dc-bg,-dc-surface,-dc-canvas,-dc-selection,-dc-selection-dim,-dc-surface+-dc-hover
            -dc-gold -dc-bg,-dc-surface,-dc-editor-bg,-dc-canvas,-dc-surface-alt,-dc-selection,-dc-selection-dim,\
            -dc-surface+-dc-hover
            -dc-orange -dc-bg,-dc-surface,-dc-selection,-dc-selection-dim,-dc-surface+-dc-hover
            -dc-teal -dc-bg,-dc-surface,-dc-editor-bg,-dc-selection,-dc-selection-dim,-dc-surface+-dc-hover
            -dc-cyan -dc-bg,-dc-surface,-dc-selection,-dc-selection-dim,-dc-surface+-dc-hover
            -dc-amber -dc-bg,-dc-surface,-dc-selection,-dc-selection-dim,-dc-surface+-dc-hover
            -dc-accent -dc-bg,-dc-surface,-dc-canvas,-dc-editor-bg
            -dc-link -dc-surface,-dc-surface+-dc-hover
            white -dc-accent,-dc-accent-hover,-dc-accent-pressed
            -dc-scroll-thumb -dc-bg,-dc-surface
            -dc-prod -dc-bg,-dc-surface,-dc-chrome,-dc-editor-bg
            -dc-uat -dc-bg,-dc-surface,-dc-chrome,-dc-editor-bg
            -dc-focus -dc-chrome,-dc-raised
            """;

    private static String read(String name) throws IOException {
        try (InputStream in = ThemeContrastTest.class.getResourceAsStream(BASE + name)) {
            assertTrue(in != null, "manca " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Map<String, String> variables(String theme) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = VARIABLE.matcher(read(theme));
        while (m.find()) {
            out.put(m.group(1), m.group(2).strip());
        }
        return out;
    }

    /** Rosso, verde, blu e opacità di un valore del tema: {@code #rrggbb}, {@code rgba(…)} o {@code white}. */
    private static double[] color(String value) {
        if (value.equals("white")) {
            return new double[] {255, 255, 255, 1};
        }
        Matcher m = RGBA.matcher(value);
        if (m.matches()) {
            String[] parts = m.group(1).split(",");
            return new double[] {Double.parseDouble(parts[0].strip()), Double.parseDouble(parts[1].strip()),
                Double.parseDouble(parts[2].strip()), Double.parseDouble(parts[3].strip())};
        }
        assertTrue(value.matches("#[0-9a-fA-F]{6}"), "colore non riconosciuto: " + value);
        return new double[] {Integer.parseInt(value.substring(1, 3), 16), Integer.parseInt(value.substring(3, 5), 16),
            Integer.parseInt(value.substring(5, 7), 16), 1};
    }

    /** Il colore pieno che si vede mettendo {@code top} sopra {@code below}. */
    private static String flatten(double[] top, double[] below) {
        double a = top[3];
        return String.format(Locale.ROOT, "#%02x%02x%02x", Math.round(top[0] * a + below[0] * (1 - a)),
                Math.round(top[1] * a + below[1] * (1 - a)), Math.round(top[2] * a + below[2] * (1 - a)));
    }

    /** Il valore di una variabile del tema; {@code white} vale per sé. */
    private static String value(Map<String, String> vars, String name, String theme) {
        if (name.equals("white")) {
            return name;
        }
        assertTrue(vars.containsKey(name), theme + " non definisce " + name);
        return vars.get(name);
    }

    /** Le regole di un foglio di stile, senza commenti: selettori e dichiarazioni. */
    private static List<String[]> rules(String file) throws IOException {
        List<String[]> out = new ArrayList<>();
        Matcher m = Pattern.compile("([^{}]+)\\{([^{}]*)\\}").matcher(read(file).replaceAll("(?s)/\\*.*?\\*/", ""));
        while (m.find()) {
            out.add(new String[] {m.group(1).strip().replaceAll("\\s+", " "), m.group(2)});
        }
        return out;
    }

    /** Il valore di una proprietà in un blocco di dichiarazioni, o null. */
    private static String declared(String block, String property) {
        Matcher m = Pattern.compile("(?<![\\w-])" + Pattern.quote(property) + "\\s*:\\s*([^;]+);").matcher(block);
        return m.find() ? m.group(1).strip().replaceAll("\\s+", " ") : null;
    }

    private static List<String> failures(String table, double min) throws IOException {
        List<String> out = new ArrayList<>();
        for (String theme : THEMES) {
            Map<String, String> vars = variables(theme);
            double[] page = color(vars.get("-dc-bg"));
            for (String line : table.strip().split("\n")) {
                String[] parts = line.strip().split(" ");
                for (String bg : parts[1].split(",")) {
                    String below = flatten(page, page);
                    for (String layer : bg.split("\\+")) {
                        below = flatten(color(value(vars, layer, theme)), color(below));
                    }
                    String top = flatten(color(value(vars, parts[0], theme)), color(below));
                    double ratio = Contrast.ratio(top, below);
                    if (ratio < min) {
                        out.add(String.format(Locale.ROOT, "%s: %s su %s = %.2f", theme, parts[0], bg, ratio));
                    }
                }
            }
        }
        return out;
    }

    @Test
    void ilContrastoSiCalcolaComeWcag() {
        assertEquals(21.0, Contrast.ratio("#000000", "#ffffff"), 0.001);
        assertEquals(1.0, Contrast.ratio("#777777", "#777777"), 0.001);
        // Il grigio #767676 è il più chiaro che sul bianco arriva a 4,5:1.
        assertTrue(Contrast.ratio("#767676", "#ffffff") >= Contrast.TEXT);
        assertTrue(Contrast.ratio("#777777", "#ffffff") < Contrast.TEXT);
    }

    @Test
    void iDueTemiDefinisconoGliStessiColori() throws IOException {
        assertEquals(variables("light.css").keySet(), variables("dark.css").keySet());
    }

    @Test
    void ilTestoHaContrastoQuattroEMezzo() throws IOException {
        assertEquals(List.of(), failures(TEXT, Contrast.TEXT));
    }

    @Test
    void bordiIconeEFuocoHannoContrastoTre() throws IOException {
        assertEquals(List.of(), failures(GRAPHICS, Contrast.GRAPHIC));
    }

    /**
     * Le coppie che i fogli di stile scrivono da sé: una regola che dichiara
     * insieme il colore del testo e lo sfondo. Lo sfondo è l'ultimo strato,
     * quello che sta sopra. Si leggono dalle regole, non da una tabella.
     */
    @Test
    void ilTestoDichiaratoConIlSuoSfondoHaContrastoQuattroEMezzo() throws IOException {
        List<String> out = new ArrayList<>();
        int pairs = 0;
        for (String theme : THEMES) {
            Map<String, String> vars = variables(theme);
            double[] page = color(vars.get("-dc-bg"));
            for (String file : RULES) {
                for (String[] rule : rules(file)) {
                    String text = declared(rule[1], "-fx-text-fill");
                    String background = declared(rule[1], "-fx-background-color");
                    if (text == null || background == null || rule[0].contains(":disabled")) {
                        continue;
                    }
                    String[] layers = background.split(",");
                    String bg = layers[layers.length - 1].strip();
                    if (!vars.containsKey(bg) || !vars.containsKey(text) && !text.equals("white")) {
                        continue;
                    }
                    pairs++;
                    String below = flatten(color(vars.get(bg)), page);
                    String top = flatten(color(value(vars, text, theme)), color(below));
                    double ratio = Contrast.ratio(top, below);
                    if (ratio < Contrast.TEXT) {
                        out.add(String.format(Locale.ROOT, "%s, %s «%s»: %s su %s = %.2f", theme, file, rule[0], text,
                                bg, ratio));
                    }
                }
            }
        }
        assertTrue(pairs >= 30, "poche coppie lette dalle regole: " + pairs);
        assertEquals(List.of(), out);
    }

    /** Ogni colore che le regole usano per il testo è una riga della tabella del testo: non ne sfugge uno nuovo. */
    @Test
    void ogniColoreDiTestoDelleRegoleEControllato() throws IOException {
        List<String> known = new ArrayList<>();
        for (String line : TEXT.strip().split("\n")) {
            known.add(line.strip().split(" ")[0]);
        }
        // Il tenue vale solo per ciò che è disattivato; il bianco del badge dell'ambiente è scelto dal codice.
        known.addAll(List.of("-dc-faint", "white"));
        List<String> unknown = new ArrayList<>();
        for (String file : RULES) {
            for (String[] rule : rules(file)) {
                for (String property : List.of("-fx-text-fill", "-fx-prompt-text-fill", "-fx-highlight-text-fill")) {
                    String value = declared(rule[1], property);
                    if (value != null && !known.contains(value)) {
                        unknown.add(file + " «" + rule[0] + "»: " + property + ": " + value);
                    }
                }
            }
        }
        assertEquals(List.of(), unknown);
    }

    /** Le regole prendono i colori dai temi: un colore scritto a mano in una regola sfuggirebbe ai controlli. */
    @Test
    void leRegoleUsanoSoloIColoriDeiTemi() throws IOException {
        Pattern literal = Pattern.compile("#[0-9a-fA-F]{3,8}\\b|rgba?\\(|hsba?\\(");
        List<String> out = new ArrayList<>();
        for (String file : RULES) {
            for (String[] rule : rules(file)) {
                if (literal.matcher(rule[1]).find()) {
                    out.add(file + " «" + rule[0] + "»");
                }
            }
        }
        assertEquals(List.of(), out);
    }

    /** Le righe alternate non devono coprire quella scelta, nelle tabelle e in quelle ad albero. */
    @Test
    void laRigaSceltaHaIlSuoSfondo() throws IOException {
        Map<String, String> backgrounds = new LinkedHashMap<>();
        for (String[] rule : rules("app.css")) {
            String background = declared(rule[1], "-fx-background");
            if (background != null) {
                backgrounds.put(rule[0], background);
            }
        }
        for (String table : List.of("table", "tree-table")) {
            String row = " ." + table + "-row-cell:filled:selected";
            assertEquals("-dc-selection-dim", backgrounds.get("." + table + "-view" + row));
            assertEquals("-dc-selection", backgrounds.get("." + table + "-view:focused" + row));
        }
    }

    @Test
    void leSuperficiDiContrastSonoQuelleDeiTemi() throws IOException {
        assertEquals(variables("light.css").get("-dc-surface"), Contrast.LIGHT_SURFACE);
        assertEquals(variables("dark.css").get("-dc-surface"), Contrast.DARK_SURFACE);
        assertEquals(variables("light.css").get("-dc-text"), Contrast.DARK_TEXT);
        assertEquals(variables("light.css").get("-dc-bg"), Contrast.LIGHT_BG);
        assertEquals(variables("dark.css").get("-dc-bg"), Contrast.DARK_BG);
    }

    /**
     * La sigla del motore nel navigator è testo nel colore dell'ambiente su
     * {@code -dc-bg}: deve leggersi in tutti e due i temi per ogni colore,
     * quelli degli ambienti e qualunque altro un profilo potesse avere.
     */
    @Test
    void laSiglaDelMotoreSiLeggeConOgniColore() {
        List<String> colors = new ArrayList<>();
        for (deer.client.core.Environment e : deer.client.core.Environment.values()) {
            colors.add(e.color());
        }
        for (int r = 0; r <= 255; r += 51) {
            for (int g = 0; g <= 255; g += 51) {
                for (int b = 0; b <= 255; b += 51) {
                    colors.add(String.format(java.util.Locale.ROOT, "#%02x%02x%02x", r, g, b));
                }
            }
        }
        for (String color : colors) {
            String dark = Contrast.readable(color, Contrast.TEXT, Contrast.DARK_BG, Contrast.DARK_SURFACE);
            String light = Contrast.readable(color, Contrast.TEXT, Contrast.LIGHT_BG, Contrast.LIGHT_SURFACE);
            for (String bg : List.of(Contrast.DARK_BG, Contrast.DARK_SURFACE)) {
                assertTrue(Contrast.ratio(dark, bg) >= Contrast.TEXT, color + " → " + dark + " su " + bg);
            }
            for (String bg : List.of(Contrast.LIGHT_BG, Contrast.LIGHT_SURFACE)) {
                assertTrue(Contrast.ratio(light, bg) >= Contrast.TEXT, color + " → " + light + " su " + bg);
            }
            String style = Contrast.textOnPanel(color);
            assertTrue(style.contains(dark + " 49%") && style.contains(light + " 50%"), style);
        }
        // Un colore che si legge già resta com'è.
        assertEquals("#c62828", Contrast.readable("#c62828", Contrast.TEXT, Contrast.LIGHT_BG, Contrast.LIGHT_SURFACE));
    }

    @Test
    void ilColoreDellAmbienteSiLeggeInTuttiEDueITemi() {
        for (deer.client.core.Environment e : deer.client.core.Environment.values()) {
            String badgeText = Contrast.textOn(e.color());
            assertTrue(Contrast.ratio(badgeText, e.color()) >= Contrast.TEXT, "testo del badge " + e);
            for (String surface : List.of(Contrast.LIGHT_SURFACE, Contrast.DARK_SURFACE)) {
                String dot = Contrast.against(e.color(), surface, Contrast.GRAPHIC);
                assertTrue(Contrast.ratio(dot, surface) >= Contrast.GRAPHIC, "pallino " + e + " su " + surface);
            }
        }
    }

    @Test
    void unColoreCheStaccaGiaNonCambia() {
        assertEquals("#c62828", Contrast.against("#c62828", Contrast.LIGHT_SURFACE, Contrast.GRAPHIC));
        assertEquals(Contrast.DARK_TEXT, Contrast.textOn("#ffd54f"));
        assertEquals(Contrast.LIGHT_TEXT, Contrast.textOn("#1565c0"));
    }

    /** {@code -dc-faint} non arriva a 4,5:1: va bene solo per ciò che è disattivato, che WCAG esclude. */
    @Test
    void ilColoreTenueServeSoloPerCioCheEDisattivato() throws IOException {
        Pattern rule = Pattern.compile("([^{}]+)\\{([^{}]*)\\}");
        for (String file : RULES) {
            Matcher m = rule.matcher(read(file).replaceAll("(?s)/\\*.*?\\*/", ""));
            while (m.find()) {
                if (m.group(2).contains("-dc-faint")) {
                    for (String selector : m.group(1).split(",")) {
                        assertTrue(selector.contains(":disabled"),
                                file + ": -dc-faint fuori da :disabled in «" + selector.strip() + "»");
                    }
                }
            }
        }
    }
}
