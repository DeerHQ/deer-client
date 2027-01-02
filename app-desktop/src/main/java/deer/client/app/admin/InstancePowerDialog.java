package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DatabaseException;
import deer.client.db.admin.InstancePower;
import deer.client.engine.ConnectionFactory;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;

/**
 * Avvio e arresto dell'istanza, con una conferma che chiede il nome della connessione. Dopo
 * l'arresto la sessione dell'applicazione si chiude e non si ricollega da sola.
 */
final class InstancePowerDialog {
    private InstancePowerDialog() {}

    static void startup(AppContext app, ConnectionProfile profile, InstancePower power) {
        String title = I18n.t("power.startup", profile.name());
        ask(title, profile, String.join("\n", power.startupSteps()), false, (password, mode) -> {
            CompletableFuture<Void> done = CompletableFuture.runAsync(() -> {
                try (var bare = app.connectionFactory().openBare(profile, password, power.preliminaryProperties())) {
                    power.startup(bare.connection());
                } catch (SQLException | DatabaseException e) {
                    throw new CompletionException(e);
                }
                try (var bare = app.connectionFactory().openBare(profile, password, Map.of())) {
                    power.open(bare.connection());
                } catch (SQLException | DatabaseException e) {
                    throw new CompletionException(e);
                } finally {
                    password.close();
                }
            }, app.background());
            Fx.on(done, v -> Fx.info(title, I18n.t("power.started")), e -> Fx.error(title, e));
        });
    }

    /** Prima legge chi sarà interrotto, poi chiede conferma. */
    static void shutdown(AppContext app, ConnectionProfile profile, InstancePower power) {
        String title = I18n.t("power.shutdown", profile.name());
        CompletableFuture<String> affected = app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(c -> lines(c, power.affectedSql()));
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }).thenApply(lines -> lines.isEmpty() ? I18n.t("power.nobody") : I18n.t("power.affected", lines.size())
                + "\n" + String.join("\n", lines));
        Fx.on(affected, who -> ask(title, profile, who + "\n\n" + String.join("\n",
                power.shutdownSteps(InstancePower.Mode.IMMEDIATE)), true, (password, mode) -> {
            app.sessions().disconnect(profile.id().toString());
            CompletableFuture<Void> done = CompletableFuture.runAsync(() -> {
                try (var bare = app.connectionFactory().openBare(profile, password, Map.of())) {
                    power.shutdown(bare.connection(), mode);
                } catch (SQLException | DatabaseException e) {
                    throw new CompletionException(e);
                } finally {
                    password.close();
                }
            }, app.background());
            Fx.on(done, v -> Fx.info(title, I18n.t("power.stopped")), e -> Fx.error(title, e));
        }), e -> Fx.error(title, e));
    }

    private interface Go {
        void go(Secret password, InstancePower.Mode mode);
    }

    private static void ask(String title, ConnectionProfile profile, String text, boolean modes, Go go) {
        TextArea summary = A11y.name(new TextArea(text), title);
        summary.setEditable(false);
        summary.setPrefRowCount(12);
        summary.getStyleClass().add("mono");
        ComboBox<InstancePower.Mode> mode = A11y.name(new ComboBox<>(), I18n.t("power.mode"));
        mode.getItems().setAll(InstancePower.Mode.values());
        mode.setValue(InstancePower.Mode.IMMEDIATE);
        mode.setVisible(modes);
        mode.setManaged(modes);
        PasswordField password = A11y.name(new PasswordField(), I18n.t("power.password"));
        password.setPromptText(I18n.t("power.password"));
        String confirm = I18n.t("power.typeName", profile.name());
        TextField name = A11y.name(new TextField(), confirm);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(title);
        dialog.setHeaderText(I18n.t("power.warning"));
        if (Fx.owner() != null) {
            dialog.initOwner(Fx.owner());
        }
        dialog.getDialogPane().setContent(new VBox(8, summary, mode, password, new Label(confirm), name));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        var ok = dialog.getDialogPane().lookupButton(ButtonType.OK);
        ok.setDisable(true);
        name.textProperty().addListener((o, a, typed) -> ok.setDisable(!profile.name().equals(typed)));
        dialog.showAndWait().filter(b -> b == ButtonType.OK).ifPresent(b -> {
            char[] typed = password.getText().toCharArray();
            password.clear();
            Secret secret = Secret.of(typed);
            java.util.Arrays.fill(typed, '\0');
            go.go(secret, mode.getValue());
        });
    }

    private static List<String> lines(Connection c, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                List<String> cells = new ArrayList<>();
                for (int i = 1; i <= n; i++) {
                    String value = rs.getString(i);
                    cells.add(value == null ? "" : value);
                }
                out.add(String.join(" · ", cells));
            }
        }
        return out;
    }
}
