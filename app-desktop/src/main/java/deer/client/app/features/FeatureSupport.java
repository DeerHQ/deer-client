package deer.client.app.features;

import deer.client.app.Fx;
import deer.client.db.MetaKind;
import java.net.URL;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Dialog;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;

/** Piccoli aiuti comuni ai componenti di questo package. */
final class FeatureSupport {
    private FeatureSupport() {}

    /** Il foglio di stile dei componenti di questo package, se c'è. */
    static String stylesheet() {
        URL url = FeatureSupport.class.getResource("/deer/client/app/features.css");
        return url == null ? null : url.toExternalForm();
    }

    /**
     * Dà al dialogo il proprietario e i fogli di stile della finestra
     * principale, più il nostro se la finestra non lo ha già (serve il tema,
     * che definisce i colori {@code -dc-*}).
     */
    static void style(Dialog<?> dialog) {
        if (Fx.owner() == null) {
            return;
        }
        dialog.initOwner(Fx.owner());
        Scene scene = Fx.owner().getScene();
        if (scene == null) {
            return;
        }
        dialog.getDialogPane().getStylesheets().addAll(scene.getStylesheets());
        String css = stylesheet();
        if (css != null && !dialog.getDialogPane().getStylesheets().contains(css)) {
            dialog.getDialogPane().getStylesheets().add(css);
        }
    }

    /** Copia il testo negli appunti. */
    static void copy(String text) {
        ClipboardContent content = new ClipboardContent();
        content.putString(text == null ? "" : text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    /** Un'area di testo in sola lettura, a spaziatura fissa. */
    static TextArea codeArea() {
        TextArea area = new TextArea();
        area.setEditable(false);
        area.getStyleClass().addAll("output", "feature-code");
        return area;
    }

    /** Un pulsante con testo e suggerimento. */
    static Button button(String text, String tooltip, Runnable action) {
        Button b = new Button(text);
        if (tooltip != null && !tooltip.isEmpty()) {
            b.setTooltip(new Tooltip(tooltip));
        }
        b.setOnAction(e -> action.run());
        return b;
    }

    /** L'icona di un tipo di oggetto, come nel navigator. */
    static String icon(MetaKind kind) {
        return switch (kind) {
            case CATALOG -> "◫";
            case SCHEMA -> "◧";
            case FOLDER -> "▸";
            case TABLE, SYSTEM_TABLE -> "▦";
            case VIEW, MATERIALIZED_VIEW -> "◰";
            case COLUMN -> "·";
            case PRIMARY_KEY -> "⚷";
            case FOREIGN_KEY -> "↗";
            case INDEX -> "≡";
            case PROCEDURE, FUNCTION, PACKAGE -> "ƒ";
            case SEQUENCE -> "#";
            case TRIGGER -> "⚡";
            case SYNONYM -> "≈";
            case OTHER -> "•";
            case ROLE -> "☺";
            case PARTITION -> "▤";
            case TYPE -> "τ";
            case JOB -> "⏱";
            case DB_LINK -> "⇄";
            case QUEUE -> "☰";
            case DIRECTORY -> "▸";
            case PUBLIC_SYNONYM -> "≈";
            case MVIEW_LOG, REFRESH_GROUP -> "⏱";
            case DATABASE_TRIGGER -> "⚡";
            case LINKED_SERVER -> "⇄";
            case PARTITION_FUNCTION, PARTITION_SCHEME -> "▤";
            case ASSEMBLY -> "ƒ";
            case CRYPTO_KEY, CERTIFICATE -> "⚷";
            case XML_SCHEMA -> "χ";
            case TEXT_INDEX -> "≣";
            case TEXT_CATALOG -> "▥";
            case LIBRARY, JAVA_CLASS, JAVA_RESOURCE, JAVA_SOURCE -> "ƒ";
            case OPERATOR, INDEXTYPE, DIMENSION, APP_CONTEXT -> "•";
            case CLUSTER -> "▤";
        };
    }
}
