package deer.client.app.ui;

import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.LineNumberFactory;

/** Accanto al numero di riga di un confronto il segno della differenza: non si affida tutto al colore. */
public final class DiffMarks {
    private DiffMarks() {}

    /** Mette (o rinfresca, dopo aver cambiato gli stili) numeri di riga e segni. */
    public static void apply(CodeArea area) {
        var numbers = LineNumberFactory.get(area);
        area.setParagraphGraphicFactory(line -> {
            var styles = area.getParagraph(line).getParagraphStyle();
            String sign = styles.contains("diff-deleted") ? "−"
                    : styles.contains("diff-inserted") ? "+" : styles.contains("diff-changed") ? "~" : " ";
            Label mark = new Label(sign);
            mark.setMinWidth(14);
            mark.setAlignment(javafx.geometry.Pos.CENTER);
            return new HBox(numbers.apply(line), mark);
        });
    }
}
