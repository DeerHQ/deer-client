package deer.client.app.ai.mcp;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import java.util.ArrayList;
import java.util.List;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * La pagina «Server MCP» delle preferenze: acceso o spento (spento
 * all'inizio), la porta su 127.0.0.1, il token (si copia o si rigenera, non
 * si mostra), i comandi per registrarlo in Claude Code e le connessioni con
 * «consenti sempre». Si salva con l'OK delle preferenze, che riavvia il
 * server.
 */
public final class McpPreferencesPage {
    private final AppContext app;
    private final CheckBox enabled = new CheckBox(I18n.t("mcp.prefs.enabled"));
    private final Spinner<Integer> port = A11y.name(new Spinner<>(0, 65535, McpSettings.DEFAULT_PORT),
            I18n.t("mcp.prefs.port"));
    private final Label state = new Label();
    private final VBox always = new VBox(4);
    private final List<CheckBox> alwaysBoxes = new ArrayList<>();
    private final GridPane grid = new GridPane();
    private final ScrollPane root = new ScrollPane(grid);
    private final McpSettings initial;

    public McpPreferencesPage(AppContext app) {
        this.app = app;
        McpSettings s = McpSettings.load(app);
        initial = s;
        enabled.setSelected(s.enabled());
        port.getValueFactory().setValue(s.port());
        port.setEditable(true);
        Button copy = new Button(I18n.t("mcp.prefs.copyToken"));
        copy.setOnAction(e -> copyToken(false));
        Button regenerate = new Button(I18n.t("mcp.prefs.newToken"));
        regenerate.setOnAction(e -> copyToken(true));
        TextArea register = new TextArea(registration(s.port()));
        register.setEditable(false);
        register.setWrapText(true);
        register.setPrefRowCount(7);
        register.getStyleClass().addAll("output", "mono");
        A11y.name(register, I18n.t("mcp.prefs.register"));
        port.valueProperty().addListener((o, a, b) -> register.setText(registration(b == null ? 0 : b)));
        for (ConnectionProfile p : app.sqlConnections()) {
            CheckBox box = new CheckBox(p.name() + (p.environment().isProtected() ? " (" + p.environment().name()
                    + ")" : ""));
            box.setUserData(p.id());
            box.setSelected(!p.environment().isProtected() && s.alwaysAllow().contains(p.id()));
            box.setDisable(p.environment().isProtected());
            alwaysBoxes.add(box);
            always.getChildren().add(box);
        }
        grid.setHgap(10);
        grid.setVgap(8);
        grid.getStyleClass().addAll("form-grid", "prefs-page");
        grid.add(enabled, 1, 0);
        grid.addRow(1, new Label(I18n.t("mcp.prefs.port")), port);
        grid.addRow(2, new Label(I18n.t("mcp.prefs.token")), new HBox(6, copy, regenerate));
        grid.add(state, 1, 3);
        grid.addRow(4, new Label(I18n.t("mcp.prefs.register")), register);
        grid.addRow(5, new Label(I18n.t("mcp.prefs.always")), always);
        Label hint = new Label(I18n.t("mcp.prefs.hint"));
        hint.setWrapText(true);
        hint.setMaxWidth(520);
        hint.getStyleClass().add("prefs-hint");
        grid.add(hint, 1, 6);
        state.setWrapText(true);
        state.getStyleClass().add("muted");
        root.setFitToWidth(true);
        refreshState();
    }

    /** I comandi per registrare il server in Claude Code: il token resta in una variabile d'ambiente. */
    static String registration(int port) {
        String p = port == 0 ? "<port>" : Integer.toString(port);
        return I18n.t("mcp.prefs.commentHttp") + "\n"
                + "claude mcp add --transport http deer-client http://127.0.0.1:" + p + "/mcp \\\n"
                + "  --header \"Authorization: Bearer ${DEER_MCP_TOKEN}\"\n\n"
                + I18n.t("mcp.prefs.commentStdio") + "\n"
                + "claude mcp add deer-client -- deer-client --mcp-stdio";
    }

    private void refreshState() {
        McpService s = McpService.of(app);
        if (!s.settled().isDone()) {
            // Il server si sta accendendo o spegnendo in sottofondo.
            state.setText(I18n.t("mcp.prefs.changing"));
            Fx.onWhileAlive(s.settled(), this, (page, done) -> page.refreshState(), (page, e) -> page.refreshState());
            return;
        }
        state.setText(s.endpoint().map(u -> I18n.t("mcp.prefs.running", u.toString()))
                .orElseGet(() -> s.lastError().isEmpty() ? I18n.t("mcp.prefs.stopped")
                        : I18n.t("mcp.prefs.failed", s.lastError())));
    }

    private void copyToken(boolean renew) {
        AppContext context = app;
        McpService service = McpService.of(app);
        // L'archivio delle password può fermarsi: si legge e si scrive in background.
        Fx.on(context.inBackground(() -> renew ? service.newToken() : service.token()), token -> {
            try (token) {
                ClipboardContent c = new ClipboardContent();
                c.putString(token.reveal());
                javafx.scene.input.Clipboard.getSystemClipboard().setContent(c);
            }
            // Anche mentre si sta accendendo: quell'accensione può avere già letto il token di prima.
            if (renew && McpSettings.load(context).enabled()) {
                service.restart();
            }
            state.setText(renew ? I18n.t("mcp.prefs.tokenRenewed") : I18n.t("mcp.prefs.tokenCopied"));
        }, e -> Fx.error(I18n.t("mcp.prefs.title"), e));
    }

    /** La pagina da mettere in una scheda. */
    public Node node() {
        return root;
    }

    /** Le scelte come sono adesso nella pagina. */
    public McpSettings settings() {
        List<String> ids = new ArrayList<>();
        for (CheckBox b : alwaysBoxes) {
            if (b.isSelected() && !b.isDisable()) {
                ids.add((String) b.getUserData());
            }
        }
        Integer p = port.getValue();
        return new McpSettings(enabled.isSelected(), p == null ? McpSettings.DEFAULT_PORT : p, ids);
    }

    /** Salva e accende o spegne il server, in sottofondo: le scelte valgono subito. */
    public void save() {
        McpSettings next = settings();
        Fx.on(McpSettings.save(app, next), done -> { }, e -> Fx.error(I18n.t("mcp.prefs.title"), e));
        // «Consenti sempre» si legge a ogni chiamata: si riavvia solo se cambiano accensione o porta.
        if (next.enabled() != initial.enabled() || next.port() != initial.port()
                || next.enabled() != McpService.of(app).endpoint().isPresent()) {
            McpService.of(app).restart();
        }
    }
}
