package deer.client.app.widgets;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.I18n;
import deer.client.app.ProvaFile;
import deer.client.app.save.FileWork;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.transform.Translate;
import javafx.stage.Stage;
import javax.imageio.ImageIO;

/**
 * Un diagramma ER grande in una finestra: da lontano non costruisce le
 * righe delle colonne, da vicino solo quelle che si vedono; la sua immagine si
 * fa a pezzi, è uguale a quella fatta in un colpo solo e a ciò che si vede, e
 * ferma molto meno il thread JavaFX.
 */
public final class DiagrammaGrande {
    private static final int TABLES = 120;
    private static final int COLUMNS = 14;
    /** I bordi curvi cambiano appena se si disegnano a pezzi. */
    private static final int SHADE = 40;

    private final ProvaFile prova;
    private final ErDiagramPane pane;
    private final ErDiagramView view;
    private final Stage stage;

    private DiagrammaGrande(ProvaFile prova, ErDiagramPane pane, Stage stage) {
        this.prova = prova;
        this.pane = pane;
        this.view = pane.getView();
        this.stage = stage;
    }

    /**
     * Fa le prove in una finestra con lo stile di {@code like}, poi la chiude.
     *
     * @param file dove esportare il diagramma
     * @param leave ciò che fa la chiusura dell'app per aspettare i file; vero se sono finiti
     */
    public static void verify(ProvaFile prova, Scene like, FileWork files, Path file, BooleanSupplier leave)
            throws Exception {
        DiagrammaGrande diagram = fx(() -> {
            ErDiagramPane pane = new ErDiagramPane(files);
            pane.setModel(model());
            Scene scene = new Scene(pane, 1200, 800);
            scene.getStylesheets().setAll(like.getStylesheets());
            Stage stage = new Stage();
            stage.setScene(scene);
            stage.show();
            return new DiagrammaGrande(prova, pane, stage);
        });
        try {
            diagram.rows();
            diagram.image();
            diagram.stops();
            diagram.leaving(file, leave);
        } finally {
            fx(() -> {
                diagram.stage.close();
                return null;
            });
        }
    }

    private static ErModel model() {
        List<ErTable> tables = new ArrayList<>();
        List<ErLink> links = new ArrayList<>();
        for (int i = 0; i < TABLES; i++) {
            List<ErColumn> columns = new ArrayList<>();
            columns.add(new ErColumn("id", "bigint", true, false, false));
            for (int c = 1; c < COLUMNS; c++) {
                columns.add(new ErColumn("colonna_" + c, c % 3 == 0 ? "varchar(200)" : "integer", false, c == 1,
                        c % 2 == 0));
            }
            tables.add(new ErTable("t" + i, "tabella_" + i, "main", columns));
            if (i > 0) {
                links.add(new ErLink("t" + i, List.of("colonna_1"), "t" + i / 3, List.of("id"), "fk_" + i));
            }
        }
        return new ErModel(tables, links);
    }

    private void rows() throws Exception {
        prova.check(await(() -> fx(() -> view.getZoom() < 0.3)), "il diagramma non si adatta alla finestra");
        prova.check(shown(".er-table-trace") == TABLES, "da lontano la traccia delle colonne non c'è per tutte");
        prova.check(built() == 0, "da lontano ci sono i testi di " + built() + " tabelle");
        farLinks();
        fx(() -> {
            view.reset();
            view.centerOn("t0");
            return null;
        });
        prova.check(await(() -> fx(() -> TABLES - shown(".er-table-trace") == inView())),
                "da vicino mancano le righe di qualche tabella");
        int near = built();
        prova.check(near > 0 && near < TABLES / 2, "da vicino ci sono i testi di " + near + " tabelle");
        prova.check(fx(() -> shown(".er-link-far") == 0 && shown(".er-link") == TABLES - 1),
                "da vicino i collegamenti non sono uno per uno");
        prova.check(fx(() -> !view.lookupAll(".er-link-mark").isEmpty()), "da vicino mancano i segni");
        looksLikeImage();
        arrows();
        fx(() -> {
            view.fit();
            return null;
        });
        prova.check(await(() -> fx(() -> shown(".er-table-trace") == TABLES)), "tornando lontano le righe restano");
    }

