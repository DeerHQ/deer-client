package deer.client.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;

/**
 * Su Windows l'associazione si fa solo se l'utente la chiede: Deer Client compare in «Apri con» per l'utente
 * corrente, e il programma predefinito resta quello di prima finché non lo cambia lui.
 */
final class WindowsAssociations {
    private static final List<String> EXTENSIONS = List.of("sql", "deernb", "sqlplan", "dcplan");

    private WindowsAssociations() {}

    /** Solo dal pacchetto installato, che sa dov'è il suo programma. */
    static boolean available() {
        return System.getProperty("os.name", "").startsWith("Windows")
                && System.getProperty("jpackage.app-path") != null;
    }

    static void ask() {
        ButtonType add = new ButtonType(I18n.t("assoc.add"), ButtonBar.ButtonData.OK_DONE);
        ButtonType remove = new ButtonType(I18n.t("assoc.remove"), ButtonBar.ButtonData.OTHER);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, I18n.t("assoc.explain"), add, remove,
                ButtonType.CANCEL);
        alert.setHeaderText(I18n.t("menu.associate"));
        ButtonType chosen = alert.showAndWait().orElse(ButtonType.CANCEL);
        if (chosen == ButtonType.CANCEL) {
            return;
        }
        String text = registry(System.getProperty("jpackage.app-path"), chosen == add);
        Thread.startVirtualThread(() -> {
            try {
                apply(text);
                javafx.application.Platform.runLater(() -> Fx.info(I18n.t("menu.associate"), I18n.t("assoc.done")));
            } catch (IOException e) {
                javafx.application.Platform.runLater(() -> Fx.error(I18n.t("menu.associate"), e));
            }
        });
    }

    /** Il file per {@code reg import}: niente virgolette da far passare negli argomenti di un processo. */
    static String registry(String program, boolean add) {
        StringBuilder out = new StringBuilder("Windows Registry Editor Version 5.00\r\n");
        String escaped = program.replace("\\", "\\\\").replace("\"", "\\\"");
        for (String extension : EXTENSIONS) {
            String type = "DeerClient." + extension;
            String classes = "HKEY_CURRENT_USER\\Software\\Classes\\";
            out.append("\r\n[").append(classes).append('.').append(extension).append("\\OpenWithProgids]\r\n")
                    .append('"').append(type).append("\"=").append(add ? "\"\"" : "-").append("\r\n");
            out.append("\r\n[").append(add ? "" : "-").append(classes).append(type).append("]\r\n");
            if (add) {
                out.append("\r\n[").append(classes).append(type).append("\\shell\\open\\command]\r\n")
                        .append("@=\"\\\"").append(escaped).append("\\\" \\\"%1\\\"\"\r\n");
            }
        }
        return out.toString();
    }

    private static void apply(String registry) throws IOException {
        Path file = Files.createTempFile("deer-client", ".reg");
        try {
            Files.writeString(file, "\uFEFF" + registry, StandardCharsets.UTF_16LE);
            String reg = Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"), "System32", "reg.exe")
                    .toString();
            Process process = new ProcessBuilder(reg, "import", file.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(30, TimeUnit.SECONDS) || process.exitValue() != 0) {
                process.destroy();
                throw new IOException(I18n.t("assoc.failed"));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(I18n.t("assoc.failed"), e);
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
