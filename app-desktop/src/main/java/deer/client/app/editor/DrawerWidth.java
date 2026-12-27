package deer.client.app.editor;

import deer.client.app.save.WriteBehind;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * La larghezza del cassetto dei risultati, e se un clic su un BLOB o un CLOB lo
 * apre, in {@code results-drawer.properties} nella cartella della configurazione. Il file si legge e si scrive fuori dal
 * thread JavaFX; tutti i metodi d'istanza si chiamano su quel thread.
 */
public final class DrawerWidth {
    static final double DEFAULT = 380;
    static final double MIN = 220;
    static final String FILE = "results-drawer.properties";

    /** Ciò che si scrive: un tipo suo, così {@link WriteBehind} lo riconosce. */
    private record Width(long pixels, boolean clickPreview) {}

    private static DrawerWidth current = new DrawerWidth();

    private final Path file;
    private final WriteBehind writes;
    private final CompletableFuture<Void> loading;
    private volatile double width = DEFAULT;
    private boolean chosen;
    private boolean clickPreview = true;
    private boolean clickPreviewChosen;

    /** Senza file: vale la larghezza predefinita e non si salva niente. */
    private DrawerWidth() {
        file = null;
        writes = null;
        loading = CompletableFuture.completedFuture(null);
    }

    DrawerWidth(Path file, WriteBehind writes, Executor background) {
        this.file = file;
        this.writes = writes;
        this.loading = CompletableFuture.runAsync(this::read, background);
    }

    /** Comincia a leggere la larghezza ricordata, una volta per cartella della configurazione. */
    public static synchronized void init(Path configDirectory, WriteBehind writes, Executor background) {
        Path file = configDirectory.resolve(FILE);
        if (!file.equals(current.file) || writes != current.writes) {
            current = new DrawerWidth(file, writes, background);
        }
    }

    static synchronized DrawerWidth current() {
        return current;
    }

    /** Finisce quando il file è letto. */
    CompletableFuture<Void> loading() {
        return loading;
    }

    /** La larghezza da usare, in pixel: quella scelta, o letta, o quella predefinita. */
    synchronized double get() {
        return width;
    }

    /** L'utente ha scelto: una lettura che arriva dopo non la sostituisce. */
    synchronized void choose(double pixels) {
        chosen = true;
        width = pixels;
    }

    /** Vero se un clic su un BLOB o un CLOB apre il pannello «Valore». */
    synchronized boolean clickPreview() {
        return clickPreview;
    }

    /** L'utente ha scelto se un clic apre il pannello: vale anche se il file si legge dopo. */
    synchronized void chooseClickPreview(boolean on) {
        clickPreviewChosen = true;
        clickPreview = on;
    }

    /** Scrive la larghezza e la scelta del clic fuori dal thread che chiede. */
    CompletableFuture<?> save() {
        if (file == null) {
            return CompletableFuture.completedFuture(null);
        }
        Path target = file;
        return writes.save(target, new Width(Math.round(get()), clickPreview()), w -> {
            Properties p = new Properties();
            p.setProperty("width", String.valueOf(w.pixels()));
            p.setProperty("clickPreview", String.valueOf(w.clickPreview()));
            Files.createDirectories(target.getParent());
            try (OutputStream out = Files.newOutputStream(target)) {
                p.store(out, "Deer Client: larghezza del cassetto dei risultati");
            }
            return true;
        });
    }

    private void read() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
            synchronized (this) {
                if (!clickPreviewChosen) {
                    clickPreview = !"false".equals(p.getProperty("clickPreview"));
                }
            }
            double read = Math.max(MIN, Double.parseDouble(p.getProperty("width", "" + DEFAULT)));
            synchronized (this) {
                if (!chosen) {
                    width = read;
                }
            }
        } catch (IOException | RuntimeException e) {
            // Solo una preferenza dell'aspetto: un file illeggibile vale la larghezza predefinita.
        }
    }
}
