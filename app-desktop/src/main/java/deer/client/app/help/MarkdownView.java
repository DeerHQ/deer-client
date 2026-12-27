package deer.client.app.help;

import deer.client.app.I18n;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

/**
 * Disegna i blocchi di {@link Markdown} con i nodi di JavaFX: niente motore
 * HTML. I titoli si ricordano per ancora, così la finestra dell'aiuto ci
 * scorre. I colori vengono tutti dal tema ({@code help.css}).
 */
final class MarkdownView {
    private final Consumer<String> onLink;
    private final boolean dark;
    private final Map<String, Node> anchors = new LinkedHashMap<>();
    private final List<ImageView> images = new ArrayList<>();
    private final VBox box = new VBox(10);

    /**
     * @param onLink riceve la destinazione di un collegamento scelto
     * @param dark vero col tema scuro: le immagini {@code -light.png} diventano {@code -dark.png} se ci sono
     */
    MarkdownView(Consumer<String> onLink, boolean dark) {
        this.onLink = onLink;
        this.dark = dark;
        box.getStyleClass().add("help-page");
        box.setPadding(new Insets(16, 24, 32, 24));
    }

    /** Il contenitore dei blocchi. */
    VBox node() {
        return box;
    }

    /** I titoli disegnati, per ancora. */
    Map<String, Node> anchors() {
        return anchors;
    }

    /** Toglie tutto. */
    void clear() {
        box.getChildren().clear();
        anchors.clear();
        images.clear();
    }

    /** Aggiunge i blocchi in fondo. */
    void add(List<Markdown.Block> blocks) {
        for (Markdown.Block b : blocks) {
            Node n = render(b);
            if (n != null) {
                box.getChildren().add(n);
            }
        }
    }

    /** Aggiunge in fondo un nodo che non viene dal manuale, per esempio un pulsante. */
    void add(Node node) {
        box.getChildren().add(node);
    }

    /** La larghezza disponibile per le immagini. */
    void fitImages(double width) {
        for (ImageView v : images) {
            double natural = v.getImage() == null ? 0 : v.getImage().getWidth();
            double max = Math.max(120, width - 56);
            v.setFitWidth(natural > 0 ? Math.min(natural, max) : max);
        }
    }

    private Node render(Markdown.Block b) {
        return switch (b) {
            case Markdown.Heading h -> heading(h);
            case Markdown.Paragraph p -> readable(flow(p.text(), "help-paragraph"), p.text());
            case Markdown.Items l -> list(l);
            case Markdown.Code c -> code(c);
            case Markdown.Table t -> table(t);
            case Markdown.Image im -> image(im.alt(), im.source());
            case Markdown.Quote q -> quote(q);
            case Markdown.Rule r -> rule();
        };
    }

    private Node heading(Markdown.Heading h) {
        TextFlow flow = readable(flow(h.text(), "help-h" + h.level()), h.text());
        anchors.putIfAbsent(h.slug(), flow);
        return flow;
    }

    /**
     * Dà al blocco il suo testo senza Markdown come testo accessibile: un
     * lettore di schermo legge il paragrafo intero invece dei pezzi in cui
     * grassetti e collegamenti lo dividono.
     */
    private static TextFlow readable(TextFlow flow, String markdown) {
        flow.setAccessibleRole(javafx.scene.AccessibleRole.TEXT);
        flow.setAccessibleText(Markdown.plain(markdown));
        return flow;
    }

    /** Il testo in linea in un {@link TextFlow}, con collegamenti attivi. */
    TextFlow flow(String markdown, String styleClass) {
        TextFlow flow = new TextFlow();
        flow.getStyleClass().addAll("help-flow", styleClass);
        for (Markdown.Span s : Markdown.inline(markdown)) {
            if (s.image() != null) {
                flow.getChildren().add(inlineImage(s));
            } else if (s.link() != null) {
                Hyperlink link = new Hyperlink(s.text());
                link.getStyleClass().add("help-link");
                if (s.code()) {
                    link.getStyleClass().add("help-code");
                }
                String target = s.link();
                link.setTooltip(new Tooltip(target));
                link.setOnAction(e -> onLink.accept(target));
                flow.getChildren().add(link);
            } else {
                Text t = new Text(s.text());
                t.getStyleClass().add("help-text");
                if (s.strong()) {
                    t.getStyleClass().add("help-strong");
                }
                if (s.emphasis()) {
                    t.getStyleClass().add("help-em");
                }
                if (s.code()) {
                    t.getStyleClass().addAll("help-code", "mono");
                }
                flow.getChildren().add(t);
            }
        }
        return flow;
    }

    private Node inlineImage(Markdown.Span s) {
        Node n = image(s.text(), s.image());
        return n == null ? new Text(s.text()) : n;
    }

