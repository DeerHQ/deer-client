package deer.client.app.insight;

import deer.client.analysis.dashboard.Tile;
import deer.client.app.AppContext;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.stage.Stage;

/**
 * Una tessera «crescita» in una finestra sua, per la sessione lunga con il file
 * della crescita fermo: la finestra di una dashboard vera alla chiusura
 * chiede conferma.
 */
public final class TesseraCrescita {
    private TesseraCrescita() {}

    /** Apre la finestra e la tessera comincia a leggere. */
    public static void open(AppContext app, String connectionId) {
        TileView view = new TileView(app, new Tile("ferma", "crescita", Tile.Source.GROWTH, connectionId, "",
                Tile.Viz.TABLE, 0, 0, 0, 1, 1, 0, 0, false, 0, 100, ""));
        Stage stage = new Stage();
        stage.setScene(new Scene(view, 320, 240));
        stage.setOnHidden(e -> view.stop());
        view.start();
        stage.show();
    }

    /** Vero quando la tessera di quella radice ha finito almeno una lettura. */
    public static boolean loaded(Node root) {
        return ((TileView) root).loads() > 0;
    }
}
