package deer.client.app.editor;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import javafx.scene.layout.Region;
import org.slf4j.LoggerFactory;

/**
 * Il colore che l'utente dà a una connessione. Sta accanto al segno dell'ambiente, con una forma diversa,
 * e non lo sostituisce. I colori sono variabili del tema, leggibili in chiaro e in scuro.
 */
public final class ConnectionColors {
    static final List<String> CHOICES = List.of("red", "orange", "green", "cyan", "blue", "purple");

    private final Path file;
    private final Properties colors = new Properties();
    private final CompletableFuture<Void> loaded;
    private static ConnectionColors shared;

    private ConnectionColors(Path file) {
        this.file = file;
        loaded = CompletableFuture.runAsync(() -> {
            if (Files.isRegularFile(file)) {
                try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    synchronized (colors) {
                        colors.load(in);
                    }
                } catch (IOException e) {
                    LoggerFactory.getLogger(ConnectionColors.class).warn("Colori delle connessioni non letti");
                }
            }
        }, Thread::startVirtualThread);
    }

    static synchronized ConnectionColors of(Path configDirectory) {
        Path file = configDirectory.resolve("connection-colors.properties");
        if (shared == null || !shared.file.equals(file)) {
            shared = new ConnectionColors(file);
        }
        return shared;
    }

    /** Chiama {@code then}, sul thread JavaFX, con il colore scelto o una stringa vuota. */
    void read(String connectionId, java.util.function.Consumer<String> then) {
        Runnable give = () -> {
            synchronized (colors) {
                then.accept(colors.getProperty(connectionId, ""));
            }
        };
        if (loaded.isDone()) {
            give.run();
        } else {
            loaded.thenRun(() -> javafx.application.Platform.runLater(give));
        }
    }

    void set(String connectionId, String color) {
        loaded.thenRunAsync(() -> {
            Properties copy = new Properties();
            synchronized (colors) {
                if (color.isEmpty()) {
                    colors.remove(connectionId);
                } else {
                    colors.setProperty(connectionId, color);
                }
                copy.putAll(Map.copyOf(colors));
            }
            try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                copy.store(out, null);
            } catch (IOException e) {
                LoggerFactory.getLogger(ConnectionColors.class).warn("Colori delle connessioni non salvati");
            }
        }, Thread::startVirtualThread).thenRun(() -> { });
    }

    static Region swatch(String color) {
        Region square = new Region();
        square.getStyleClass().add("connection-color");
        square.setMinSize(9, 9);
        square.setMaxSize(9, 9);
        square.setStyle("-fx-background-color: -dc-" + color + ";");
        return square;
    }
}