    /** Maiusc+frecce avanti e indietro: la tabella torna dov'era, senza sommare lo spessore del bordo. */
    private void arrows() throws Exception {
        List<Point2D> places = fx(() -> {
            List<Point2D> seen = new ArrayList<>();
            view.select("t0");
            seen.add(view.getPositions().get("t0"));
            for (KeyCode key : List.of(KeyCode.RIGHT, KeyCode.DOWN, KeyCode.LEFT, KeyCode.UP)) {
                for (int i = 0; i < 5; i++) {
                    view.applyCss();
                    view.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", key, true, false, false, false));
                }
                seen.add(view.getPositions().get("t0"));
            }
            view.select(null);
            return seen;
        });
        prova.check(places.getFirst().equals(places.getLast()) && !places.getFirst().equals(places.get(2)),
                "con le frecce la tabella non torna al suo posto: " + places);
    }

    /** Da lontano i collegamenti sono un disegno solo, tranne quelli della tabella scelta. */
    private void farLinks() throws Exception {
        prova.check(fx(() -> shown(".er-link-far") > 0 && shown(".er-link") == 0),
                "da lontano i collegamenti sono ancora uno per uno");
        prova.check(fx(() -> view.lookupAll(".er-link-mark").isEmpty()), "da lontano ci sono i segni dei collegamenti");
        fx(() -> {
            view.select("t1");
            return null;
        });
        // t1 riferisce t0, e t3, t4 e t5 riferiscono t1.
        prova.check(await(() -> fx(() -> shown(".er-link") == 4 && shown(".er-link-active") == 4)),
                "da lontano non si distinguono i collegamenti della tabella scelta");
        fx(() -> {
            view.select(null);
            return null;
        });
        prova.check(await(() -> fx(() -> shown(".er-link") == 0)), "i collegamenti di prima restano distinti");
    }

    /** Le tabelle che toccano la vista. */
    private int inView() {
        Bounds seen = view.localToScene(view.getLayoutBounds());
        return (int) view.lookupAll(".er-table").stream()
                .filter(n -> n.localToScene(n.getLayoutBounds()).intersects(seen)).count();
    }

    private int built() throws Exception {
        return fx(() -> (int) view.lookupAll(".er-pk").stream().count());
    }

    private int shown(String selector) {
        return (int) view.lookupAll(selector).stream().filter(Node::isVisible).count();
    }

    /** Al 100% l'immagine è ciò che si vede nella finestra. */
    private void looksLikeImage() throws Exception {
        PngWriter.Pixels all = photo(TilePhoto.TILE);
        int[] origin = new int[2];
        PngWriter.Pixels seen = PngWriter.pixels(fx(() -> {
            Node content = view.getChildrenUnmodifiable().getFirst();
            Translate pan = (Translate) content.getTransforms().getFirst();
            pan.setX(Math.rint(pan.getX()));
            pan.setY(Math.rint(pan.getY()));
            Bounds b = content.getBoundsInLocal();
            origin[0] = (int) -(pan.getX() + Math.floor(b.getMinX() - 20));
            origin[1] = (int) -(pan.getY() + Math.floor(b.getMinY() - 20));
            return view.snapshot(null, null);
        }));
        int different = 0;
        int compared = 0;
        // Il bordo della vista con il fuoco non fa parte dell'immagine.
        for (int y = 4; y < seen.height() - 4; y++) {
            for (int x = 4; x < seen.width() - 4; x++) {
                int ax = x + origin[0];
                int ay = y + origin[1];
                if (ax >= 0 && ay >= 0 && ax < all.width() && ay < all.height()) {
                    compared++;
                    if (shade(seen.argb()[y * seen.width() + x], all.argb()[ay * all.width() + ax]) > SHADE) {
                        different++;
                    }
                }
            }
        }
        prova.check(compared > 100_000 && different == 0,
                "l'immagine non è ciò che si vede: " + different + " pixel diversi su " + compared);
    }

