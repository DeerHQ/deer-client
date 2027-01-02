package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.ui.Contrast;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.util.Locale;
import java.util.Optional;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.layout.HBox;
import javafx.scene.shape.Circle;

/**
 * I segni dell'ambiente su una scheda dell'editor: il pallino del colore
 * della connessione, per PROD e UAT una piccola etichetta, e le classi CSS
 * {@code tab-env-<ambiente>} sulla scheda e {@code env-<ambiente>} sul
 * contenuto, che app.css usa per la striscia colorata sopra l'editor.
 */
public final class EditorTabMarks {
    private static final String[] ENV_CLASSES = envClasses("env-");
    private static final String[] TAB_CLASSES = envClasses("tab-env-");
    /** Nelle proprietà del contenuto: i segni che lui e la sua scheda hanno adesso. */
    private static final Object SHOWN = new Object();

    /** Ciò da cui dipendono i segni; {@code environment} è {@code null} senza connessione. */
    private record Marks(Environment environment, String color, boolean simulated) {}

    private EditorTabMarks() {}

    /**
     * Aggiorna la scheda e il suo contenuto per la connessione scelta. Se i
     * segni sono già quelli non tocca niente: cambiare una classe del contenuto
     * fa rifare a JavaFX il CSS di tutta la scheda, e l'editor passa di qui a
     * ogni esecuzione, quando comincia e quando finisce.
     *
     * @param tab la scheda dell'editor
     * @param content il contenuto della scheda, che riceve la classe dell'ambiente
     * @param profile la connessione dell'editor, se c'è
     */
    public static void apply(Tab tab, Node content, Optional<ConnectionProfile> profile) {
        Environment env = profile.map(ConnectionProfile::environment).orElse(null);
        Marks marksNow = new Marks(env, env == null ? null : Contrast.onSurface(env.color()),
                profile.isPresent() && deer.client.core.SimulationMode.isOn(profile.get().id()));
        if (marksNow.equals(content.getProperties().put(SHOWN, marksNow))) {
            return;
        }
        tab.getStyleClass().removeAll(TAB_CLASSES);
        tab.getStyleClass().remove("tab-simulation");
        content.getStyleClass().removeAll(ENV_CLASSES);
        if (env == null) {
            tab.setGraphic(Icons.get(Icon.SQL_EDITOR, 14));
            return;
        }
        String name = env.name().toLowerCase(Locale.ROOT);
        tab.getStyleClass().add("tab-env-" + name);
        content.getStyleClass().add("env-" + name);
        Circle dot = new Circle(4);
        dot.getStyleClass().add("tab-env-dot");
        dot.setStyle("-fx-fill: " + marksNow.color() + ";");
        HBox marks = new HBox(5, dot);
        marks.setAlignment(Pos.CENTER_LEFT);
        marks.getStyleClass().add("tab-marks");
        // Il nome scritto, non solo il colore: si distingue anche in scala di grigi.
        marks.getChildren().add(chip(env));
        if (marksNow.simulated()) {
            // La simulazione si vede anche dal titolo della scheda.
            tab.getStyleClass().add("tab-simulation");
            Label sim = new Label(I18n.t("simulation.tabChip"));
            sim.getStyleClass().add("simulation-chip");
            sim.setAccessibleText(I18n.t("simulation.banner"));
            marks.getChildren().add(sim);
        }
        marks.setAccessibleText(I18n.t("access.environment", env.name()));
        tab.setGraphic(marks);
    }

    /** L'etichetta dell'ambiente nei colori del tema: {@code env-chip env-chip-<ambiente>}. */
    public static Label chip(Environment env) {
        Label chip = new Label(env.name());
        chip.getStyleClass().addAll("env-chip", "env-chip-" + env.name().toLowerCase(Locale.ROOT));
        chip.setAccessibleText(I18n.t("access.environment", env.name()));
        return chip;
    }

    private static String[] envClasses(String prefix) {
        Environment[] all = Environment.values();
        String[] out = new String[all.length];
        for (int i = 0; i < all.length; i++) {
            out[i] = prefix + all[i].name().toLowerCase(Locale.ROOT);
        }
        return out;
    }
}
