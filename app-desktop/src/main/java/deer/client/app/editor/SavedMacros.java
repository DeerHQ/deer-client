package deer.client.app.editor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

/** Le macro salvate con nome e scorciatoia, in {@code macro.txt}: una riga per macro. */
final class SavedMacros {
    /** @param shortcut la combinazione scritta come per JavaFX, o vuota */
    record Macro(String name, String shortcut, List<KeyEvent> keys) {
        @Override
        public String toString() {
            return shortcut.isEmpty() ? name : name + "  (" + shortcut + ")";
        }
    }

    private final Path file;

    SavedMacros(Path config) {
        this.file = config.resolve("macro.txt");
    }

    /** Legge il disco: fuori dal thread dell'interfaccia. */
    Map<String, Macro> read() {
        Map<String, Macro> out = new LinkedHashMap<>();
        try {
            if (Files.exists(file)) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    String[] parts = line.split("\t");
                    if (parts.length > 2) {
                        List<KeyEvent> keys = new ArrayList<>();
                        for (int i = 2; i < parts.length; i++) {
                            keys.add(decode(parts[i]));
                        }
                        out.put(plain(parts[0]), new Macro(plain(parts[0]), plain(parts[1]), keys));
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (RuntimeException e) {
            // Una riga rovinata non deve fermare l'editor: si tiene ciò che si è letto.
            org.slf4j.LoggerFactory.getLogger(SavedMacros.class).warn("macro.txt: {}", e.getMessage());
        }
        return out;
    }

    void write(List<Macro> macros) {
        StringBuilder out = new StringBuilder();
        for (Macro m : macros) {
            out.append(coded(m.name())).append('\t').append(coded(m.shortcut()));
            m.keys().forEach(k -> out.append('\t').append(encode(k)));
            out.append('\n');
        }
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, out, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String coded(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String plain(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    static String encode(KeyEvent e) {
        String flags = (e.isShiftDown() ? "s" : "") + (e.isControlDown() ? "c" : "") + (e.isAltDown() ? "a" : "")
                + (e.isMetaDown() ? "m" : "");
        return (e.getEventType() == KeyEvent.KEY_TYPED ? "T" : "P") + "," + flags + "," + e.getCode().name() + ","
                + coded(e.getCharacter()) + "," + coded(e.getText());
    }

    static KeyEvent decode(String s) {
        String[] p = s.split(",", -1);
        boolean typed = p[0].equals("T");
        return new KeyEvent(typed ? KeyEvent.KEY_TYPED : KeyEvent.KEY_PRESSED, plain(p[3]), plain(p[4]),
                KeyCode.valueOf(p[2]), p[1].contains("s"), p[1].contains("c"), p[1].contains("a"),
                p[1].contains("m"));
    }
}
