package deer.client.app.filerule;

import java.nio.file.Path;
import javafx.scene.Node;

/** In {@link FileRuleTest} fa una finestra: nomina un tipo di {@code javafx.scene}. */
final class OtherFakeWindow {
    static Node content;

    private OtherFakeWindow() {}

    static void open(Path file) {
        FakeStore.load(file);
    }
}
