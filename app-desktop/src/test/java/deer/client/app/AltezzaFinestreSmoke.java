package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.editor.ParametersWindow;
import deer.client.app.objects.NavigatorStore;
import deer.client.app.objects.ObjectActions;
import deer.client.app.objects.SqlActionDialog;
import deer.client.app.shell.WindowFit;
import deer.client.core.ConnectionProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Le finestre di dialogo ridimensionabili si aprono alte quanto il contenuto: «Connessione», «Preferenze» e
 * l'anteprima di un SQL, a freddo.
 *
 * <p>Senza un gestore delle finestre la misura finale è sempre giusta: il
 * difetto si vede dalle misure chieste prima. Se una è più bassa del
 * contenuto, un gestore lento può lasciare la finestra così; quindi qui si
 * guardano tutte, non solo l'ultima.
 */
final class AltezzaFinestreSmoke {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final ProvaFile prova;

    AltezzaFinestreSmoke(AppContext app, ConnectionProfile profile, ProvaFile prova) {
        this.app = app;
        this.profile = profile;
        this.prova = prova;
    }

    void steps() throws Exception {
        opens(I18n.t("conn.title"), () -> ConnectionDialog.show(app, profile));
        testOpensOnScreen();
        testStaysOnScreen(false);
        testStaysOnScreen(true);
        opens(I18n.t("params.title"), ParametersWindow::show);
        testParametersScroll();
        testFilterIsNarrow();
        opens(I18n.t("prefs.title"), () -> PreferencesDialog.show(app));
        String title = I18n.t("objects.sqlPreview");
        opens(title, () -> SqlActionDialog.show(app, profile,
                SqlActionDialog.Request.of(title, title, "CREATE TABLE prova (id INTEGER)"), null, null));
    }

    /** Una finestra di dialogo più alta dello schermo, appena aperta, ha i pulsanti e il titolo dentro. */
    private void testOpensOnScreen() throws Exception {
        String title = "Più alta dello schermo";
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        Platform.runLater(() -> {
            Region tall = new Region();
            tall.setPrefHeight(screen.getHeight() + 400);
            ScrollPane content = new ScrollPane(tall);
            content.setPrefViewportHeight(screen.getHeight() + 200);
            Dialog<ButtonType> dialog = new Dialog<>();
            dialog.setTitle(title);
            dialog.setResizable(true);
            dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
            dialog.getDialogPane().setContent(content);
            WindowFit.onOpen(dialog);
            dialog.showAndWait();
        });
        Stage window = awaitWindow(title);
        DialogPane pane = fx(() -> (DialogPane) window.getScene().getRoot());
        prova.check(await(() -> fx(() -> bottom(pane)) <= screen.getMaxY()),
                "all'apertura OK finisce sotto lo schermo");
        prova.check(fx(window::getY) >= screen.getMinY(), "all'apertura la barra del titolo esce in alto");
        System.out.printf(Locale.ROOT, "SMOKE altezza-finestre all'apertura: OK finisce a %.0f, lo schermo a %.0f%n",
                fx(() -> bottom(pane)), screen.getMaxY());
        fx(() -> {
            ((Button) pane.lookupButton(ButtonType.CANCEL)).fire();
            return null;
        });
        prova.check(await(() -> fx(() -> !window.isShowing())), "«Annulla» non chiude la finestra alta");
    }

