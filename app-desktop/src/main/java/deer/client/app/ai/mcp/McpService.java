package deer.client.app.ai.mcp;

import deer.client.ai.AiProblem;
import deer.client.ai.ContextItem;
import deer.client.ai.mcp.McpBackend;
import deer.client.ai.mcp.McpHttpServer;
import deer.client.ai.mcp.McpServer;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ai.AiMeta;
import deer.client.app.ai.SchemaContexts;
import deer.client.app.features.QueryLogEntry;
import deer.client.app.save.FileTurns;
import deer.client.app.ui.ActiveWindow;
import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.core.PrivateFiles;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.platform.CredentialException;
import deer.client.sql.SqlFlavor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il server MCP dell'applicazione: acceso dalle preferenze (spento
 * all'inizio), ascolta solo su {@code 127.0.0.1} e vuole il token, che sta
 * nell'archivio delle credenziali. Gli agenti vedono le connessioni per
 * nome, il catalogo e le letture; ogni query chiede una conferma nella
 * finestra, salvo «consenti sempre» per una connessione che non è UAT o
 * PROD. Ogni richiesta finisce nel log delle query.
 */
public final class McpService implements McpBackend {
    private static final Logger LOG = LoggerFactory.getLogger(McpService.class);
    /** La chiave del token nell'archivio delle credenziali. */
    public static final String TOKEN_KEY = "deer-client-mcp:token";
    /** Il file con la porta dell'endpoint, per il lanciatore stdio: niente segreti. */
    public static final String ENDPOINT_FILE = "mcp-endpoint.json";
    /** Le tabelle al massimo elencate per schema. */
    static final int MAX_TABLES = 2000;
    private static final Map<AppContext, McpService> ALL = new WeakHashMap<>();

    private final AppContext app;
    /** Si cambia solo nella coda del file dell'endpoint. */
    private volatile McpHttpServer server;
    private volatile String lastError = "";
    /** L'ultima accensione o spegnimento chiesto: uno superato non accende più niente. */
    private final AtomicLong asked = new AtomicLong();
    private volatile CompletableFuture<Void> last = CompletableFuture.completedFuture(null);
    /** La conferma che aspetta la risposta dell'utente, se c'è. */
    private CompletableFuture<Confirmation> asking;

    private McpService(AppContext app) {
        this.app = app;
    }

    /** Il servizio dell'applicazione. */
    public static synchronized McpService of(AppContext app) {
        return ALL.computeIfAbsent(app, McpService::new);
    }

    /**
     * Accende il server se le preferenze lo vogliono; non fa nulla altrimenti.
     * Lettura delle preferenze e avvio stanno fuori dal thread di chi chiama.
     */
    public static void startIfEnabled(AppContext app) {
        of(app).restart();
    }

    /** Chi dà il token: l'archivio delle credenziali, che può farsi aspettare. */
    interface TokenSource {
        Secret token() throws CredentialException;
    }

    /** Spegne il server, se c'è: alla chiusura della finestra. */
    public static synchronized void stopAll(AppContext app) {
        McpService s = ALL.get(app);
        if (s != null) {
            s.stop();
        }
    }

    /**
     * Riavvia secondo le preferenze, in sottofondo: acceso o spento. Il file
     * dell'endpoint si scrive e si toglie nella sua coda, nell'ordine delle
     * richieste; il token si legge fuori dalla coda, perché l'archivio può
     * chiedere la password principale.
     *
     * @return finisce quando il server è acceso o spento, o {@link #lastError} dice perché non lo è
     */
    public CompletableFuture<Void> restart() {
        return restart(() -> McpSettings.load(app), this::token);
    }

    CompletableFuture<Void> restart(Supplier<McpSettings> preferences, TokenSource tokens) {
        long mine = asked.incrementAndGet();
        CompletableFuture<Void> done = turn(this::close)
                .thenComposeAsync(closed -> start(mine, preferences.get(), tokens), app.background());
        last = done;
        return done;
    }

    /** Spegne il server, in sottofondo; la chiusura dell'applicazione lo aspetta con le altre scritture. */
    public CompletableFuture<Void> stop() {
        asked.incrementAndGet();
        CompletableFuture<Void> done = turn(this::close);
        last = done;
        return done;
    }

