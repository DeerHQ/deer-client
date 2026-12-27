package deer.client.app.grid;

import javafx.geometry.Orientation;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;

/**
 * Due gruppi di comandi sulla stessa riga finché ci stanno con la loro larghezza minima, altrimenti uno sotto
 * l'altro. Sulla stessa riga il secondo tiene la larghezza che preferisce e il primo prende il resto; se non
 * basta, si stringono insieme verso il minimo.
 */
final class TwoGroups extends Pane {
    private final Region first;
    private final Region second;
    private final double gap;

    TwoGroups(Region first, Region second, double gap) {
        super(first, second);
        this.first = first;
        this.second = second;
        this.gap = gap;
    }

    private boolean fits(double width) {
        return width < 0 || first.minWidth(-1) + gap + second.minWidth(-1) <= width;
    }

    @Override
    public Orientation getContentBias() {
        return Orientation.HORIZONTAL;
    }

    @Override
    protected double computeMinWidth(double height) {
        return Math.max(first.minWidth(-1), second.minWidth(-1));
    }

    @Override
    protected double computePrefWidth(double height) {
        return first.prefWidth(-1) + gap + second.prefWidth(-1);
    }

    @Override
    protected double computeMinHeight(double width) {
        return computePrefHeight(width);
    }

    @Override
    protected double computePrefHeight(double width) {
        double a = first.prefHeight(-1);
        double b = second.prefHeight(-1);
        return fits(width) ? Math.max(a, b) : a + gap + b;
    }

    @Override
    protected void layoutChildren() {
        double width = getWidth();
        double a = first.prefHeight(-1);
        double b = second.prefHeight(-1);
        if (!fits(width)) {
            first.resizeRelocate(0, 0, width, a);
            second.resizeRelocate(0, snapPositionY(a + gap), width, b);
            return;
        }
        double min = second.minWidth(-1);
        double wanted = first.prefWidth(-1) + second.prefWidth(-1) - first.minWidth(-1) - min;
        double spare = width - gap - first.minWidth(-1) - min;
        double share = wanted <= 0 ? 1 : Math.min(1, spare / wanted);
        double right = snapSizeX(min + (second.prefWidth(-1) - min) * share);
        double height = Math.max(a, b);
        first.resizeRelocate(0, 0, width - gap - right, height);
        second.resizeRelocate(width - right, 0, right, height);
    }
}
