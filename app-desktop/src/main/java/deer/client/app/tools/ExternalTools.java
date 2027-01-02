package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.ui.A11y;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;

/** L'avvio di un programma dell'utente, con l'uscita in una finestra da cui si può fermarlo. */
public final class ExternalTools {
    /** Oltre, la finestra tiene solo la coda dell'uscita. */
    private static final int KEPT = 500_000;

    private ExternalTools() {}

    public static boolean allowed(AppContext app) {
        return !app.policy().forbidExternalTools();
    }

    /** Su Windows un .bat o .cmd passa da una shell, che rileggerebbe gli argomenti. */
    static boolean throughShell(String program) {
        String name = program.toLowerCase(Locale.ROOT).strip();
        return name.endsWith(".bat") || name.endsWith(".cmd");
    }

    public static void run(AppContext app, CustomCommands.Tool tool, Map<String, String> values) {
        if (!allowed(app)) {
            Fx.error(tool.name(), I18n.t("tools.forbidden"));
            return;
        }
        if (throughShell(tool.program())) {
            Fx.error(tool.name(), I18n.t("tools.noShell"));
            return;
        }
        List<String> missing = new ArrayList<>();
        List<String> command = new ArrayList<>(List.of(tool.program()));
        command.addAll(CustomCommands.expand(tool.arguments(), values, missing));
        if (!missing.isEmpty()) {
            Fx.error(tool.name(), I18n.t("tools.missing", String.join(", ", missing)));
            return;
        }
        TextArea output = new TextArea();
        output.setEditable(false);
        A11y.name(output, I18n.t("tools.output"));
        Button stop = new Button(I18n.t("tools.stop"));
        BorderPane root = new BorderPane(output);
        root.setBottom(stop);
        Stage stage = new Stage();
        stage.setTitle(tool.name());
        stage.setScene(new Scene(root, 700, 450));
        HelpContext.tag(stage, deer.client.app.help.HelpTopic.RUN);
        stage.show();
        Thread.ofVirtual().start(() -> {
            try {
                ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
                builder.environment().keySet().removeIf(k -> k.startsWith("DEER_SECRET_"));
                if (!tool.folder().isBlank()) {
                    builder.directory(new File(tool.folder()));
                }
                Process process = builder.start();
                process.getOutputStream().close();
                Platform.runLater(() -> {
                    stop.setOnAction(e -> stop(process));
                    stage.setOnHidden(e -> stop(process));
                });
                try (var in = new BufferedReader(
                        new InputStreamReader(process.getInputStream(), Charset.defaultCharset()))) {
                    char[] buffer = new char[4096];
                    for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
                        String part = new String(buffer, 0, n);
                        Platform.runLater(() -> {
                            output.appendText(part);
                            if (output.getLength() > KEPT) {
                                output.deleteText(0, output.getLength() - KEPT);
                            }
                        });
                    }
                }
                int code = process.waitFor();
                Platform.runLater(() -> {
                    output.appendText("\n" + I18n.t("tools.finished", code));
                    stop.setDisable(true);
                });
            } catch (IOException e) {
                Platform.runLater(() -> output.appendText(Fx.message(e)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private static void stop(Process process) {
        process.descendants().forEach(ProcessHandle::destroy);
        process.destroy();
    }

    /** Apre il terminale del sistema in quella cartella: la cartella non entra in nessuna riga di comando. */
    public static void terminal(AppContext app, Path folder) {
        if (!allowed(app)) {
            Fx.error(I18n.t("tools.terminal"), I18n.t("tools.forbidden"));
            return;
        }
        Thread.ofVirtual().start(() -> {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            List<List<String>> candidates = os.startsWith("mac")
                    ? List.of(List.of("/usr/bin/open", "-a", "Terminal", "."))
                    : os.startsWith("windows")
                            ? List.of(List.of("wt.exe", "-d", "."),
                                    List.of("cmd.exe", "/c", "start", "cmd.exe"))
                            : List.of(List.of("x-terminal-emulator"), List.of("gnome-terminal"), List.of("konsole"),
                                    List.of("xterm"));
            IOException failed = new IOException(I18n.t("tools.noTerminal"));
            if (Files.isDirectory(folder)) {
                for (List<String> command : candidates) {
                    try {
                        new ProcessBuilder(command).directory(folder.toFile()).start();
                        return;
                    } catch (IOException e) {
                        failed.addSuppressed(e);
                    }
                }
            }
            Platform.runLater(() -> Fx.error(I18n.t("tools.terminal"), failed));
        });
    }
}
