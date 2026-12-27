package deer.client.app.ui;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import javafx.collections.ListChangeListener;
import javafx.scene.image.Image;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * L'icona dell'applicazione per le finestre, nelle misure che i sistemi
 * scelgono (barra del titolo, barra delle applicazioni, Alt+Tab). Le immagini
 * vengono da {@code app-desktop/src/packaging/icons/icon.svg}, rigenerate con
 * {@code scripts/make-icons.sh}.
 */
public final class AppIcons {
    static final int[] SIZES = {16, 32, 64, 128, 256};

    private AppIcons() {
    }

    /** Le icone in tutte le misure; vuoto se le risorse mancano. */
    public static List<Image> all() {
        List<Image> icons = new ArrayList<>();
        for (int size : SIZES) {
            try (InputStream in = AppIcons.class.getResourceAsStream(resource(size))) {
                if (in != null) {
                    icons.add(new Image(in));
                }
            } catch (java.io.IOException e) {
                // Un'icona che non si legge si salta: la finestra resta usabile.
            }
        }
        return icons;
    }

    private static List<Image> cached;

    /**
     * Da qui in poi ogni finestra dell'app senza icona prende quella di
     * Deer Client: le finestre secondarie, quelle di {@code Dialog} e {@code Alert}.
     * Senza, Windows mostra l'icona generica (o quella di Java se l'app parte
     * da {@code java.exe}). Va chiamato sul thread dell'interfaccia.
     */
    public static void install() {
        if (cached != null) {
            return;
        }
        cached = List.copyOf(all());
        for (Window w : List.copyOf(Window.getWindows())) {
            apply(w);
        }
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) {
                for (Window w : change.getAddedSubList()) {
                    apply(w);
                }
            }
        });
    }

    private static void apply(Window window) {
        if (window instanceof Stage stage && stage.getIcons().isEmpty() && !cached.isEmpty()) {
            stage.getIcons().setAll(cached);
        }
    }

    static String resource(int size) {
        return "/deer/client/app/icons/icon-" + size + ".png";
    }
}
