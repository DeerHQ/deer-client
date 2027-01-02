package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.nio.file.Path;
import java.util.function.Function;
import java.util.function.Predicate;
import javafx.scene.Node;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;

/** Un gruppo di schede: il suo {@link TabPane} e la sua disposizione. La finestra ne usa due. */
final class TabGroup {
    final EditorTabPane pane;
    private EditorTabsLayout layout;

    TabGroup(Function<Tab, Node> focusTarget) {
        pane = new EditorTabPane(focusTarget);
        pane.getStyleClass().add("editor-tabs");
        A11y.name(pane, I18n.t("access.editorTabs"));
        pane.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);
        pane.setTabDragPolicy(TabPane.TabDragPolicy.REORDER);
    }

    EditorTabsLayout layout(Predicate<Tab> close, Path configDir) {
        layout = new EditorTabsLayout(pane, close, configDir);
        return layout;
    }

    EditorTabsLayout layout() {
        return layout;
    }
}
