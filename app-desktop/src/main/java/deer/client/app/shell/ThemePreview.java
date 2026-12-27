package deer.client.app.shell;

import deer.client.app.I18n;
import deer.client.app.ui.Theme;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Una finestra in miniatura con i colori di un tema, per scegliere nelle
 * preferenze senza cambiare quello in uso. Il pannello si comporta come la
 * radice della scena ({@code .root}) con il solo foglio dei colori del tema
 * scelto: i controlli dentro prendono quei colori.
 */
public final class ThemePreview extends VBox {
    private final Label name = new Label();

    public ThemePreview() {
        super(6);
        getStyleClass().addAll("root", "theme-preview");
        HBox bar = new HBox(6);
        bar.getStyleClass().add("theme-preview-bar");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label run = new Label("▶ " + I18n.t("tool.editor"));
        run.getStyleClass().add("theme-preview-accent");
        bar.getChildren().addAll(new Label("Deer Client"), spacer, run);
        Label code = new Label("SELECT nome, citta FROM clienti;");
        code.getStyleClass().add("theme-preview-code");
        Label muted = new Label(I18n.t("prefs.themePreviewMuted"));
        muted.getStyleClass().add("theme-preview-muted");
        TextField field = new TextField(I18n.t("prefs.themePreviewField"));
        field.setFocusTraversable(false);
        field.setEditable(false);
        CheckBox check = new CheckBox(I18n.t("prefs.themePreviewCheck"));
        check.setSelected(true);
        check.setFocusTraversable(false);
        Button button = new Button(I18n.t("prefs.themePreviewButton"));
        button.setFocusTraversable(false);
        // La casella di testo cede posto a una casella di spunta e a un pulsante tradotti.
        check.setMinWidth(Region.USE_PREF_SIZE);
        button.setMinWidth(Region.USE_PREF_SIZE);
        getChildren().addAll(bar, name, code, muted, new HBox(8, field, check, button));
        setPrefWidth(440);
        setMouseTransparent(true);
    }

    /** Mostra i colori del tema scelto: {@code light}, {@code dark} o {@code system}. */
    public void show(String theme) {
        getStylesheets().setAll(Theme.colors(theme));
        String resolved = Theme.resolve(theme);
        String label = "dark".equals(resolved) ? I18n.t("menu.themeDark") : I18n.t("menu.themeLight");
        name.setText(Theme.SYSTEM.equals(theme) ? I18n.t("prefs.themeSystemNow", label) : label);
    }
}