    private void image() throws Exception {
        PngWriter.Pixels whole = photo(Integer.MAX_VALUE);
        same("a pezzi", whole, photo(TilePhoto.TILE));
        CompletableFuture<PngWriter.Pixels> started = fx(() -> {
            CompletableFuture<PngWriter.Pixels> photo = view.photo();
            prova.check(!photo.isDone(), "la foto è già finita");
            view.select("t5");
            view.setPositions(java.util.Map.of("t7", new javafx.geometry.Point2D(-3000, -3000)));
            return photo;
        });
        same("di un diagramma che intanto cambia", whole, started.get());
        prova.check(photo(TilePhoto.TILE).width() > whole.width(), "la foto dopo non ha la tabella spostata");
    }

    private void same(String what, PngWriter.Pixels expected, PngWriter.Pixels found) {
        boolean size = expected.width() == found.width() && expected.height() == found.height();
        int different = 0;
        for (int i = 0; size && i < expected.argb().length; i++) {
            if (shade(expected.argb()[i], found.argb()[i]) > SHADE) {
                different++;
            }
        }
        prova.check(size && different == 0, "l'immagine " + what + " è diversa: " + found.width() + "×" + found.height()
                + " invece di " + expected.width() + "×" + expected.height() + ", " + different + " pixel");
    }

    private static int shade(int a, int b) {
        int most = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            most = Math.max(most, Math.abs((a >>> shift & 255) - (b >>> shift & 255)));
        }
        return most;
    }

    /** Il più breve tra i fermi più lunghi di tre foto: una macchina carica ne allunga qualcuno. */
    private void stops() throws Exception {
        long whole = Long.MAX_VALUE;
        long tiles = Long.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            whole = Math.min(whole, longestStop(() -> photo(Integer.MAX_VALUE)));
            tiles = Math.min(tiles, longestStop(() -> photo(TilePhoto.TILE)));
        }
        System.out.println("SMOKE diagramma di " + TABLES + " tabelle: la foto ferma il thread JavaFX " + tiles
                + " ms, in un colpo solo " + whole + " ms");
        prova.check(tiles < whole / 2, "la foto a pezzi ferma il thread JavaFX " + tiles + " ms, in un colpo solo "
                + whole);
    }

    /** Chi esce appena chiesta l'immagine aspetta che sia scritta: non il tempo massimo, e poi una domanda. */
    private void leaving(Path file, BooleanSupplier leave) throws Exception {
        AtomicBoolean asked = new AtomicBoolean();
        Thread refusal = Thread.ofVirtual().start(() -> {
            try {
                Stage question = ProvaFile.awaitWindow(I18n.t("save.unfinished.title"));
                asked.set(true);
                Platform.runLater(() -> ((Button) ((DialogPane) question.getScene().getRoot())
                        .lookupButton(ButtonType.CANCEL)).fire());
            } catch (Exception e) {
                // Nessuna domanda: è ciò che si vuole.
            }
        });
        boolean left = fx(() -> {
            pane.exportPngTo(file);
            return leave.getAsBoolean();
        });
        refusal.interrupt();
        refusal.join();
        prova.check(left && !asked.get(), "uscendo durante la foto si chiede se lasciare il file");
        if (left) {
            var image = ImageIO.read(file.toFile());
            PngWriter.Pixels whole = photo(TilePhoto.TILE);
            prova.check(image.getWidth() == whole.width() && image.getHeight() == whole.height(),
                    "uscendo durante la foto l'immagine è di " + image.getWidth() + "×" + image.getHeight());
        }
    }

    private PngWriter.Pixels photo(int tile) throws Exception {
        return fx(() -> view.photo(tile)).get();
    }

    private static long longestStop(Callable<?> action) throws Exception {
        AtomicBoolean running = new AtomicBoolean(true);
        AtomicLong longest = new AtomicLong();
        Thread probe = Thread.ofPlatform().daemon().start(() -> {
            while (running.get()) {
                long start = System.nanoTime();
                try {
                    fx(() -> null);
                    longest.accumulateAndGet((System.nanoTime() - start) / 1_000_000, Math::max);
                    Thread.sleep(2);
                } catch (Exception e) {
                    return;
                }
            }
        });
        try {
            action.call();
        } finally {
            running.set(false);
            probe.join();
        }
        return longest.get();
    }
}