    /** Finisce quando il server è come l'ha voluto l'ultima richiesta. */
    public CompletableFuture<Void> settled() {
        return last;
    }

    private CompletableFuture<Void> turn(Runnable step) {
        return FileTurns.submit(app.writes(), endpointFile(), () -> {
            step.run();
            return null;
        });
    }

    private CompletableFuture<Void> start(long mine, McpSettings settings, TokenSource tokens) {
        if (!settings.enabled() || asked.get() != mine) {
            return CompletableFuture.completedFuture(null);
        }
        // Un agente collegato qui legge i dati e li manda al suo modello: è un assistente AI,
        // e la policy che lo vieta vale anche per lui, qualunque sia la preferenza.
        Optional<String> blocked = policyBlock();
        if (blocked.isPresent()) {
            lastError = blocked.get();
            LOG.info("Server MCP spento dalla policy dell'amministratore");
            return CompletableFuture.completedFuture(null);
        }
        Secret token;
        try {
            token = tokens.token();
        } catch (CredentialException | RuntimeException e) {
            if (asked.get() == mine) {
                failed(e);
            }
            return CompletableFuture.completedFuture(null);
        }
        return turn(() -> {
            if (asked.get() == mine) {
                listen(settings.port(), token);
            }
        }).whenComplete((r, e) -> token.close());
    }

    private void listen(int port, Secret token) {
        McpHttpServer started = null;
        try {
            started = McpHttpServer.start(new McpServer(this, AppContext.version()), port, token);
            // Prima il file: chi vede il server acceso ci trova già la sua porta.
            writeEndpoint(started.port());
            server = started;
            LOG.info("Server MCP acceso su 127.0.0.1:{}", started.port());
        } catch (IOException | RuntimeException e) {
            if (started != null) {
                started.close();
                removeEndpoint();
            }
            failed(e);
        }
    }

    private void failed(Exception e) {
        lastError = Fx.message(e);
        LOG.warn("Server MCP non avviato: {}", lastError);
    }

    /** Il motivo per cui la policy dell'amministratore non lascia accendere il server, o vuoto. */
    static Optional<String> policyBlock() {
        return deer.client.app.tools.AdminGuard.aiForbidden() ? Optional.of(I18n.t("admin.rule.ai")) : Optional.empty();
    }

    private void close() {
        lastError = "";
        McpHttpServer running = server;
        if (running != null) {
            running.close();
            server = null;
            removeEndpoint();
        }
    }

    private void removeEndpoint() {
        try {
            Files.deleteIfExists(endpointFile());
        } catch (IOException e) {
            LOG.debug("File dell'endpoint MCP non tolto: {}", e.getMessage());
        }
    }

    /** L'indirizzo dell'endpoint, se il server è acceso. */
    public Optional<java.net.URI> endpoint() {
        McpHttpServer running = server;
        return running == null ? Optional.empty() : Optional.of(running.endpoint());
    }

    /** L'ultimo errore di avvio, vuoto se non ce n'è. */
    public String lastError() {
        return lastError;
    }

    private Path endpointFile() {
        return app.platform().directories().config().resolve(ENDPOINT_FILE);
    }

    private void writeEndpoint(int port) throws IOException {
        Path f = endpointFile();
        PrivateFiles.ensureFile(f);
        Files.writeString(f, "{\"port\":" + port + "}\n", StandardCharsets.UTF_8);
    }

    /**
     * Il token dei client, creato la prima volta (32 byte casuali) e salvato
     * nell'archivio delle credenziali. Chi lo riceve lo chiude.
     */
    public Secret token() throws CredentialException {
        Optional<Secret> stored = app.credentials().secret(TOKEN_KEY).filter(s -> !s.isEmpty());
        if (stored.isPresent()) {
            return stored.get();
        }
        return newToken();
    }