    /** Con troppi parametri scorrono i campi: i pulsanti restano nello schermo e il campo attivo si vede. */
    private void testParametersScroll() throws Exception {
        int count = 60;
        Platform.runLater(() -> ParametersWindow.show(count));
        Stage window = awaitWindow(I18n.t("params.title"));
        DialogPane pane = fx(() -> (DialogPane) window.getScene().getRoot());
        double screen = Screen.getPrimary().getVisualBounds().getMaxY();
        prova.check(await(() -> fx(() -> bottom(pane)) <= screen), "«Parametri»: i pulsanti sono sotto lo schermo");
        ScrollPane scroll = fx(() -> (ScrollPane) pane.getContent());
        List<TextField> fields = fx(() -> ProvaFile.nodes(scroll.getContent()).filter(TextField.class::isInstance)
                .map(TextField.class::cast).filter(TextField::isEditable).toList());
        prova.check(fields.size() == count, "«Parametri»: " + fields.size() + " campi");
        prova.check(await(() -> fx(fields.getFirst()::isFocused)), "«Parametri»: il primo campo non ha il fuoco");
        for (int i = 1; i < count; i++) {
            tab(window, false, fields.get(i), scroll);
        }
        for (int i = count - 2; i >= 0; i--) {
            tab(window, true, fields.get(i), scroll);
        }
        close(window, pane, "«Parametri»");
    }

