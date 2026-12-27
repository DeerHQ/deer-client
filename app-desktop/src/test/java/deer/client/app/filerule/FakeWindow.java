package deer.client.app.filerule;

import java.nio.file.Path;
import javafx.scene.Node;

/** In {@link FileRuleTest} fa una finestra: nomina un tipo di {@code javafx.scene}. */
final class FakeWindow {
    static Node content;

    private FakeWindow() {}

    /** Fa la parte di {@code Fx.on}: esegue una callback scritta altrove. */
    static void relay(Runnable callback) {
        callback.run();
    }

    static void open(Path file) {
        FakeStore.load(file);
    }
}
