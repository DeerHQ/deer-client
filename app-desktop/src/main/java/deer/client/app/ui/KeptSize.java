package deer.client.app.ui;

import java.util.Optional;
import java.util.concurrent.TimeUnit;
import javafx.geometry.Rectangle2D;

/**
 * La misura di una finestra che passa da uno schermo a un altro con un'altra scala. Le misure sono senza
 * la scala, e un cambio di schermo non le cambia. Se però lo notano sia Windows sia JavaFX, tutti e due
 * ridimensionano la finestra, che al 100% può tornare grande la metà: qui si riconosce quel salto.
 */
final class KeptSize {
    /** Quanto può mancare a una misura cambiata due volte: bordi e barra del titolo non seguono la scala. */
    private static final double NEAR = 40;
    /** Per quanto, dopo un cambio di scala, la misura può ancora cambiare da sola: il trascinamento continua. */
    private static final long SETTLING = TimeUnit.SECONDS.toNanos(10);

    /** Quanto una finestra di Windows sporge dal bordo che si vede, al 100%, e un po' di margine. */
    private static final double BORDER = 12;

    record Size(double width, double height) {}

    private double scale;
    private double width;
    private double height;
    /** La scala nuova rispetto a quella di prima, all'ultimo cambio. */
    private double ratio = 1;
    private long changed;

    /** La misura a cui riportare la finestra, o vuoto se quella che ha va bene e d'ora in poi è la sua. */
    Optional<Size> back(double nowScale, double nowWidth, double nowHeight, long nanos) {
        if (scale != 0 && scale != nowScale) {
            ratio = nowScale / scale;
            changed = nanos;
        }
        scale = nowScale;
        if (ratio != 1 && nanos - changed < SETTLING
                && (jumped(nowWidth, nowHeight, ratio) || jumped(nowWidth, nowHeight, 1 / ratio))) {
            return Optional.of(new Size(width, height));
        }
        width = nowWidth;
        height = nowHeight;
        return Optional.empty();
    }

    /** Vero se la finestra tocca almeno due lati dell'area libera dello schermo: metà, un quarto, una colonna. */
    static boolean docked(Rectangle2D window, Rectangle2D area, double scale) {
        double near = BORDER * scale;
        int sides = 0;
        for (double off : new double[] {window.getMinX() - area.getMinX(), window.getMinY() - area.getMinY(),
                window.getMaxX() - area.getMaxX(), window.getMaxY() - area.getMaxY()}) {
            sides += Math.abs(off) < near ? 1 : 0;
        }
        return sides >= 2;
    }

    private boolean jumped(double nowWidth, double nowHeight, double by) {
        return closer(nowWidth, width, width * by) && closer(nowHeight, height, height * by);
    }

    /** Vero se la misura è quella saltata, e non quella di prima cambiata di poco. */
    private static boolean closer(double now, double before, double jumped) {
        double off = Math.abs(now - jumped);
        return off < NEAR && off < Math.abs(now - before);
    }
}
