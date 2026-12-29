package deer.client.app.ai;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.core.ConnectionProfile;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import javafx.scene.Scene;
import javafx.scene.control.SplitPane;
import javafx.stage.Stage;

/**
 * Dove sta il pannello AI: a destra degli editor nella finestra principale,
 * o in una finestra sua. Il pannello si crea alla prima apertura.
 */
public final class AiChatDock implements AiChatPanel.Host {
    /** La larghezza del pannello, come frazione della finestra, quando si apre. */
    static final double DIVIDER = 0.72;

    private final AppContext app;
    private final SplitPane split;
    private final Supplier<Optional<SqlEditorTab>> editor;
    private final BiConsumer<ConnectionProfile, String> openEditor;
    private AiChatPanel panel;
    private Stage floating;

    /**
     * @param split la divisione della finestra principale: navigator ed editor
     * @param editor l'editor SQL attivo
     * @param openEditor apre un editor nuovo con un testo, senza eseguirlo
     */
    public AiChatDock(AppContext app, SplitPane split, Supplier<Optional<SqlEditorTab>> editor,
            BiConsumer<ConnectionProfile, String> openEditor) {
        this.app = app;
        this.split = split;
        this.editor = editor;
        this.openEditor = openEditor;
    }

    /** Il pannello, creato se serve. */
    public AiChatPanel panel() {
        if (panel == null) {
            panel = new AiChatPanel(app, this);
        }
        return panel;
    }

    /** Vero se il pannello si vede, attaccato o in una finestra sua. */
    public boolean isShowing() {
        return panel != null && (split.getItems().contains(panel) || floating != null && floating.isShowing());
    }

    /** Mostra o nasconde il pannello. */
    public void toggle() {
        if (isShowing()) {
            hidePanel();
        } else {
            show();
        }
    }

    /** Mostra il pannello, attaccato a destra degli editor se non è in una finestra sua. */
    public void show() {
        AiChatPanel p = panel();
        p.refresh();
        if (floating != null) {
            floating.show();
            floating.toFront();
        } else if (!split.getItems().contains(p)) {
            double[] dividers = split.getDividerPositions();
            split.getItems().add(p);
            SplitPane.setResizableWithParent(p, false);
            split.setDividerPositions(dividers.length > 0 ? dividers[0] : 0.22, DIVIDER);
        }
        p.input().requestFocus();
    }

    @Override
    public Optional<SqlEditorTab> editor() {
        return editor.get();
    }

    @Override
    public void openEditor(ConnectionProfile profile, String text) {
        openEditor.accept(profile, text);
    }

    @Override
    public void hidePanel() {
        if (panel == null) {
            return;
        }
        split.getItems().remove(panel);
        if (floating != null) {
            floating.hide();
        }
    }

    @Override
    public void toggleFloating() {
        AiChatPanel p = panel();
        if (floating == null) {
            split.getItems().remove(p);
            floating = new Stage();
            floating.setTitle(I18n.t("ai.chat.title"));
            HelpContext.tag(floating, HelpTopic.AI_PANEL);
            Scene scene = new Scene(p, 460, 720);
            if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
                scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
                floating.initOwner(Fx.mainWindow());
            }
            floating.setScene(scene);
            floating.show();
        } else {
            Stage s = floating;
            floating = null;
            s.setScene(new Scene(new javafx.scene.layout.Region()));
            s.close();
            show();
        }
    }

    /** Vero se il pannello è in una finestra sua. */
    public boolean isFloating() {
        return floating != null;
    }
}