    /** Un token nuovo: quelli dati agli agenti prima smettono di valere al prossimo avvio del server. */
    public Secret newToken() throws CredentialException {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        Secret token = Secret.of(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
        java.util.Arrays.fill(bytes, (byte) 0);
        app.credentials().rememberSecret(TOKEN_KEY, token, true);
        return token;
    }

    // ------------------------------------------------------------------ McpBackend

    private Optional<ConnectionProfile> profile(String name) {
        return app.sqlConnections().stream().filter(p -> p.name().equals(name)).findFirst();
    }

    private ConnectionProfile required(String name) {
        return profile(name).orElseThrow(() -> new ExplainedArgumentException(
                Explanation.of(AiProblem.MCP_UNKNOWN_CONNECTION, name)));
    }

    @Override
    public List<Connection> connections() {
        McpSettings s = McpSettings.load(app);
        List<Connection> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (ConnectionProfile p : app.sqlConnections()) {
            if (!seen.add(p.name())) {
                continue;
            }
            SqlFlavor flavor = AiMeta.plugin(app, p).map(DatabasePlugin::flavor).orElse(SqlFlavor.STANDARD);
            out.add(new Connection(p.name(), p.environment().isProtected(), s.alwaysAllow().contains(p.id()),
                    flavor));
        }
        return out;
    }

    @Override
    public CompletableFuture<List<String>> schemas(String connection) {
        ConnectionProfile p = required(connection);
        DatabasePlugin plugin = AiMeta.plugin(app, p).orElse(null);
        return AiMeta.metadata(app, p).thenCompose(md -> app.sessions().metadataCache(p.id()).roots(md))
                .thenApply(nodes -> {
            List<String> schemas = new ArrayList<>();
            for (MetaNode n : nodes) {
                if (n.kind() == MetaKind.SCHEMA && (plugin == null || !plugin.isSystemSchema(n.name()))) {
                    schemas.add(n.name());
                }
            }
            if (schemas.isEmpty() && plugin != null && plugin.usesCatalogs()) {
                for (MetaNode n : nodes) {
                    if (n.kind() == MetaKind.CATALOG && !plugin.isSystemSchema(n.name())) {
                        schemas.add(n.name());
                    }
                }
            }
            return schemas;
        });
    }

    @Override
    public CompletableFuture<List<TableEntry>> tables(String connection, String schema) {
        ConnectionProfile p = required(connection);
        DatabasePlugin plugin = AiMeta.plugin(app, p).orElse(null);
        boolean catalogOnly = plugin != null && !plugin.usesSchemas() && plugin.usesCatalogs();
        String s = schema == null || schema.isBlank() ? null : schema;
        return AiMeta.metadata(app, p).thenCompose(md -> app.sessions().metadataCache(p.id())
                .schemaModelWithViews(md, catalogOnly ? s : null, catalogOnly ? null : s, null))
                .thenApply(infos -> {
                    List<TableEntry> out = new ArrayList<>();
                    for (TableInfo info : infos) {
                        if (out.size() >= MAX_TABLES) {
                            break;
                        }
                        MetaKind k = info.table().kind();
                        out.add(new TableEntry(info.table().name(), k == MetaKind.VIEW
                                || k == MetaKind.MATERIALIZED_VIEW ? "VIEW" : "TABLE"));
                    }
                    return out;
                });
    }

    @Override
    public CompletableFuture<String> describeTable(String connection, String schema, String table) {
        ConnectionProfile p = required(connection);
        String dialect = AiMeta.dialect(app, p);
        return AiMeta.tableInfo(app, p, schema, table).thenCombine(SchemaContexts.notes(app, p),
                (info, notes) -> ContextItem.table(dialect, SchemaContexts.table(p, info, notes)).text());
    }

    @Override
    public CompletableFuture<Confirmation> confirm(String connection, String sql) {
        ConnectionProfile p = required(connection);
        CompletableFuture<Confirmation> answer = new CompletableFuture<>();
        // Una conferma alla volta: un client non riempie lo schermo di dialoghi.
        synchronized (this) {
            if (asking != null && !asking.isDone()) {
                return CompletableFuture.completedFuture(Confirmation.BUSY);
            }
            asking = answer;
        }
        Platform.runLater(() -> ask(p, sql, answer));
        return answer;
    }

    private void ask(ConnectionProfile p, String sql, CompletableFuture<Confirmation> answer) {
        ButtonType allow = new ButtonType(I18n.t("mcp.confirm.allow"), ButtonBar.ButtonData.OK_DONE);
        ButtonType deny = new ButtonType(I18n.t("mcp.confirm.deny"), ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, "", allow, deny);
        alert.initOwner(Fx.owner());
        alert.setTitle(I18n.t("mcp.confirm.title"));
        ActiveWindow.closesItself(alert);
        alert.setHeaderText(I18n.t("mcp.confirm.header", p.name(), p.environment().name()));
        TextArea text = new TextArea(sql);
        text.setEditable(false);
        text.setWrapText(true);
        text.setPrefRowCount(Math.min(12, Math.max(3, (int) sql.lines().count() + 1)));
        text.getStyleClass().addAll("output", "mono");
        VBox content = new VBox(8, new Label(I18n.t("mcp.confirm.text")), text);
        CheckBox always = new CheckBox(I18n.t("mcp.confirm.always"));
        if (!p.environment().isProtected()) {
            content.getChildren().add(always);
        } else {
            Label protectedNote = new Label(I18n.t("mcp.confirm.protected"));
            protectedNote.setWrapText(true);
            content.getChildren().add(protectedNote);
        }
        alert.getDialogPane().setContent(content);
        ((javafx.scene.control.Button) alert.getDialogPane().lookupButton(deny)).setDefaultButton(true);
        ((javafx.scene.control.Button) alert.getDialogPane().lookupButton(allow)).setDefaultButton(false);
        alert.setOnHidden(e -> {
            boolean ok = alert.getResult() == allow;
            if (ok && always.isSelected() && !p.environment().isProtected()) {
                McpSettings.save(app, McpSettings.load(app).withAlwaysAllow(p.id(), true)).whenComplete((r, ex) -> {
                    if (ex != null) {
                        LOG.warn("«Consenti sempre» non salvato: {}", Fx.message(ex));
                    }
                });
            }
            answer.complete(ok ? Confirmation.ALLOWED : Confirmation.DENIED);
        });
        // Scaduto il tempo la risposta è già un no: il dialogo si chiude da sé.
        answer.whenComplete((ok, e) -> Platform.runLater(() -> {
            if (alert.isShowing()) {
                alert.close();
            }
        }));
        alert.show();
    }

    @Override
    public CompletableFuture<Rows> query(String connection, String sql, int maxRows) {
        ConnectionProfile p = required(connection);
        deer.client.app.admin.ProtectedRead.requireHidden(p);
        // Una transazione in sola lettura chiusa sempre con un rollback: il secondo argine dopo la
        // classificazione (MetadataService.readOnlyQuery). Le colonne sensibili escono mascherate:
        // il client MCP le manda a un modello fuori di qui.
        return AiMeta.metadata(app, p).thenCompose(md -> md.readOnlyQuery(sql, maxRows + 1))
                .thenApply(read -> deer.client.app.privacy.Masking.queryRows(p, sql, read)).thenApply(rows -> {
            boolean more = rows.rows().size() > maxRows;
            return new Rows(rows.columns(), more ? rows.rows().subList(0, maxRows) : rows.rows(), more);
        });
    }

    @Override
    public void log(String connection, String text, Duration took, boolean ok, long rows, Object error) {
        // La cronologia tiene il testo nella lingua di questo momento, come le altre storie.
        String said = error instanceof Explanation reason ? ExplanationTexts.text(reason) : String.valueOf(error);
        QueryLogEntry entry = ok ? QueryLogEntry.ok(Instant.now(), connection, text, took, rows)
                : QueryLogEntry.failed(Instant.now(), connection, text, took, said);
        Fx.later(() -> app.queryExecuted(entry));
        // Il log della sessione e la cronologia su disco ricevono lo stesso esito. All'avvio il
        // file può essere ancora in apertura. Le richieste come list_connections non hanno profilo.
        String id = profile(entry.connection()).map(ConnectionProfile::id).orElse(null);
        app.historyOpened().thenRunAsync(() -> app.history().ifPresent(history -> {
            try {
                history.add(id, entry.connection(), entry.sql(), entry.duration().toMillis(),
                        entry.success(), entry.error(), entry.rows());
            } catch (java.sql.SQLException e) {
                LOG.warn("Cronologia MCP: {}", e.getMessage());
            }
        }), app.background());
    }
}
