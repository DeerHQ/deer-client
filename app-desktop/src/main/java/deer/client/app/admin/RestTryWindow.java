package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.tools.AdminGuard;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.CompletionException;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** La prova di un indirizzo REST: metodo, parametri e risposta. Parte solo col pulsante. */
final class RestTryWindow {
    private static final int MAX_BODY = 1_000_000;

    private RestTryWindow() {}

    /** @param target il metodo, uno spazio e l'indirizzo relativo del gestore */
    static void show(AppContext app, ConnectionProfile profile, String target) {
        int space = target.indexOf(' ');
        ComboBox<String> method = new ComboBox<>();
        method.getItems().setAll("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE");
        method.setValue(target.substring(0, space).toUpperCase(Locale.ROOT));
        TextField url = new TextField("https://" + profile.host() + "/ords/" + target.substring(space + 1));
        TextArea params = area(3);
        TextArea body = area(4);
        TextField user = new TextField();
        PasswordField password = new PasswordField();
        CheckBox keep = new CheckBox(I18n.t("rest.keep"));
        String key = "rest:" + profile.id();
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        row(form, 0, "rest.method", method);
        row(form, 1, "rest.url", url);
        row(form, 2, "rest.params", params);
        row(form, 3, "rest.body", body);
        row(form, 4, "rest.user", user);
        row(form, 5, "rest.password", password);
        form.add(keep, 1, 6);
        TextArea response = area(14);
        response.setEditable(false);
        A11y.name(response, I18n.t("rest.response"));
        Label status = new Label();
        status.setWrapText(true);
        Button send = new Button(I18n.t("rest.send"));
        VBox root = new VBox(8, form, send, response, status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(response, Priority.ALWAYS);
        Stage stage = AdminWindows.open(I18n.t("rest.title") + " — " + profile.name(), root, 800, 700);
        if (AdminGuard.policy().forbidRestCalls()) {
            send.setDisable(true);
            status.setText(I18n.t("rest.forbidden"));
        }
        // Utente e password stanno solo nel portachiavi, insieme.
        Fx.on(app.inBackground(() -> {
            try {
                return app.credentials().secret(key).map(Secret::reveal).orElse("");
            } catch (deer.client.platform.CredentialException e) {
                throw new CompletionException(e);
            }
        }), saved -> {
            int nl = saved.indexOf('\n');
            if (nl >= 0 && user.getText().isEmpty() && password.getText().isEmpty()) {
                user.setText(saved.substring(0, nl));
                password.setText(saved.substring(nl + 1));
                keep.setSelected(true);
            }
        }, e -> status.setText(Fx.message(e)));
        send.setOnAction(e -> {
            String verb = method.getValue();
            boolean reads = verb.equals("GET") || verb.equals("HEAD");
            if (!reads && profile.readOnly()) {
                status.setText(I18n.t("rest.readOnly"));
                return;
            }
            String address = withParams(url.getText().strip(), params.getText());
            boolean secure = address.toLowerCase(Locale.ROOT).startsWith("https://");
            if (!secure && !password.getText().isEmpty()) {
                status.setText(I18n.t("rest.needsHttps"));
                return;
            }
            if (!reads) {
                Alert alert = new Alert(Alert.AlertType.CONFIRMATION, I18n.t("rest.confirm", verb, address));
                alert.initOwner(stage);
                if (alert.showAndWait().filter(ButtonType.OK::equals).isEmpty()) {
                    return;
                }
            }
            String name = user.getText();
            String secret = password.getText();
            String content = body.getText();
            boolean save = keep.isSelected();
            send.setDisable(true);
            status.setText("");
            Fx.on(app.inBackground(() -> {
                try {
                    if (save) {
                        app.credentials().rememberSecret(key, Secret.of(name + "\n" + secret), true);
                    } else {
                        app.credentials().forgetSecret(key);
                    }
                    return call(verb, address, name, secret, content);
                } catch (IOException x) {
                    throw new UncheckedIOException(x);
                } catch (InterruptedException | deer.client.platform.CredentialException x) {
                    throw new CompletionException(x);
                }
            }), answer -> {
                send.setDisable(false);
                response.setText(answer);
            }, x -> {
                send.setDisable(false);
                status.setText(Fx.message(x));
            });
        });
    }

    private static String call(String verb, String address, String user, String password, String body)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(60));
        if (!user.isEmpty()) {
            request.header("Authorization", "Basic " + Base64.getEncoder()
                    .encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8)));
        }
        if (!body.isEmpty()) {
            request.header("Content-Type", "application/json");
        }
        request.method(verb, body.isEmpty() ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()) {
            var answer = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
            StringBuilder out = new StringBuilder("HTTP " + answer.statusCode() + "\n");
            answer.headers().map().forEach((k, v) -> out.append(k).append(": ").append(String.join(", ", v))
                    .append('\n'));
            try (var in = answer.body()) {
                out.append('\n').append(new String(in.readNBytes(MAX_BODY), StandardCharsets.UTF_8));
            }
            return out.toString();
        }
    }

    /** Aggiunge le righe {@code nome=valore} all'indirizzo, codificate. */
    static String withParams(String url, String lines) {
        StringBuilder out = new StringBuilder(url);
        char join = url.indexOf('?') < 0 ? '?' : '&';
        for (String line : lines.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0) {
                out.append(join).append(URLEncoder.encode(line.substring(0, eq).strip(), StandardCharsets.UTF_8))
                        .append('=').append(URLEncoder.encode(line.substring(eq + 1), StandardCharsets.UTF_8));
                join = '&';
            }
        }
        return out.toString();
    }

    private static TextArea area(int rows) {
        TextArea a = new TextArea();
        a.setPrefRowCount(rows);
        return a;
    }

    private static void row(GridPane form, int at, String key, javafx.scene.control.Control control) {
        A11y.name(control, I18n.t(key));
        form.addRow(at, new Label(I18n.t(key)), control);
        GridPane.setHgrow(control, Priority.ALWAYS);
    }
}
