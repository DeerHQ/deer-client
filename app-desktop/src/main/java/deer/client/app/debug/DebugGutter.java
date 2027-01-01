package deer.client.app.debug;

import java.util.HashSet;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.LineNumberFactory;

/** Il margine con i numeri di riga e i punti di interruzione; le righe si contano da 0. */
public final class DebugGutter {
    private DebugGutter() {}

    public static void install(CodeArea code, IntPredicate marked, IntConsumer clicked) {
        var numbers = LineNumberFactory.get(code);
        code.setParagraphGraphicFactory(line -> {
            Label mark = new Label(marked.test(line) ? "●" : " ");
            mark.getStyleClass().add("debug-breakpoint");
            mark.setMinWidth(14);
            HBox box = new HBox(mark, numbers.apply(line));
            box.getStyleClass().add("sql-gutter");
            box.setOnMouseClicked(e -> clicked.accept(line));
            return box;
        });
    }

    /** Ridisegna il margine dopo che i punti sono cambiati. */
    public static void refresh(CodeArea code) {
        var factory = code.getParagraphGraphicFactory();
        code.setParagraphGraphicFactory(null);
        code.setParagraphGraphicFactory(factory);
    }

    /** L'insieme con la riga aggiunta o tolta. */
    public static Set<Integer> toggled(Set<Integer> lines, int line) {
        Set<Integer> out = new HashSet<>(lines);
        if (!out.remove(line)) {
            out.add(line);
        }
        return out;
    }
}
