package deer.client.app.ui;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sceglie i font tra quelli installati. Il CSS di JavaFX usa solo la prima
 * famiglia di una lista e, se manca, ricade sul font di sistema: per questo
 * la scelta si fa qui, con {@link Font#getFamilies()}, e il risultato arriva
 * al CSS in un foglio di stile generato ({@link #stylesheet()}).
 *
 * <p>Su Linux il nome non basta: di un carattere variabile JavaFX
 * disegna solo l'istanza predefinita, senza grassetto, e se una famiglia ha un
 * file per peso può prendere il Thin al posto del Regular. Si guarda quindi
 * che cosa JavaFX darebbe davvero ({@link Faces}).
 *
 * <p>Le classi che ricevono il monospace: {@code sql-editor}, {@code output},
 * {@code mono}, le celle numeriche {@code cell-number} e i widget che
 * mostrano codice o valori. Per usarlo in un nodo nuovo basta la classe
 * {@code mono}.
 */
public final class Fonts {
    private static final Logger LOG = LoggerFactory.getLogger(Fonts.class);

    /** In ordine di preferenza; «Monospaced» è il logico di Java, sempre presente. */
    static final List<String> MONO = List.of("JetBrains Mono", "SF Mono", "Menlo", "Cascadia Mono", "Cascadia Code",
            "Consolas", "DejaVu Sans Mono", "Liberation Mono", "Ubuntu Mono", "Noto Sans Mono", "Monospaced");

    /** In ordine di preferenza; senza nessuno di questi resta il font di sistema di JavaFX. */
    static final List<String> UI = List.of("Inter", "SF Pro Text", "Segoe UI Variable Text", "Segoe UI", "Ubuntu",
            "Cantarell", "Noto Sans", "DejaVu Sans", "Liberation Sans");

    /** L'altezza di una riga delle griglie dei risultati al carattere del tema. */
    public static final double GRID_ROW_HEIGHT = 24;
    /** Il carattere del tema nelle griglie: fino a qui bastano righe di {@link #GRID_ROW_HEIGHT}. */
    private static final double GRID_FONT = 13;

    /** I nomi che dicono un peso diverso dal normale. */
    private static final Pattern OTHER_WEIGHT = Pattern.compile(
            "\\b(thin|hairline|(extra|ultra|semi|demi) ?(light|bold)|light|medium|bold|black|heavy)\\b");

    /** Ciò che JavaFX dà per una famiglia: il nome del font normale e lo stile di quello in grassetto. */
    record Faces(String regularName, String boldStyle) {
        static Faces of(String family) {
            return new Faces(Font.font(family, FontWeight.NORMAL, 13).getName(),
                    Font.font(family, FontWeight.BOLD, 13).getStyle());
        }

        /** Il normale ha davvero il peso normale; il nome della famiglia non conta. */
        boolean regular(String family) {
            String name = regularName.startsWith(family) ? regularName.substring(family.length()) : regularName;
            return !OTHER_WEIGHT.matcher(name.toLowerCase(Locale.ROOT)).find();
        }

        boolean bold() {
            return boldStyle.toLowerCase(Locale.ROOT).contains("bold");
        }
    }

    private static String mono;
    private static String ui;
    private static String stylesheet;
    private static String editorFamily = "";
    private static double editorSize;
    private static String gridFamily = "";
    private static double gridSize;

    private Fonts() {}

    /** La famiglia monospace scelta. */
    public static synchronized String monoFamily() {
        choose();
        return mono;
    }

    /** La famiglia dell'interfaccia scelta, o quella predefinita di JavaFX. */
    public static synchronized String uiFamily() {
        choose();
        return ui;
    }

    /** Il monospace scelto alla dimensione data: per chi misura il testo nel codice. */
    public static Font mono(double size) {
        return Font.font(monoFamily(), size);
    }

    /** Un foglio di stile ({@code data:} URI) che assegna le famiglie scelte. */
    public static synchronized String stylesheet() {
        if (stylesheet == null) {
            choose();
            String css = ".root { -fx-font-family: \"" + ui + "\"; }\n"
                    + ".sql-editor, .sql-editor .text, .sql-editor .lineno, .output, .output .text, .mono,"
                    + " .table-cell.cell-number, .table-row-cell .table-cell:number-value,"
                    + " .table-row-cell .table-cell:mono-value, .value-text, .value-hex, .completion-label, .find-option,"
                    + " .find-field, .record-view .record-value { -fx-font-family: \"" + mono + "\"; }\n"
                    + overrides();
            stylesheet = "data:text/css;base64," + Base64.getEncoder().encodeToString(
                    css.getBytes(StandardCharsets.UTF_8));
        }
        return stylesheet;
    }

    /**
     * Font scelti dall'utente per l'editor SQL e per la griglia dei
     * risultati. Il foglio di {@link #stylesheet()} si rigenera: per
     * applicarlo alle finestre aperte basta riapplicare il tema
     * ({@code Theme.install(Theme.current())}).
     *
     * @param editorFamily famiglia dell'editor; vuota per il monospace scelto qui
     * @param editorSize dimensione dell'editor in pixel; 0 per quella del tema
     * @param gridFamily famiglia della griglia; vuota per quella del tema
     * @param gridSize dimensione della griglia in pixel; 0 per quella del tema
     */
    public static synchronized void configure(String editorFamily, double editorSize, String gridFamily,
            double gridSize) {
        Fonts.editorFamily = clean(editorFamily);
        Fonts.editorSize = editorSize;
        Fonts.gridFamily = clean(gridFamily);
        Fonts.gridSize = gridSize;
        stylesheet = null;
    }

    /**
     * L'altezza delle righe di una griglia con questo carattere: uguale per
     * tutte, proporzionale al testo e mai più bassa di quella solita.
     *
     * @param fontSize la dimensione del carattere, in pixel
     */
    public static double rowHeight(double fontSize) {
        return Math.max(GRID_ROW_HEIGHT, Math.ceil(GRID_ROW_HEIGHT * fontSize / GRID_FONT));
    }

    /** Toglie dal nome ciò che romperebbe il CSS generato. */
    private static String clean(String family) {
        return family == null ? "" : family.replaceAll("[\"\\\\;{}\n\r]", "").strip();
    }

    /** Le regole generate per le scelte dell'utente, dopo quelle predefinite. */
    static String overrides() {
        StringBuilder css = new StringBuilder();
        if (!editorFamily.isEmpty()) {
            css.append(".sql-editor, .sql-editor .text, .sql-editor .lineno { -fx-font-family: \"")
                    .append(editorFamily).append("\"; }\n");
        }
        if (editorSize > 0) {
            css.append(".sql-editor { -fx-font-size: ").append(px(editorSize)).append("; }\n")
                    .append(".sql-editor .lineno { -fx-font-size: ").append(px(Math.max(6, editorSize - 1)))
                    .append("; }\n");
        }
        if (!gridFamily.isEmpty()) {
            css.append(".results .table-cell, .results .table-cell.cell-number,"
                    + " .results .table-row-cell .table-cell:number-value { -fx-font-family: \"")
                    .append(gridFamily).append("\"; }\n");
        }
        if (gridSize > 0) {
            css.append(".results .table-cell, .results .table-cell.cell-number,"
                    + " .results .table-row-cell .table-cell:number-value { -fx-font-size: ")
                    .append(px(gridSize)).append("; }\n")
                    // Anche senza zoom le righe sono alte quanto serve al carattere scelto.
                    .append(".results-grid { -fx-fixed-cell-size: ").append(px(rowHeight(gridSize))).append("; }\n");
        }
        return css.toString();
    }

    private static String px(double size) {
        return (size == Math.rint(size) ? Long.toString((long) size) : Double.toString(size)) + "px";
    }

    private static void choose() {
        if (mono != null) {
            return;
        }
        Set<String> installed = new HashSet<>(Font.getFamilies());
        // Su macOS e Windows i pesi delle famiglie dell'elenco sono completi: basta il nome.
        Function<String, Faces> faces = linux() ? Faces::of : family -> new Faces(family, "Bold");
        mono = first(MONO, installed, faces, "Monospaced");
        ui = first(UI, installed, faces, Font.getDefault().getFamily());
        LOG.info("Font: interfaccia «{}», monospace «{}»", ui, mono);
    }

    private static boolean linux() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("linux");
    }

    /**
     * La prima famiglia installata con il normale e il grassetto; se non ce n'è,
     * la prima con il normale: meglio senza grassetto che con il testo sottile.
     */
    static String first(List<String> wanted, Set<String> installed, Function<String, Faces> faces, String fallback) {
        String withoutBold = null;
        for (String family : wanted) {
            if (!installed.contains(family)) {
                continue;
            }
            Faces found = faces.apply(family);
            if (found.regular(family)) {
                if (found.bold()) {
                    return family;
                }
                withoutBold = withoutBold == null ? family : withoutBold;
            }
        }
        return withoutBold == null ? fallback : withoutBold;
    }
}
