package deer.client.app;

import deer.client.app.ui.Contrast;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;
import javafx.scene.text.Font;
import javafx.scene.text.Text;

/**
 * Il contrasto misurato sulla scena vera, per il modo «a11y» di
 * {@link UiSmoke}: per ogni testo che si vede prende il colore con cui è
 * disegnato e lo sfondo che ha davvero sotto (i fondi dei suoi antenati,
 * uno sopra l'altro, con le loro trasparenze) e calcola il rapporto di
 * WCAG 2.1. Segnala ciò che resta sotto 4,5:1, o sotto 3:1 per il testo
 * grande (da 24 px, o da 18,66 px in grassetto).
 *
 * <p>Completa {@code ThemeContrastTest}, che controlla le coppie di colori
 * dei temi scritte in una tabella: qui le coppie sono quelle che i fogli di
 * stile, Modena compreso, producono sui controlli veri.
 *
 * <p>Non misura: ciò che è disattivato (WCAG lo esclude), il testo sopra
 * forme disegnate a mano (il diagramma ER, i grafici), la selezione dentro
 * le aree di testo, gli stati al passaggio del mouse, le icone.
 */
final class ContrastAudit {
    /** Ciò che è stato trovato sotto soglia: la descrizione e quante volte. */
    private final Map<String, Integer> low = new LinkedHashMap<>();
    private int measured;
    private int skipped;
    private double min = Double.MAX_VALUE;

    /** Misura ogni testo visibile sotto {@code root}. */
    void measure(Parent root, String where) {
        visit(root, where);
    }

    private void visit(Node node, String where) {
        if (!node.isVisible() || node.getStyleClass().contains("er-diagram")
                || node instanceof javafx.scene.chart.Chart) {
            return;
        }
        if (node instanceof Text text) {
            check(text, where);
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                visit(child, where);
            }
        }
    }

    private void check(Text text, String where) {
        if (text.getText() == null || text.getText().isBlank() || text.isDisabled()
                || !(text.getFill() instanceof Color fill)) {
            return;
        }
        Bounds b = text.localToScene(text.getBoundsInLocal());
        if (b == null || b.getWidth() <= 0 || b.getHeight() <= 0) {
            return;
        }
        double x = b.getMinX() + b.getWidth() / 2;
        double y = b.getMinY() + b.getHeight() / 2;
        // Un'intestazione o una scheda scorsa fuori dalla finestra non si vede: non ha uno sfondo da misurare.
        if (x < 0 || y < 0 || x > text.getScene().getWidth() || y > text.getScene().getHeight()) {
            return;
        }
        List<Node> chain = new java.util.ArrayList<>();
        for (Node n = text.getParent(); n != null; n = n.getParent()) {
            chain.addFirst(n);
        }
        Color under = text.getScene() != null && text.getScene().getFill() instanceof Color c && c.getOpacity() > 0
                ? opaque(c) : Color.WHITE;
        double opacity = 1;
        for (Node n : chain) {
            opacity *= n.getOpacity();
            if (n instanceof Region region && region.getBackground() != null) {
                for (BackgroundFill f : region.getBackground().getFills()) {
                    if (!covers(region, f.getInsets(), x, y)) {
                        continue;
                    }
                    Paint paint = f.getFill();
                    if (!(paint instanceof Color c)) {
                        skipped++;
                        return;
                    }
                    under = over(c, opacity, under);
                }
            }
        }
        opacity *= text.getOpacity();
        if (opacity < 0.05) {
            return;
        }
        Color shown = over(fill, opacity, under);
        double ratio = Contrast.ratio(hex(shown), hex(under));
        measured++;
        min = Math.min(min, ratio);
        Font font = text.getFont();
        boolean bold = font.getStyle().toLowerCase(Locale.ROOT).contains("bold");
        boolean large = font.getSize() >= 24 || bold && font.getSize() >= 18.66;
        if (ratio < (large ? Contrast.GRAPHIC : Contrast.TEXT) - 0.005) {
            low.merge(String.format(Locale.ROOT, "contrasto %.2f (%s su %s, %.0f px%s): %s › %s", ratio, hex(shown),
                    hex(under), font.getSize(), bold ? " grassetto" : "", where, owner(text)), 1, Integer::sum);
        }
    }

    /** Vero se il fondo, tolti i margini, passa sotto il punto. */
    private static boolean covers(Region region, Insets insets, double x, double y) {
        Bounds r = region.localToScene(region.getLayoutBounds());
        return r != null && x >= r.getMinX() + insets.getLeft() && x <= r.getMaxX() - insets.getRight()
                && y >= r.getMinY() + insets.getTop() && y <= r.getMaxY() - insets.getBottom();
    }

    private static Color opaque(Color c) {
        return over(c, 1, Color.WHITE);
    }

    /** Il colore che si vede mettendo {@code top}, con la sua trasparenza, sopra {@code below}. */
    private static Color over(Color top, double opacity, Color below) {
        double a = top.getOpacity() * opacity;
        return new Color(top.getRed() * a + below.getRed() * (1 - a), top.getGreen() * a + below.getGreen() * (1 - a),
                top.getBlue() * a + below.getBlue() * (1 - a), 1);
    }

    private static String hex(Color c) {
        return String.format(Locale.ROOT, "#%02x%02x%02x", Math.round(c.getRed() * 255),
                Math.round(c.getGreen() * 255), Math.round(c.getBlue() * 255));
    }

    /** Dove sta il testo: le classi CSS sue e dei tre antenati che ne hanno. */
    private static String owner(Text text) {
        StringBuilder out = new StringBuilder();
        int levels = 0;
        for (Node n = text; n != null && levels < 4; n = n.getParent()) {
            if (!n.getStyleClass().isEmpty()) {
                out.append(levels == 0 ? "" : " ‹ ").append(n.getClass().getSimpleName().isEmpty() ? "Cell"
                        : n.getClass().getSimpleName());
                n.getStyleClass().stream().limit(4).forEach(s -> out.append('.').append(s));
                levels++;
            }
        }
        return out.toString();
    }

    /** I testi sotto soglia, ognuno con il numero di volte in cui è stato visto. */
    List<String> findings() {
        return low.entrySet().stream().map(e -> e.getKey() + (e.getValue() > 1 ? " ×" + e.getValue() : "")).toList();
    }

    /** Quanti testi sono stati misurati. */
    int measured() {
        return measured;
    }

    /** Quanti testi non si sono potuti misurare perché hanno sotto una sfumatura. */
    int skipped() {
        return skipped;
    }

    /** Il rapporto più basso misurato. */
    double min() {
        return measured == 0 ? 0 : min;
    }
}
