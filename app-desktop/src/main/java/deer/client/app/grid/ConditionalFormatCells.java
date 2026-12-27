package deer.client.app.grid;

import javafx.scene.control.Cell;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.Circle;
import javafx.scene.Node;
import javafx.scene.paint.Color;

/** Mette su una cella della griglia lo sfondo e l'icona di una {@link ConditionalFormats.Look}. */
public final class ConditionalFormatCells {
    private ConditionalFormatCells() {}

    /**
     * Applica lo stile; con la cella selezionata lo sfondo resta quello della
     * selezione, l'icona resta.
     */
    public static void apply(Cell<?> cell, ConditionalFormats.Look look, boolean selected) {
        cell.setStyle(selected || look.style().isEmpty() ? "" : look.style());
        if (look.icon() != null) {
            cell.setGraphic(icon(look.icon(), look.iconColor()));
        }
    }

    /** L'icona: triangolo in giù, cerchio, triangolo in su. */
    static Node icon(ConditionalFormats.IconLevel level, String color) {
        Color c = Color.web(color);
        Node n = switch (level) {
            case LOW -> new Polygon(0, 0, 10, 0, 5, 8);
            case MIDDLE -> new Circle(4.5);
            case HIGH -> new Polygon(0, 8, 10, 8, 5, 0);
        };
        if (n instanceof javafx.scene.shape.Shape s) {
            s.setFill(c);
        }
        n.getStyleClass().add("cell-format-icon");
        n.setAccessibleText(switch (level) {
            case LOW -> "▼";
            case MIDDLE -> "●";
            case HIGH -> "▲";
        });
        return n;
    }
}
