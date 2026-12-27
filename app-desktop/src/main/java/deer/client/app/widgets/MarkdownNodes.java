package deer.client.app.widgets;

import java.util.List;
import java.util.function.Consumer;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

/**
 * Disegna il Markdown di {@link MarkdownText} con nodi JavaFX, senza
 * WebView: un {@link TextFlow} per blocco, con le classi CSS
 * {@code md-h1}…{@code md-h6}, {@code md-p}, {@code md-quote},
 * {@code md-code-block}, {@code md-list}, {@code md-bold}, {@code md-italic},
 * {@code md-code}. I colori vengono dal tema: il foglio che usa queste
 * classi usa solo le variabili {@code -dc-*}.
 */
public final class MarkdownNodes {
    private MarkdownNodes() {}

    /**
     * Il documento come colonna di nodi.
     *
     * @param markdown il testo
     * @param openLink chi apre un collegamento; {@code null} per collegamenti non cliccabili
     */
    public static VBox render(String markdown, Consumer<String> openLink) {
        VBox box = new VBox(6);
        box.getStyleClass().add("md-document");
        for (MarkdownText.Block b : MarkdownText.parse(markdown)) {
            box.getChildren().add(block(b, openLink));
        }
        return box;
    }

    private static Node block(MarkdownText.Block b, Consumer<String> openLink) {
        return switch (b) {
            case MarkdownText.Heading h -> {
                TextFlow f = flow(h.inlines(), openLink, "md-h" + h.level());
                f.setAccessibleRole(AccessibleRole.TEXT);
                f.setAccessibleText(MarkdownText.plain(h.inlines()));
                yield f;
            }
            case MarkdownText.Paragraph p -> flow(p.inlines(), openLink, "md-p");
            case MarkdownText.Quote q -> flow(q.inlines(), openLink, "md-quote");
            case MarkdownText.Rule r -> new Separator();
            case MarkdownText.CodeBlock c -> {
                Label l = new Label(c.text());
                l.getStyleClass().addAll("md-code-block", "mono");
                l.setMaxWidth(Double.MAX_VALUE);
                l.setMinHeight(Region.USE_PREF_SIZE);
                yield l;
            }
            case MarkdownText.ListBlock l -> {
                VBox list = new VBox(2);
                list.getStyleClass().add("md-list");
                int n = 1;
                for (List<MarkdownText.Inline> item : l.items()) {
                    Label mark = new Label(l.ordered() ? n++ + "." : "•");
                    mark.getStyleClass().add("md-list-mark");
                    mark.setMinWidth(Region.USE_PREF_SIZE);
                    TextFlow f = flow(item, openLink, "md-p");
                    HBox.setHgrow(f, Priority.ALWAYS);
                    list.getChildren().add(new HBox(6, mark, f));
                }
                yield list;
            }
        };
    }

    private static TextFlow flow(List<MarkdownText.Inline> inlines, Consumer<String> openLink, String style) {
        TextFlow f = new TextFlow();
        f.getStyleClass().add(style);
        for (MarkdownText.Inline x : inlines) {
            switch (x) {
                case MarkdownText.Code c -> {
                    Text t = new Text(c.text());
                    t.getStyleClass().addAll("md-text", "md-code");
                    f.getChildren().add(t);
                }
                case MarkdownText.Link l -> {
                    Hyperlink h = new Hyperlink(l.text());
                    h.getStyleClass().add("md-link");
                    h.setAccessibleHelp(l.url());
                    h.setTooltip(new javafx.scene.control.Tooltip(l.url()));
                    if (openLink != null) {
                        h.setOnAction(e -> openLink.accept(l.url()));
                    }
                    f.getChildren().add(h);
                }
                case MarkdownText.Text t -> {
                    Text n = new Text(t.text());
                    n.getStyleClass().add("md-text");
                    if (t.bold()) {
                        n.getStyleClass().add("md-bold");
                    }
                    if (t.italic()) {
                        n.getStyleClass().add("md-italic");
                    }
                    f.getChildren().add(n);
                }
            }
        }
        return f;
    }
}
