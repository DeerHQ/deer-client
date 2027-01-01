package deer.client.app.admin;

import deer.client.app.ExplanationTexts;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.RoleFeatures;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.RoleOption;
import deer.client.db.admin.RoleSpec;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.beans.Observable;
import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Crea, modifica e toglie utenti e ruoli. Il modulo chiede ciò che il
 * dialetto dichiara in {@link RoleFeatures}: password (in un campo
 * mascherato, con la conferma), scadenza, limite di connessioni, host,
 * opzioni e ruoli di cui è membro. L'anteprima mostra la password come
 * {@link AdminStatement#MASK}; il testo vero si calcola solo per eseguirlo,
 * e dopo un'esecuzione riuscita i campi della password si svuotano.
 */
public final class RoleEditor {
    private RoleEditor() {}

    /** Il dialetto del profilo. */
    static Optional<DatabasePlugin> plugin(AppContext app, ConnectionProfile profile) {
        return app.plugins().byId(profile.driverId());
    }

    /** Gli utenti e i ruoli, letti sulla connessione dei metadati. */
    static CompletableFuture<List<RoleInfo>> roles(AppContext app, ConnectionProfile profile) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                AdminDialect admin = s.plugin().admin();
                return s.metadata().read(admin::roles);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    /**
     * I ruoli forniti dal motore. Senza il permesso di leggerli la lista è vuota: il modulo mostra
     * comunque quelli che l'utente ha già.
     */
    private static CompletableFuture<List<String>> builtInRoles(AppContext app, ConnectionProfile profile) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(s.plugin().admin()::builtInRoles);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }).exceptionally(e -> List.of());
    }

    /**
     * Apre l'editor.
     *
     * @param displayName l'utente o il ruolo da modificare ({@link RoleInfo#displayName()}),
     *     o {@code null} per uno nuovo
     * @param done chiamato dopo un'esecuzione riuscita
     */
    public static void edit(AppContext app, ConnectionProfile profile, String displayName,
            Consumer<String> openInEditor, Runnable done) {
        String title = displayName == null ? I18n.t("admin.role.newTitle") : I18n.t("admin.role.editTitle",
                displayName);
        Fx.on(roles(app, profile), all -> {
            RoleInfo current = displayName == null ? null : all.stream()
                    .filter(r -> r.displayName().equals(displayName)).findFirst().orElse(null);
            if (displayName != null && current == null) {
                Fx.error(title, I18n.t("admin.role.notFound", displayName));
                return;
            }
            Fx.on(builtInRoles(app, profile), builtIn -> open(app, profile, current, all, builtIn, openInEditor, done),
                    e -> Fx.error(title, e));
        }, e -> Fx.error(title, e));
    }

    /** Toglie un utente o un ruolo, dopo l'anteprima. */
    public static void drop(AppContext app, ConnectionProfile profile, String displayName,
            Consumer<String> openInEditor, Runnable done) {
        String title = I18n.t("admin.role.dropTitle", displayName);
        Fx.on(roles(app, profile), all -> {
            RoleInfo role = all.stream().filter(r -> r.displayName().equals(displayName)).findFirst().orElse(null);
            if (role == null) {
                Fx.error(title, I18n.t("admin.role.notFound", displayName));
                return;
            }
            AdminDialect admin = plugin(app, profile).orElseThrow().admin();
            AdminRunDialog.show(app, profile, new AdminRunDialog.Request(title, I18n.t("admin.role.dropHeader"), null,
                    () -> admin.dropRole(role), List.of()), openInEditor, done);
        }, e -> Fx.error(title, e));
    }

    /** Il modulo, già con i ruoli letti. */
    static AdminRunDialog open(AppContext app, ConnectionProfile profile, RoleInfo current, List<RoleInfo> all,
            List<String> builtIn, Consumer<String> openInEditor, Runnable done) {
        AdminDialect admin = plugin(app, profile).orElseThrow().admin();
        RoleFeatures features = admin.roleFeatures();
        Form form = new Form(admin, features, current, all, builtIn);
        String title = current == null ? I18n.t("admin.role.newTitle") : I18n.t("admin.role.editTitle",
                current.displayName());
        AdminRunDialog[] dialog = new AdminRunDialog[1];
        dialog[0] = AdminRunDialog.show(app, profile, new AdminRunDialog.Request(title,
                I18n.t("admin.role.header", profile.name()), form.node(), form::statements, form.dependencies()),
                openInEditor, () -> {
                    form.clearPasswords();
                    if (done != null) {
                        done.run();
                    }
                });
        return dialog[0];
    }

    /**
     * Il limite di connessioni scritto nel campo.
     *
     * @return -1 per nessun limite: il campo vuoto, o -1 scritto a mano
     * @throws IllegalArgumentException se non è un intero o è sotto -1
     */
    static int connectionLimit(String text) {
        if (text == null || text.isBlank()) {
            return -1;
        }
        try {
            int max = Integer.parseInt(text.strip());
            if (max >= -1) {
                return max;
            }
        } catch (NumberFormatException e) {
            // Lo stesso messaggio di un numero fuori dai limiti.
        }
        throw new IllegalArgumentException(I18n.t("admin.role.badLimit"));
    }

    /**
     * Le appartenenze volute: le caselle spuntate più quelle attuali senza casella, perché un ruolo
     * che la finestra non mostra non si tocca.
     */
    static List<String> memberships(List<String> current, List<String> shown, List<String> ticked) {
        List<String> out = new ArrayList<>(ticked);
        current.stream().filter(r -> !shown.contains(r)).forEach(out::add);
        return out;
    }

    /** I campi del modulo. Pacchetto, per le prove. */
    static final class Form {
        private final AdminDialect admin;
        private final RoleFeatures features;
        private final RoleInfo current;
        final TextField name = new TextField();
        final TextField host = new TextField("%");
        final RadioButton user = new RadioButton(I18n.t("admin.role.user"));
        final RadioButton role = new RadioButton(I18n.t("admin.role.role"));
        final PasswordField password = new PasswordField();
        final PasswordField confirm = new PasswordField();
        final TextField validUntil = new TextField();
        final TextField limit = new TextField();
        final List<CheckBox> options = new ArrayList<>();
        final List<CheckBox> members = new ArrayList<>();
        private final VBox node = new VBox(10);

        Form(AdminDialect admin, RoleFeatures features, RoleInfo current, List<RoleInfo> all,
                List<String> builtIn) {
            this.admin = admin;
            this.features = features;
            this.current = current;
            ToggleGroup kind = new ToggleGroup();
            user.setToggleGroup(kind);
            role.setToggleGroup(kind);
            user.setSelected(current == null || current.canLogin());
            role.setSelected(current != null && !current.canLogin());
            GridPane grid = new GridPane();
            grid.setHgap(8);
            grid.setVgap(6);
            int row = 0;
            name.setPromptText(I18n.t("objects.name"));
            name.setText(current == null ? "" : current.name());
            grid.addRow(row++, new Label(I18n.t("objects.name")), name);
            GridPane.setHgrow(name, Priority.ALWAYS);
            if (current == null && features.rolesWithoutLogin()) {
                grid.addRow(row++, new Label(I18n.t("admin.role.kind")), new HBox(12, user, role));
            }
            if (features.host()) {
                host.setText(current == null || current.host().isEmpty() ? "%" : current.host());
                grid.addRow(row++, new Label(I18n.t("admin.role.host")), host);
                host.disableProperty().bind(role.selectedProperty());
            }
            if (features.password()) {
                password.setPromptText(current == null ? "" : I18n.t("admin.role.passwordUnchanged"));
                confirm.setPromptText(I18n.t("admin.role.passwordConfirm"));
                grid.addRow(row++, new Label(I18n.t("admin.role.password")), password);
                grid.addRow(row++, new Label(I18n.t("admin.role.passwordConfirm")), confirm);
                password.disableProperty().bind(role.selectedProperty());
                confirm.disableProperty().bind(role.selectedProperty());
            }
            if (features.validUntil()) {
                validUntil.setPromptText(I18n.t("admin.role.validUntilHint"));
                validUntil.setText(current == null ? "" : current.validUntil());
                grid.addRow(row++, new Label(I18n.t("admin.role.validUntil")), validUntil);
            }
            if (features.connectionLimit()) {
                limit.setPromptText(I18n.t("admin.role.limitHint"));
                limit.setText(current == null || current.connectionLimit() < 0 ? ""
                        : String.valueOf(current.connectionLimit()));
                grid.addRow(row++, new Label(I18n.t("admin.role.limit")), limit);
            }
            node.getChildren().add(grid);
            if (!admin.roleOptions().isEmpty()) {
                FlowPane flow = new FlowPane(12, 6);
                for (RoleOption o : admin.roleOptions()) {
                    CheckBox box = new CheckBox(ExplanationTexts.text(o.label()));
                    box.setUserData(o.key());
                    box.setTooltip(new Tooltip(o.key() + " — "
                            + ExplanationTexts.text(o.description())));
                    box.setSelected(current == null ? o.defaultOn() : current.options().contains(o.key()));
                    options.add(box);
                    flow.getChildren().add(box);
                }
                node.getChildren().addAll(title(I18n.t("admin.role.options")), flow);
            }
            if (features.membership()) {
                VBox list = new VBox(4);
                Set<String> own = new LinkedHashSet<>();
                for (RoleInfo r : all) {
                    if (!r.canLogin()) {
                        own.add(r.displayName());
                    }
                }
                // Ogni appartenenza di adesso ha la sua casella: una che non si vede risulterebbe tolta.
                Set<String> others = new LinkedHashSet<>(builtIn);
                if (current != null) {
                    others.addAll(current.memberOf());
                    own.remove(current.displayName());
                    others.remove(current.displayName());
                }
                others.removeAll(own);
                own.forEach(r -> list.getChildren().add(member(r)));
                if (!others.isEmpty()) {
                    Label engine = new Label(I18n.t("admin.role.builtIn"));
                    engine.getStyleClass().add("muted");
                    list.getChildren().add(engine);
                    others.forEach(r -> {
                        CheckBox box = member(r);
                        if (admin.powerful(r)) {
                            box.setText("⚠ " + r);
                        }
                        list.getChildren().add(box);
                    });
                }
                if (members.isEmpty()) {
                    list.getChildren().add(new Label(I18n.t("admin.role.noRoles")));
                }
                ScrollPane scroll = new ScrollPane(list);
                scroll.setFitToWidth(true);
                scroll.setPrefViewportHeight(Math.min(110, 24 * Math.max(1, list.getChildren().size())));
                node.getChildren().addAll(title(I18n.t("admin.role.memberOf")), scroll);
            }
            if (!features.note().message().isEmpty()) {
                Label note = new Label(ExplanationTexts.text(features.note()));
                note.setWrapText(true);
                note.getStyleClass().add("muted");
                node.getChildren().add(note);
            }
        }

        private CheckBox member(String role) {
            CheckBox box = new CheckBox(role);
            box.setUserData(role);
            // Un nome come aa_ruolo si mostra com'è: il trattino basso non è una scorciatoia.
            box.setMnemonicParsing(false);
            box.setSelected(current != null && current.memberOf().contains(role));
            members.add(box);
            return box;
        }

        private static Label title(String text) {
            Label l = new Label(text);
            l.getStyleClass().add("object-form-title");
            return l;
        }

        Node node() {
            return node;
        }

        List<Observable> dependencies() {
            List<Observable> out = new ArrayList<>(List.of(name.textProperty(), host.textProperty(),
                    user.selectedProperty(), password.textProperty(), confirm.textProperty(),
                    validUntil.textProperty(), limit.textProperty()));
            options.forEach(b -> out.add(b.selectedProperty()));
            members.forEach(b -> out.add(b.selectedProperty()));
            return out;
        }

        /** Le istruzioni del modulo: la password diventa un segreto solo per il tempo di scriverle. */
        List<AdminStatement> statements() {
            String pw = password.getText() == null ? "" : password.getText();
            if (!pw.equals(confirm.getText() == null ? "" : confirm.getText())) {
                throw new IllegalArgumentException(I18n.t("admin.role.passwordMismatch"));
            }
            if (!RoleSpec.validDate(validUntil.getText())) {
                throw new IllegalArgumentException(I18n.t("admin.role.badDate"));
            }
            int max = connectionLimit(limit.getText());
            Set<String> on = new LinkedHashSet<>();
            options.stream().filter(CheckBox::isSelected).forEach(b -> on.add((String) b.getUserData()));
            List<String> memberOf = memberships(current == null ? List.of() : current.memberOf(),
                    members.stream().map(b -> (String) b.getUserData()).toList(),
                    members.stream().filter(CheckBox::isSelected).map(b -> (String) b.getUserData()).toList());
            boolean login = current != null ? current.canLogin() : user.isSelected();
            if (name.getText() == null || name.getText().isBlank()) {
                return List.of();
            }
            try (Secret secret = login && !pw.isEmpty() ? Secret.of(pw) : null) {
                RoleSpec spec = new RoleSpec(name.getText(), login ? host.getText() : "", login, on,
                        validUntil.getText(), max, memberOf, secret);
                return current == null ? admin.createRole(spec) : admin.alterRole(current, spec);
            }
        }

        void clearPasswords() {
            password.clear();
            confirm.clear();
        }
    }
}
