package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.engine.NativeCommand;
import deer.client.engine.NativeToolRunner;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/** Stato, avvio e arresto del listener con il programma installato, qui o su un altro computer via ssh. */
final class ListenerBar extends VBox {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final TextField host = new TextField();
    private final TextField name = new TextField();
    private final TextArea output = new TextArea();
    private final List<Button> buttons = new ArrayList<>();

    ListenerBar(AppContext app, ConnectionProfile profile) {
        super(4);
        this.app = app;
        this.profile = profile;
        A11y.name(host, I18n.t("network.listener.ssh"));
        host.setPromptText(I18n.t("network.listener.ssh"));
        A11y.name(name, I18n.t("network.listener.name"));
        name.setPromptText(I18n.t("network.listener.name"));
        HBox bar = new HBox(8, name, host);
        for (String verb : List.of("status", "start", "stop")) {
            String label = "network.listener." + verb;
            Button b = new Button(I18n.t(label));
            b.setOnAction(e -> run(verb));
            buttons.add(b);
            bar.getChildren().add(b);
        }
        output.setEditable(false);
        output.setPrefRowCount(6);
        A11y.name(output, I18n.t("admin.run.output"));
        getChildren().addAll(bar, output);
        // Senza il programma i comandi locali restano spenti, col motivo; con un host si usa ssh.
        Fx.on(app.inBackground(() -> NativeCommand.locate("lsnrctl", bin()).isPresent()), found -> {
            Runnable enable = () -> buttons.forEach(b -> b.setDisable(!found && host.getText().isBlank()));
            host.textProperty().addListener((o, a, b) -> enable.run());
            enable.run();
            if (!found) {
                output.setText(I18n.t("tools.backup.notFound", "lsnrctl"));
            }
        }, e -> output.setText(Fx.message(e)));
    }

    private static Path bin() {
        String home = System.getenv("ORACLE_HOME");
        return home == null ? null : Path.of(home, "bin");
    }

    private void run(String verb) {
        String target = host.getText().strip();
        String listener = name.getText().strip();
        // Niente che ssh o la shell lontana possano leggere come opzione o comando.
        if (!target.matches("([A-Za-z0-9_.][A-Za-z0-9_.-]*@)?[A-Za-z0-9_.:][A-Za-z0-9_.:-]*|")
                || !listener.matches("[A-Za-z0-9_]*")) {
            output.setText(I18n.t("network.listener.badName"));
            return;
        }
        List<String> command = new ArrayList<>(target.isEmpty() ? List.of("lsnrctl")
                : List.of("ssh", "-o", "BatchMode=yes", target, "lsnrctl"));
        command.add(verb);
        if (!listener.isEmpty()) {
            command.add(listener);
        }
        String shown = String.join(" ", command);
        boolean changes = !verb.equals("status");
        String question = "network.listener." + verb;
        if (changes && (deer.client.app.readonly.ReadOnlyNotice.blocked("admin")
                || !Fx.confirm(I18n.t(question),
                        deer.client.app.objects.SqlActionDialog.confirmRun(app, profile) + "\n\n" + shown))) {
            return;
        }
        output.setText(shown + "\n");
        buttons.forEach(b -> b.setDisable(true));
        var done = app.inBackground(() -> {
            Path exe = NativeCommand.locate(command.getFirst(), target.isEmpty() ? bin() : null)
                    .orElseThrow(() -> new UncheckedIOException(new IOException(
                            I18n.t("tools.backup.notFound", command.getFirst()))));
            command.set(0, exe.toString());
            return command;
        }).thenCompose(c -> new NativeToolRunner().start(c, "", line -> Fx.later(() -> output.appendText(line + "\n"))));
        Fx.on(done, code -> buttons.forEach(b -> b.setDisable(false)), e -> {
            buttons.forEach(b -> b.setDisable(false));
            output.appendText(Fx.message(e));
        });
    }
}
