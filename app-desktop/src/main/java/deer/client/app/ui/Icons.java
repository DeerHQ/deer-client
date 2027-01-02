package deer.client.app.ui;

import deer.client.db.MetaKind;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Labeled;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Pane;
import javafx.scene.shape.SVGPath;
import javafx.scene.transform.Scale;

/**
 * Crea i nodi delle {@link Icon icone}. Un'icona è un riquadro quadrato con
 * le classi CSS {@code icon} e {@code icon-<nome>}; dentro, i tracciati hanno
 * {@code icon-stroke}, {@code icon-fill} o {@code icon-tint}. Il colore è il
 * looked-up color {@code -dc-icon-color}: il tema dà un grigio neutro e un
 * colore semantico a molte icone (esegui verde, ferma rosso, tabella blu…);
 * per cambiarlo basta ridefinire {@code -dc-icon-color} su un antenato o
 * sull'icona stessa, per esempio {@code .accent .icon { -dc-icon-color: white; }}.
 */
public final class Icons {
    /** Il lato standard di un'icona, in pixel. */
    public static final double SIZE = 16;

    private Icons() {}

    /** La scala dell'interfaccia (1 = 100%): le icone la seguono anche se sono già a schermo. */
    static final javafx.beans.property.DoubleProperty FACTOR = new javafx.beans.property.SimpleDoubleProperty(1);

    /** L'icona a 16 pixel. */
    public static Node get(Icon icon) {
        return get(icon, SIZE);
    }

    /** L'icona al lato dato, in pixel. */
    public static Node get(Icon icon, double size) {
        Group shapes = new Group();
        for (String raw : icon.paths()) {
            SVGPath path = new SVGPath();
            String kind = raw.length() > 2 && raw.charAt(1) == ':' ? raw.substring(0, 1) : "";
            path.setContent(kind.isEmpty() ? raw : raw.substring(2));
            switch (kind) {
                case "F" -> path.getStyleClass().add("icon-fill");
                case "B" -> path.getStyleClass().addAll("icon-fill", "icon-stroke");
                case "T" -> path.getStyleClass().add("icon-tint");
                default -> path.getStyleClass().add("icon-stroke");
            }
            shapes.getChildren().add(path);
        }
        Scale scale = new Scale();
        scale.xProperty().bind(FACTOR.multiply(size / SIZE));
        scale.yProperty().bind(FACTOR.multiply(size / SIZE));
        shapes.getTransforms().add(scale);
        Pane box = new Pane(shapes);
        box.getStyleClass().addAll("icon", "icon-" + icon.cssName());
        for (var side : java.util.List.of(box.minWidthProperty(), box.prefWidthProperty(), box.maxWidthProperty(),
                box.minHeightProperty(), box.prefHeightProperty(), box.maxHeightProperty())) {
            side.bind(FACTOR.multiply(size));
        }
        box.setMouseTransparent(true);
        box.getProperties().put(Icon.class, icon);
        return box;
    }

    /** L'icona con questo nome CSS, per esempio {@code Icons.of("run")}. */
    public static Node of(String name) {
        return get(Icon.byName(name));
    }

    /** Mette l'icona accanto al testo del controllo. */
    public static <T extends Labeled> T with(T control, Icon icon) {
        control.setGraphic(get(icon));
        return control;
    }

    /**
     * Un pulsante di sola icona: il testo resta per l'accessibilità ma non si
     * vede, e il suggerimento dice che cosa fa.
     */
    public static <T extends ButtonBase> T only(T button, Icon icon, String tooltip) {
        button.setGraphic(get(icon));
        button.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        if (!button.getStyleClass().contains("icon-button")) {
            button.getStyleClass().add("icon-button");
        }
        if (tooltip != null && !tooltip.isBlank()) {
            button.setTooltip(new Tooltip(tooltip));
            if (button.getText() == null || button.getText().isEmpty()) {
                button.setAccessibleText(tooltip);
            }
        }
        return button;
    }

    /** L'icona di un tipo di oggetto del database. */
    public static Icon forKind(MetaKind kind) {
        return switch (kind) {
            case CATALOG -> Icon.DATABASE;
            case SCHEMA -> Icon.SCHEMA;
            case FOLDER -> Icon.FOLDER;
            case TABLE, SYSTEM_TABLE -> Icon.TABLE;
            case VIEW, MATERIALIZED_VIEW -> Icon.VIEW;
            case COLUMN -> Icon.COLUMN;
            case PRIMARY_KEY -> Icon.PRIMARY_KEY;
            case FOREIGN_KEY -> Icon.FOREIGN_KEY;
            case INDEX -> Icon.INDEX;
            case PROCEDURE, FUNCTION -> Icon.FUNCTION;
            case PACKAGE -> Icon.PACKAGE;
            case SEQUENCE -> Icon.SEQUENCE;
            case TRIGGER -> Icon.TRIGGER;
            case SYNONYM -> Icon.SYNONYM;
            case OTHER -> Icon.OTHER;
            case ROLE -> Icon.USER;
            case PARTITION -> Icon.TABLE;
            case TYPE -> Icon.CODE;
            case JOB -> Icon.HISTORY;
            case DB_LINK -> Icon.EXTERNAL;
            case QUEUE -> Icon.TASKS;
            case DIRECTORY -> Icon.FOLDER;
            case PUBLIC_SYNONYM -> Icon.SYNONYM;
            case MVIEW_LOG, REFRESH_GROUP -> Icon.HISTORY;
            case DATABASE_TRIGGER -> Icon.TRIGGER;
            case LINKED_SERVER -> Icon.EXTERNAL;
            case PARTITION_FUNCTION, PARTITION_SCHEME -> Icon.TABLE;
            case ASSEMBLY -> Icon.PACKAGE;
            case CRYPTO_KEY, CERTIFICATE -> Icon.PRIMARY_KEY;
            case XML_SCHEMA -> Icon.CODE;
            case TEXT_INDEX, TEXT_CATALOG -> Icon.INDEX;
            case LIBRARY, JAVA_CLASS, JAVA_RESOURCE -> Icon.PACKAGE;
            case OPERATOR, INDEXTYPE, DIMENSION, APP_CONTEXT -> Icon.OTHER;
            case CLUSTER -> Icon.TABLE;
            case JAVA_SOURCE -> Icon.CODE;
        };
    }
}