    private void tab(Stage window, boolean back, TextField next, ScrollPane scroll) throws Exception {
        fx(() -> {
            Event.fireEvent(window.getScene().getFocusOwner(), new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.TAB,
                    back, false, false, false));
            scroll.layout();
            return null;
        });
        prova.check(await(() -> fx(() -> {
            Bounds shown = scroll.localToScreen(scroll.getLayoutBounds());
            Bounds field = next.localToScreen(next.getLayoutBounds());
            return next.isFocused() && field.getMinY() >= shown.getMinY() - 1 && field.getMaxY() <= shown.getMaxY() + 1;
        })), "«Parametri»: il campo attivo non si vede dopo " + (back ? "Maiusc+Tab" : "Tab"));
    }

    /** Il testo di aiuto va a capo: su una riga sola portava OK fuori dallo schermo. */
    private void testFilterIsNarrow() throws Exception {
        NavigatorStore store = new NavigatorStore(app.platform().directories().config().resolve("filtro-prova.json"));
        Platform.runLater(() -> ObjectActions.editFilter(store, app.writes(), profile, () -> { }));
        Stage window = awaitWindow(I18n.t("objects.filterTitle"));
        DialogPane pane = fx(() -> (DialogPane) window.getScene().getRoot());
        ProvaFile.sleep(0.3);
        System.out.printf(Locale.ROOT, "SMOKE altezza-finestre filtro: %.0f x %.0f%n", fx(window::getWidth),
                fx(window::getHeight));
        prova.check(fx(window::getWidth) <= 800, "«Filtro della connessione» è larga " + fx(window::getWidth));
        prova.check(fx(() -> pane.getHeight() >= pane.prefHeight(pane.getWidth()) - 1),
                "«Filtro della connessione»: il testo di aiuto è tagliato");
        close(window, pane, "«Filtro della connessione»");
    }

    private static boolean whole(Label text) {
        return text.getHeight() >= text.prefHeight(text.getWidth()) - 1;
    }

    private void close(Stage window, DialogPane pane, String what) throws Exception {
        fx(() -> {
            ((Button) pane.lookupButton(ButtonType.CANCEL)).fire();
            return null;
        });
        prova.check(await(() -> fx(() -> !window.isShowing())), what + ": «Annulla» non chiude");
    }

    /**
     * Dopo «Prova la connessione» la finestra cresce, ma OK e Annulla restano nello schermo: da una
     * finestra appoggiata in basso, e da una già alta quanto lo schermo.
     */
    private void testStaysOnScreen(boolean tall) throws Exception {
        String title = I18n.t("conn.title");
        String what = "«Prova la connessione» con la finestra " + (tall ? "alta quanto lo schermo" : "in basso");
        ConnectionProfile empty = new ConnectionProfile("smoke-prova", "Prova", profile.driverId(), "", 0, "", "",
                "", java.util.Map.of(), deer.client.core.Environment.DEV, "", false, true, false);
        Platform.runLater(() -> ConnectionDialog.show(app, empty));
        Stage window = awaitWindow(title);
        DialogPane pane = fx(() -> (DialogPane) window.getScene().getRoot());
        ProvaFile.sleep(0.5);
        Rectangle2D screen = Screen.getPrimary().getVisualBounds();
        prova.check(fx(() -> bottom(pane)) <= screen.getMaxY(), what + ": OK fuori già all'apertura");
        fx(() -> {
            if (tall) {
                window.setY(screen.getMinY());
                window.setHeight(screen.getHeight());
            } else {
                window.setY(screen.getMaxY() - window.getHeight());
            }
            return null;
        });
        ProvaFile.sleep(0.3);
        fx(() -> {
            pane.lookupAll(".button").stream().map(Button.class::cast)
                    .filter(b -> I18n.t("conn.test").equals(b.getText())).findFirst().orElseThrow().fire();
            return null;
        });
        TextArea result = fx(() -> pane.lookupAll(".text-area").stream().map(TextArea.class::cast)
                .filter(a -> I18n.t("conn.test").equals(a.getAccessibleText())).findFirst().orElseThrow());
        prova.check(await(() -> fx(result::isVisible)), what + ": nessun esito");
        ProvaFile.sleep(0.4);
        double bottom = fx(() -> bottom(pane));
        System.out.printf(Locale.ROOT, "SMOKE altezza-finestre %s: OK finisce a %.0f, lo schermo a %.0f%n", what,
                bottom, screen.getMaxY());
        prova.check(bottom <= screen.getMaxY(), what + ": OK finisce a " + bottom + ", lo schermo a "
                + screen.getMaxY());
        prova.check(fx(() -> window.getY()) >= screen.getMinY(), what + ": la barra del titolo esce in alto");
        prova.check(fx(() -> result.getHeight() >= result.prefHeight(-1) - 1), what + ": l'esito è tagliato");
        fx(() -> {
            ((Button) pane.lookupButton(ButtonType.CANCEL)).fire();
            return null;
        });
        prova.check(await(() -> fx(() -> !window.isShowing())), what + ": «Annulla» non chiude");
    }

    /** Il bordo basso di OK e Annulla, sullo schermo. */
    private static double bottom(DialogPane pane) {
        return pane.getButtonTypes().stream().map(pane::lookupButton).mapToDouble(b -> b.localToScreen(
                b.getBoundsInLocal()).getMaxY()).max().orElseThrow();
    }

    private void opens(String title, Runnable show) throws Exception {
        // Solo sul thread JavaFX: le altezze che la finestra ha avuto, dalla prima.
        List<Double> heights = new ArrayList<>();
        ListChangeListener<Window> watch = change -> {
            while (change.next()) {
                change.getAddedSubList().stream().filter(w -> w instanceof Stage s && title.equals(s.getTitle()))
                        .forEach(w -> w.heightProperty().addListener((o, a, height) -> heights.add(height.doubleValue())));
            }
        };
        fx(() -> {
            Window.getWindows().addListener(watch);
            return null;
        });
        Platform.runLater(show);
        Stage window = awaitWindow(title);
        DialogPane pane = fx(() -> (DialogPane) window.getScene().getRoot());
        prova.check(await(() -> fx(() -> pane.getHeight() > 0 && pane.getMinHeight() == Region.USE_COMPUTED_SIZE)),
                "«" + title + "»: comparsa, la finestra non si può più rimpicciolire");
        ProvaFile.sleep(0.3);
        fx(() -> {
            double content = pane.prefHeight(pane.getWidth());
            double lowest = heights.stream().mapToDouble(h -> h).min().orElse(0);
            prova.check(lowest >= Math.min(content, window.getHeight()) - 1 && window.getHeight() >= content - 1,
                    String.format(Locale.ROOT, "«%s» si apre bassa: %s, il contenuto è alto %.0f", title, heights, content));
            Window.getWindows().removeListener(watch);
            window.close();
            return null;
        });
        prova.check(await(() -> fx(() -> !window.isShowing())), "«" + title + "» non si chiude");
    }
}