    private Node list(Markdown.Items l) {
        VBox out = new VBox(4);
        out.getStyleClass().add("help-list");
        for (Markdown.Item it : l.items()) {
            Label bullet = new Label(it.number() == null ? (it.depth() == 0 ? "•" : "◦") : it.number() + ".");
            bullet.getStyleClass().add("help-bullet");
            bullet.setMinWidth(22);
            bullet.setAlignment(Pos.TOP_RIGHT);
            TextFlow text = readable(flow(it.text(), "help-item"), it.text());
            HBox row = new HBox(6, bullet, text);
            HBox.setHgrow(text, Priority.ALWAYS);
            row.setPadding(new Insets(0, 0, 0, 4 + it.depth() * 20));
            out.getChildren().add(row);
        }
        return out;
    }

    private Node code(Markdown.Code c) {
        Text text = new Text(c.text());
        text.getStyleClass().addAll("help-code-block-text", "mono");
        TextFlow flow = new TextFlow(text);
        StackPane pane = new StackPane(flow);
        pane.setAlignment(Pos.TOP_LEFT);
        pane.getStyleClass().add("help-code-block");
        pane.setAccessibleRole(javafx.scene.AccessibleRole.TEXT);
        pane.setAccessibleText(c.text());
        Runnable toClipboard = () -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(c.text());
            Clipboard.getSystemClipboard().setContent(content);
        };
        MenuItem copy = new MenuItem(I18n.t("help.copyCode"));
        copy.setOnAction(e -> toClipboard.run());
        ContextMenu menu = new ContextMenu(copy);
        pane.setOnContextMenuRequested(e -> menu.show(pane, e.getScreenX(), e.getScreenY()));
        // Lo stesso comando in vista e raggiungibile da tastiera: il menu contestuale da solo non si trova.
        Button button = new Button(I18n.t("help.copyCode"));
        button.getStyleClass().add("help-copy-button");
        button.setOnAction(e -> toClipboard.run());
        button.setMinWidth(Region.USE_PREF_SIZE);
        HBox row = new HBox(8, flow, button);
        HBox.setHgrow(flow, Priority.ALWAYS);
        row.setAlignment(Pos.TOP_LEFT);
        pane.getChildren().setAll(row);
        return pane;
    }

    private Node table(Markdown.Table t) {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("help-table");
        int cols = t.header().size();
        for (int c = 0; c < cols; c++) {
            grid.add(cell(t.header().get(c), true, false), c, 0);
        }
        for (int r = 0; r < t.rows().size(); r++) {
            List<String> row = t.rows().get(r);
            for (int c = 0; c < cols; c++) {
                grid.add(cell(c < row.size() ? row.get(c) : "", false, r % 2 == 1), c, r + 1);
            }
        }
        grid.setMaxWidth(Region.USE_PREF_SIZE);
        return grid;
    }

    private Node cell(String markdown, boolean header, boolean alt) {
        TextFlow flow = readable(flow(markdown, header ? "help-th" : "help-td"), markdown);
        StackPane cell = new StackPane(flow);
        cell.setAlignment(Pos.TOP_LEFT);
        cell.getStyleClass().add(header ? "help-table-header" : alt ? "help-table-cell-alt" : "help-table-cell");
        cell.setMaxWidth(420);
        flow.setMaxWidth(400);
        return cell;
    }

    private Node image(String alt, String source) {
        URL url = imageUrl(source);
        if (url == null) {
            Label missing = new Label("[" + alt + "]");
            missing.getStyleClass().add("muted");
            return missing;
        }
        ImageView view = new ImageView(new Image(url.toExternalForm(), true));
        view.setPreserveRatio(true);
        view.setSmooth(true);
        view.setAccessibleRole(javafx.scene.AccessibleRole.IMAGE_VIEW);
        view.setAccessibleText(alt);
        Tooltip.install(view, new Tooltip(alt));
        images.add(view);
        view.imageProperty().get().widthProperty().addListener((o, a, b) -> {
            if (box.getScene() != null) {
                fitImages(box.getWidth());
            }
        });
        StackPane frame = new StackPane(view);
        frame.setAlignment(Pos.TOP_LEFT);
        frame.getStyleClass().add("help-image");
        frame.setMaxWidth(Region.USE_PREF_SIZE);
        Label caption = new Label(alt);
        caption.getStyleClass().addAll("help-caption", "muted");
        caption.setWrapText(true);
        return new VBox(4, frame, caption);
    }

    /** L'immagine tra le risorse dell'aiuto, nella variante del tema se c'è. */
    URL imageUrl(String source) {
        if (source.startsWith("http://") || source.startsWith("https://") || source.contains("..")) {
            return null;
        }
        String name = source.startsWith("./") ? source.substring(2) : source;
        if (dark && name.endsWith("-light.png")) {
            URL d = MarkdownView.class.getResource(Manual.RESOURCES + name.replace("-light.png", "-dark.png"));
            if (d != null) {
                return d;
            }
        }
        return MarkdownView.class.getResource(Manual.RESOURCES + name);
    }

    private Node quote(Markdown.Quote q) {
        MarkdownView inner = new MarkdownView(onLink, dark);
        inner.add(q.blocks());
        inner.box.setPadding(new Insets(4, 8, 4, 12));
        inner.box.getStyleClass().setAll("help-quote");
        images.addAll(inner.images);
        return inner.box;
    }

    private Node rule() {
        Region r = new Region();
        r.getStyleClass().add("help-rule");
        r.setPrefHeight(1);
        return r;
    }
}
