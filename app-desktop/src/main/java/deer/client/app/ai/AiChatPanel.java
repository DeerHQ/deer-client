package deer.client.app.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.ai.AgentTools;
import deer.client.ai.AiConfig;
import deer.client.ai.AiProblem;
import deer.client.ai.ChatConversation;
import deer.client.ai.ChatMessage;
import deer.client.ai.ChatPart;
import deer.client.ai.ChatReply;
import deer.client.ai.ChatRequest;
import deer.client.ai.ContextItem;
import deer.client.ai.ExplainedAiException;
import deer.client.ai.MarkdownBlocks;
import deer.client.ai.PromptBuilder;
import deer.client.ai.PromptTemplate;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TitledPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/**
 * Il pannello laterale dell'assistente: una conversazione per connessione,
 * in memoria e, se l'utente lo sceglie, salvata su questo computer.
 *
 * <ul>
 *   <li>tabelle e viste trascinate dal navigator, o file, entrano nel
 *       contesto come etichette che si tolgono; delle tabelle parte solo la
 *       struttura, mai righe;</li>
 *   <li>le immagini si allegano ai modelli che le leggono;</li>
 *   <li>la risposta arriva a pezzi e si ferma con «Stop»;</li>
 *   <li>i blocchi SQL hanno «Inserisci nell'editor» e «Copia», mai «Esegui»;</li>
 *   <li>gli strumenti che il modello chiede si vedono e partono solo con un
 *       clic; le righe di dati partono solo con il clic su quella chiamata;</li>
 *   <li>«Che cosa parte» mostra il testo esatto della prossima richiesta.</li>
 * </ul>
 */
public final class AiChatPanel extends BorderPane {
    private static final ObjectMapper JSON = new ObjectMapper();
    /** Le immagini più grandi di così non si allegano. */
    static final long MAX_IMAGE_BYTES = 5L << 20;
    /** I file di testo più grandi di così non si leggono. */
    static final long MAX_FILE_BYTES = 1L << 20;

    /** Ciò che il pannello chiede alla finestra. */
    public interface Host {
        /** L'editor SQL attivo, se c'è. */
        Optional<SqlEditorTab> editor();

        /** Apre un editor nuovo sulla connessione con il testo, senza eseguirlo. */
        void openEditor(ConnectionProfile profile, String text);

        /** Nasconde il pannello. */
        void hidePanel();

        /** Sposta il pannello in una finestra sua, o lo riporta nella finestra principale. */
        void toggleFloating();
    }

    private final AppContext app;
    private final Host host;
    private final ComboBox<Optional<ConnectionProfile>> connection = new ComboBox<>();
    private final Label config = new Label();
    private final FlowPane chips = new FlowPane(6, 4);
    private final VBox messages = new VBox(8);
    private final ScrollPane scroll = new ScrollPane(messages);
    private final TextArea input = A11y.name(new TextArea(), I18n.t("ai.chat.input"));
    private final FlowPane attachments = new FlowPane(6, 4);
    private final List<ChatPart.Image> pendingImages = new ArrayList<>();
    /** Le domande rimaste senza risposta di ogni conversazione, l'ultima per prima, finché non tornano nel campo. */
    private final Map<ChatConversation, Deque<List<ChatPart>>> unsent = new HashMap<>();
    /** La conversazione della domanda tornata nel campo: cambiando connessione se ne va con lei. */
    private ChatConversation recovered;
    /** I file chiesti e non ancora arrivati, nell'ordine in cui si sono scelti. */
    private final List<Incoming> incoming = new ArrayList<>();
    private final Button send = new Button(I18n.t("ai.send"));
    private final Button stop = new Button(I18n.t("ai.stop"));
    private final MenuButton prompts = new MenuButton(I18n.t("ai.chat.prompts"));
    private final TitledPane previewPane = new TitledPane();
    private final TextArea preview = A11y.name(new TextArea(), I18n.t("access.aiPreview"));
    private final Label note = new Label();
    /** Le chiamate di strumenti dell'ultima risposta, con il loro esito quando c'è. */
    private final Map<String, ChatPart.ToolResult> toolResults = new LinkedHashMap<>();
    private CompletableFuture<ChatReply> running;
    /** La conversazione che aspetta la risposta in arrivo. */
    private ChatConversation asking;
    private final StringBuilder streamText = new StringBuilder();
    private VBox streamNode;

    public AiChatPanel(AppContext app, Host host) {
        this.app = app;
        this.host = host;
        getStyleClass().add("ai-chat");
        A11y.name(this, I18n.t("ai.chat.title"));
        buildTop();
        buildCenter();
        buildBottom();
        installDrop();
        List<Optional<ConnectionProfile>> items = new ArrayList<>();
        items.add(Optional.empty());
        app.sqlConnections().forEach(p -> items.add(Optional.of(p)));
        connection.setItems(FXCollections.observableArrayList(items));
        connection.setValue(host.editor().flatMap(SqlEditorTab::profile).flatMap(this::known)
                .map(Optional::of).orElse(Optional.empty()));
        connection.valueProperty().addListener((o, a, b) -> switched());
        switched();
        check();
    }

    /** Un file scelto, dalla richiesta a quando entra nella conversazione o tra gli allegati. */
    private static final class Incoming {
        final String name;
        /** La connessione della conversazione in cui si è scelto. */
        final String profileId;
        final CompletableFuture<Boolean> done = new CompletableFuture<>();
        /** Il contenuto, quando è arrivato: un'immagine o un testo per il contesto. */
        Object content;

        Incoming(String name, String profileId) {
            this.name = name;
            this.profileId = profileId;
        }
    }

    /** Un file che non si può usare: il motivo da mostrare, vuoto per una cartella. */
    private static final class Refused extends IOException {
        private static final long serialVersionUID = 1L;

        Refused(String why) {
            super(why);
        }
    }

    // ------------------------------------------------------------------ struttura

    private void buildTop() {
        Label title = new Label(I18n.t("ai.chat.title"));
        title.getStyleClass().add("ai-title");
        connection.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(Optional<ConnectionProfile> p) {
                return p == null || p.isEmpty() ? I18n.t("ai.chat.noConnection") : p.get().name();
            }

            @Override
            public Optional<ConnectionProfile> fromString(String s) {
                return Optional.empty();
            }
        });
        connection.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(Optional<ConnectionProfile> p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null : p.isEmpty() ? I18n.t("ai.chat.noConnection") : p.get().name());
            }
        });
        A11y.name(connection, I18n.t("ai.chat.connection"));
        connection.setMaxWidth(Double.MAX_VALUE);
        connection.setPrefWidth(140);
        connection.setMinWidth(80);
        HBox.setHgrow(connection, Priority.ALWAYS);
        prompts.setOnShowing(e -> fillPrompts());
        prompts.getItems().add(new MenuItem("…"));
        Button clear = new Button(I18n.t("ai.chat.clear"));
        clear.setOnAction(e -> clearConversation());
        Button floatButton = new Button("⧉");
        floatButton.setTooltip(new Tooltip(I18n.t("ai.chat.float")));
        floatButton.setAccessibleText(I18n.t("ai.chat.float"));
        floatButton.setOnAction(e -> host.toggleFloating());
        Button close = new Button("×");
        close.setTooltip(new Tooltip(I18n.t("ai.close")));
        close.setAccessibleText(I18n.t("ai.close"));
        close.setOnAction(e -> host.hidePanel());
        for (javafx.scene.control.Control c : List.of(title, floatButton, close)) {
            c.setMinWidth(Region.USE_PREF_SIZE);
        }
        HBox head = new HBox(6, title, connection, deer.client.app.help.Help.button(deer.client.app.help.HelpTopic.AI_PANEL), floatButton, close);
        head.setAlignment(Pos.CENTER_LEFT);
        HBox actions = new HBox(6, prompts, clear);
        config.getStyleClass().add("muted");
        config.setWrapText(true);
        chips.getStyleClass().add("ai-chips");
        Label hint = new Label(I18n.t("ai.chat.dropHint"));
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        VBox top = new VBox(4, head, actions, config, hint, chips);
        top.setPadding(new Insets(0, 0, 4, 0));
        setTop(top);
    }

    private void buildCenter() {
        messages.getStyleClass().add("ai-messages");
        messages.setFillWidth(true);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("ai-scroll");
        messages.heightProperty().addListener((o, a, b) -> scroll.setVvalue(1.0));
        setCenter(scroll);
    }

    private void buildBottom() {
        input.setWrapText(true);
        input.setPrefRowCount(3);
        input.setPromptText(I18n.t("ai.chat.inputPrompt"));
        input.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && e.isShortcutDown()) {
                send();
                e.consume();
            }
        });
        input.textProperty().addListener((o, a, b) -> {
            releaseIfEmpty();
            refreshPreview();
        });
        send.getStyleClass().add("accent");
        send.setOnAction(e -> send());
        stop.setDisable(true);
        stop.setOnAction(e -> stop());
        Button image = new Button(I18n.t("ai.chat.attachImage"));
        image.setOnAction(e -> chooseImage());
        Button file = new Button(I18n.t("ai.chat.attachFile"));
        file.setOnAction(e -> chooseFile());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox buttons = new HBox(6, image, file, spacer, stop, send);
        buttons.setAlignment(Pos.CENTER_LEFT);
        preview.setEditable(false);
        preview.setWrapText(true);
        preview.setPrefRowCount(10);
        preview.getStyleClass().addAll("output", "mono");
        previewPane.setText(I18n.t("ai.whatIsSent"));
        previewPane.setContent(preview);
        previewPane.setExpanded(false);
        previewPane.setAnimated(false);
        previewPane.expandedProperty().addListener((o, a, b) -> refreshPreview());
        note.getStyleClass().add("muted");
        note.setWrapText(true);
        VBox bottom = new VBox(4, attachments, input, buttons, note, previewPane);
        bottom.setPadding(new Insets(4, 0, 0, 0));
        setBottom(bottom);
    }

    // ------------------------------------------------------------------ stato

    private Optional<ConnectionProfile> known(ConnectionProfile p) {
        return app.connections().all().stream().filter(x -> x.id().equals(p.id())).findFirst();
    }

    /** La connessione della conversazione mostrata. */
    public Optional<ConnectionProfile> profile() {
        return connection.getValue() == null ? Optional.empty() : connection.getValue();
    }

    /** Sceglie la connessione, e con lei la conversazione. */
    public void selectConnection(ConnectionProfile profile) {
        Optional<ConnectionProfile> p = profile == null ? Optional.empty() : known(profile);
        connection.setValue(p.isEmpty() ? Optional.empty() : p);
    }

    /** La conversazione mostrata; vuoto finché si legge dal disco. */
    public Optional<ChatConversation> conversation() {
        return AiConversations.of(app).loaded(profileId());
    }

    private String profileId() {
        return profile().map(ConnectionProfile::id).orElse(null);
    }

    private String dialect() {
        return AiMeta.dialect(app, profile().orElse(null));
    }

    private boolean toolsEnabled(AiConfig cfg) {
        return profile().isPresent() && cfg.supportsTools() && AiPrefs.chat(app).agentTools();
    }

    private void switched() {
        if (recovered != null && recovered != conversation().orElse(null)) {
            takeBack();
        }
        toolResults.clear();
        String id = profileId();
        CompletableFuture<ChatConversation> opening = AiConversations.of(app).open(id);
        refreshConfig();
        render();
        restore();
        if (!opening.isDone()) {
            Fx.onWhileAlive(opening, this, (panel, c) -> {
                if (Objects.equals(panel.profileId(), id)) {
                    panel.refreshConfig();
                    panel.render();
                    panel.restore();
                }
            }, (panel, e) -> panel.note.setText("✗ " + Fx.message(e)));
        }
    }

    /** Guarda in sottofondo se la chiave o il modello ci sono, e se la risposta cambia la mostra. */
    private void check() {
        Fx.onWhileAlive(AiSettings.check(app), this, (panel, changed) -> {
            if (changed) {
                panel.refreshConfig();
            }
        }, (panel, e) -> panel.note.setText("✗ " + Fx.message(e)));
    }

    private void refreshConfig() {
        AiConfig cfg = AiSettings.load(app);
        Optional<String> problem = AiCalls.problem(app);
        String text = problem.orElseGet(() -> I18n.t("ai.configured", AiSettings.describe(cfg))
                + (toolsEnabled(cfg) ? " · " + I18n.t("ai.chat.toolsOn") : ""));
        config.setText(text);
        // Si manda solo ciò che si vede: la conversazione letta, i file arrivati.
        send.setDisable(running != null || problem.isPresent() || conversation().isEmpty() || !incoming.isEmpty());
    }

    private void save() {
        AiConversations.of(app).save(profileId());
    }

    private void clearConversation() {
        ChatConversation conv = conversation().orElse(null);
        if (conv == null) {
            return;
        }
        if (conv == asking) {
            stop();
        }
        conv.clear();
        unsent.remove(conv);
        toolResults.clear();
        save();
        render();
    }

    // ------------------------------------------------------------------ contesto

    private void renderChips() {
        chips.getChildren().clear();
        for (ContextItem item : context()) {
            Label name = new Label((item.kind() == ContextItem.Kind.TABLE ? "▦ " : "📄 ") + item.label());
            name.setTooltip(new Tooltip(item.text().length() > 2000 ? item.text().substring(0, 2000) + "…"
                    : item.text()));
            Button remove = new Button("×");
            remove.setAccessibleText(I18n.t("ai.chat.removeContext", item.label()));
            remove.setOnAction(e -> {
                conversation().ifPresent(c -> c.removeContext(item));
                save();
                renderChips();
                refreshPreview();
            });
            HBox chip = new HBox(2, name, remove);
            chip.setAlignment(Pos.CENTER_LEFT);
            chip.getStyleClass().add("ai-chip");
            chips.getChildren().add(chip);
        }
        attachments.getChildren().clear();
        for (ChatPart.Image img : List.copyOf(pendingImages)) {
            Button remove = new Button("×");
            remove.setAccessibleText(I18n.t("ai.chat.removeContext", img.name()));
            remove.setOnAction(e -> {
                pendingImages.remove(img);
                releaseIfEmpty();
                renderChips();
                refreshPreview();
            });
            HBox chip = new HBox(2, new Label("🖼 " + img.name()), remove);
            chip.setAlignment(Pos.CENTER_LEFT);
            chip.getStyleClass().add("ai-chip");
            attachments.getChildren().add(chip);
        }
        for (Incoming file : List.copyOf(incoming)) {
            Label name = new Label(I18n.t("ai.chat.readingFile", file.name));
            name.getStyleClass().add("muted");
            Button remove = new Button("×");
            remove.setAccessibleText(I18n.t("ai.chat.removeContext", file.name));
            remove.setOnAction(e -> dropped(file, null));
            HBox chip = new HBox(2, name, remove);
            chip.setAlignment(Pos.CENTER_LEFT);
            chip.getStyleClass().add("ai-chip");
            attachments.getChildren().add(chip);
        }
    }

    private List<ContextItem> context() {
        return conversation().map(ChatConversation::context).orElse(List.of());
    }

    /**
     * Aggiunge al contesto la struttura di una tabella o vista: nomi, tipi,
     * nullabilità e chiavi, senza righe. Se la tabella è di un'altra
     * connessione, il pannello passa alla conversazione di quella.
     */
    public CompletableFuture<Void> addTable(ConnectionProfile profile, MetaNode node) {
        if (profile.id() != null && profile().map(p -> !p.id().equals(profile.id())).orElse(true)) {
            selectConnection(profile);
        }
        CompletableFuture<Void> done = new CompletableFuture<>();
        String dialect = AiMeta.dialect(app, profile);
        AiConversations conversations = AiConversations.of(app);
        CompletableFuture<ContextItem> table = AiMeta.metadata(app, profile).thenCompose(md -> md.tableInfo(node))
                .thenCombine(SchemaContexts.notes(app, profile),
                        (info, notes) -> ContextItem.table(dialect, SchemaContexts.table(profile, info, notes)));
        Fx.on(table.thenCombine(conversations.open(profile.id()), (item, conv) -> item), item -> {
            conversations.loaded(profile.id()).orElseThrow().addContext(item);
            conversations.save(profile.id());
            renderChips();
            refreshPreview();
            done.complete(null);
        }, e -> {
            note.setText("✗ " + node.qualifiedName() + ": " + Fx.message(e));
            done.completeExceptionally(e);
        });
        return done;
    }

    /**
     * Aggiunge un file: un'immagine diventa un allegato del prossimo messaggio
     * (se il modello legge le immagini), un file di testo entra nel contesto.
     * Si legge in sottofondo; intanto si vede tra gli allegati, si può togliere
     * e il messaggio non parte.
     *
     * @return finisce con falso se il file non si può usare; il motivo è nella nota del pannello
     */
    public CompletableFuture<Boolean> addFile(Path file) {
        String name = file.getFileName().toString();
        Optional<String> mediaType = imageType(name.toLowerCase(Locale.ROOT));
        if (mediaType.isPresent() && !AiSettings.load(app).supportsVision()) {
            note.setText("✗ " + I18n.t("ai.chat.noVision"));
            return CompletableFuture.completedFuture(false);
        }
        Incoming added = new Incoming(name, profileId());
        incoming.add(added);
        note.setText("");
        CompletableFuture<Object> content = CompletableFuture.supplyAsync(() -> {
            try {
                return content(file, name, mediaType);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, app.background());
        // Un file di testo entra nella conversazione, che può non essere ancora letta.
        Fx.onWhileAlive(content.thenCombine(AiConversations.of(app).open(added.profileId), (c, conv) -> c), this,
                (panel, c) -> panel.arrived(added, c), (panel, e) -> panel.dropped(added, e));
        refreshConfig();
        renderChips();
        return added.done;
    }

    private static Object content(Path file, String name, Optional<String> mediaType) throws IOException {
        if (Files.isDirectory(file)) {
            throw new Refused("");
        }
        if (Files.size(file) > (mediaType.isPresent() ? MAX_IMAGE_BYTES : MAX_FILE_BYTES)) {
            throw new Refused(I18n.t("ai.chat.tooBig", name));
        }
        byte[] bytes = Files.readAllBytes(file);
        if (mediaType.isPresent()) {
            return new ChatPart.Image(mediaType.get(), Base64.getEncoder().encodeToString(bytes), name);
        }
        try {
            return new ContextItem(ContextItem.Kind.FILE, name, StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString());
        } catch (CharacterCodingException e) {
            throw new Refused(I18n.t("ai.chat.notText", name));
        }
    }

    private void arrived(Incoming file, Object content) {
        file.content = content;
        settle();
    }

    /** Un file tolto, o che non si è potuto leggere: gli altri vanno avanti. */
    private void dropped(Incoming file, Throwable error) {
        if (!incoming.remove(file)) {
            return;
        }
        if (error instanceof Refused refused) {
            note.setText(refused.getMessage().isEmpty() ? "" : "✗ " + refused.getMessage());
        } else if (error != null) {
            note.setText("✗ " + file.name + ": " + Fx.message(error));
        }
        file.done.complete(false);
        settle();
    }

    /** I file arrivati prendono posto nell'ordine in cui si sono scelti: uno pronto aspetta quelli prima. */
    private void settle() {
        while (!incoming.isEmpty() && incoming.getFirst().content != null) {
            Incoming file = incoming.removeFirst();
            if (file.content instanceof ChatPart.Image image) {
                pendingImages.add(image);
            } else {
                AiConversations conversations = AiConversations.of(app);
                conversations.loaded(file.profileId).orElseThrow().addContext((ContextItem) file.content);
                conversations.save(file.profileId);
            }
            file.done.complete(true);
        }
        refreshConfig();
        renderChips();
        refreshPreview();
        restore();
    }

    static Optional<String> imageType(String lowerName) {
        if (lowerName.endsWith(".png")) {
            return Optional.of("image/png");
        }
        if (lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg")) {
            return Optional.of("image/jpeg");
        }
        if (lowerName.endsWith(".gif")) {
            return Optional.of("image/gif");
        }
        if (lowerName.endsWith(".webp")) {
            return Optional.of("image/webp");
        }
        return Optional.empty();
    }

    private void chooseImage() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("ai.chat.attachImage"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(I18n.t("ai.chat.images"), "*.png", "*.jpg",
                "*.jpeg", "*.gif", "*.webp"));
        File f = FileDialogs.open(FileDialogs.Kind.OTHER, chooser, getScene() == null ? null : getScene().getWindow());
        if (f != null) {
            addFile(f.toPath());
        }
    }

    private void chooseFile() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("ai.chat.attachFile"));
        File f = FileDialogs.open(FileDialogs.Kind.OTHER, chooser, getScene() == null ? null : getScene().getWindow());
        if (f != null) {
            addFile(f.toPath());
        }
    }

    private void installDrop() {
        setOnDragOver(e -> {
            Dragboard b = e.getDragboard();
            if (b.hasContent(AiDrag.FORMAT) || b.hasFiles()) {
                e.acceptTransferModes(TransferMode.COPY);
                if (!getStyleClass().contains("ai-drop-target")) {
                    getStyleClass().add("ai-drop-target");
                }
            }
            e.consume();
        });
        setOnDragExited(e -> getStyleClass().remove("ai-drop-target"));
        setOnDragDropped(e -> {
            Dragboard b = e.getDragboard();
            boolean ok = false;
            for (AiDrag.Dragged d : AiDrag.read(b)) {
                Optional<ConnectionProfile> p = app.sqlConnections().stream()
                        .filter(x -> x.id().equals(d.profileId())).findFirst();
                if (p.isPresent()) {
                    addTable(p.get(), d.node());
                    ok = true;
                }
            }
            if (b.hasFiles()) {
                // Se è una cartella o non si legge lo dice la lettura, non il thread JavaFX.
                b.getFiles().forEach(f -> addFile(f.toPath()));
                ok = true;
            }
            e.setDropCompleted(ok);
            e.consume();
        });
    }

    // ------------------------------------------------------------------ prompt salvati

    private void fillPrompts() {
        prompts.getItems().clear();
        for (PromptTemplate t : AiPrefs.prompts(app)) {
            MenuItem item = new MenuItem(t.name());
            item.setOnAction(e -> applyTemplate(t));
            prompts.getItems().add(item);
        }
        if (prompts.getItems().isEmpty()) {
            MenuItem none = new MenuItem(I18n.t("ai.prompts.none"));
            none.setDisable(true);
            prompts.getItems().add(none);
        }
    }

    /**
     * Mette nel campo il testo di un prompt salvato, con le variabili riempite:
     * il testo scelto nell'editor, la prima tabella del contesto e il dialetto.
     * Non manda nulla.
     */
    public void applyTemplate(PromptTemplate t) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("selection", host.editor().map(this::selectionOrStatement).orElse(""));
        values.put("table", context().stream().filter(c -> c.kind() == ContextItem.Kind.TABLE)
                .map(ContextItem::label).findFirst().orElse(""));
        values.put("dialect", dialect());
        input.setText(t.expand(values));
        input.requestFocus();
        input.positionCaret(input.getLength());
    }

    private String selectionOrStatement(SqlEditorTab editor) {
        String sel = editor.code().getSelectedText();
        if (sel != null && !sel.isBlank()) {
            return sel;
        }
        // Dal modello delle istruzioni dell'editor: lo script non si divide un'altra volta.
        return editor.statementAtCaret().map(deer.client.sql.SqlStatement::text).orElse("");
    }

    // ------------------------------------------------------------------ invio

    /** Il campo del messaggio. */
    public TextArea input() {
        return input;
    }

    /** Vero mentre una risposta sta arrivando. */
    public boolean busy() {
        return running != null;
    }

    /** Manda il messaggio scritto, con le immagini allegate. */
    public void send() {
        ChatConversation conv = conversation().orElse(null);
        if (running != null || conv == null || !incoming.isEmpty()) {
            return;
        }
        List<ChatPart> parts = draft();
        if (parts.isEmpty()) {
            return;
        }
        Optional<String> problem = AiCalls.problem(app);
        if (problem.isPresent()) {
            note.setText("✗ " + problem.get());
            return;
        }
        conv.closePendingTools(I18n.t("ai.tool.notAnswered"));
        toolResults.clear();
        conv.add(new ChatMessage(ChatMessage.Role.USER, parts));
        recovered = null;
        input.clear();
        pendingImages.clear();
        renderChips();
        request(conv);
    }

    /** Ciò che il prossimo messaggio porterebbe: il testo scritto e le immagini allegate. */
    private List<ChatPart> draft() {
        List<ChatPart> parts = new ArrayList<>();
        String text = input.getText() == null ? "" : input.getText().strip();
        if (!text.isEmpty()) {
            parts.add(new ChatPart.Text(text));
        }
        parts.addAll(pendingImages);
        return parts;
    }

    /**
     * Rimette nel campo la domanda rimasta senza risposta nella conversazione
     * mostrata. Se c'è già una bozza aspetta, per non mescolarle.
     */
    private void restore() {
        ChatConversation conv = conversation().orElse(null);
        // Mentre la conversazione aspetta una risposta il campo resta libero: se fallisce, torna quella domanda.
        if (conv == null || conv == asking || !incoming.isEmpty() || !draft().isEmpty()) {
            return;
        }
        Deque<List<ChatPart>> waiting = unsent.get(conv);
        if (waiting == null) {
            return;
        }
        List<ChatPart> parts = waiting.pop();
        if (waiting.isEmpty()) {
            unsent.remove(conv);
        }
        for (ChatPart p : parts) {
            if (p instanceof ChatPart.Text t) {
                input.setText(t.text());
            } else if (p instanceof ChatPart.Image image) {
                pendingImages.add(image);
            }
        }
        recovered = conv;
        renderChips();
        refreshPreview();
    }

    /** Tiene una domanda senza risposta; più d'una aspettano insieme, senza sostituirsi. */
    private void keep(ChatConversation conv, List<ChatPart> question) {
        unsent.computeIfAbsent(conv, c -> new ArrayDeque<>()).push(question);
    }

    /** Toglie dal campo la domanda recuperata, com'è adesso, e la tiene per la sua conversazione. */
    private void takeBack() {
        ChatConversation owner = recovered;
        List<ChatPart> parts = draft();
        recovered = null;
        if (parts.isEmpty()) {
            return;
        }
        keep(owner, parts);
        input.clear();
        pendingImages.clear();
    }

    /**
     * Svuotata a mano, la domanda recuperata non c'è più: ciò che si scrive dopo
     * è una bozza qualunque. Il posto libero va a una domanda che aspettava.
     */
    private void releaseIfEmpty() {
        if (draft().isEmpty()) {
            recovered = null;
            if (!unsent.isEmpty()) {
                // Non subito: il campo sta ancora notificando il suo cambiamento.
                Platform.runLater(this::restore);
            }
        }
    }

    /** Manda la conversazione mostrata così com'è e mostra la risposta mentre arriva. */
    private void request(ChatConversation conv) {
        String profileId = profileId();
        AiConfig cfg = AiSettings.load(app);
        String source = AiSettings.chatSource(cfg);
        ChatRequest req = conv.request(AiCalls.builder(), dialect(), toolsEnabled(cfg));
        render();
        streamText.setLength(0);
        streamNode = bubble(ChatMessage.Role.ASSISTANT);
        Label waiting = new Label(I18n.t("ai.sending"));
        waiting.getStyleClass().add("muted");
        streamNode.getChildren().add(waiting);
        messages.getChildren().add(streamNode);
        note.setText("");
        stop.setDisable(false);
        CompletableFuture<ChatReply> call = AiCalls.chat(app, cfg, req, chunk -> {
            if (streamNode == null) {
                return;
            }
            streamText.append(chunk);
            VBox node = streamNode;
            node.getChildren().setAll(roleLabel(ChatMessage.Role.ASSISTANT));
            node.getChildren().addAll(blocks(streamText.toString(), source));
        });
        running = call;
        asking = conv;
        refreshConfig();
        Fx.on(call, reply -> {
            finished();
            conv.add(reply.message().withSource(source));
            AiConversations.of(app).save(profileId);
            if (shows(conv)) {
                render();
                if (reply.truncated()) {
                    note.setText(Fx.message(new ExplainedAiException(Explanation.of(AiProblem.TOKEN_LIMIT))));
                }
            }
            restore();
        }, e -> {
            finished();
            boolean cancelled = e instanceof CancellationException;
            if (cancelled && !streamText.isEmpty()) {
                conv.add(ChatMessage.assistant(streamText + "\n\n[" + I18n.t("ai.chat.stopped") + "]")
                        .withSource(source));
            } else if (!conv.isEmpty() && conv.messages().getLast().role() == ChatMessage.Role.USER) {
                // Testo e immagini: gli esiti degli strumenti non sono una domanda da riscrivere.
                List<ChatPart> failed = conv.messages().getLast().parts().stream()
                        .filter(p -> p instanceof ChatPart.Text || p instanceof ChatPart.Image).toList();
                conv.removeLast();
                if (!failed.isEmpty()) {
                    keep(conv, failed);
                }
            }
            AiConversations.of(app).save(profileId);
            render();
            restore();
            note.setText(cancelled ? I18n.t("ai.cancelled") : "✗ " + Fx.message(e));
        });
    }

    private boolean shows(ChatConversation conv) {
        return conversation().orElse(null) == conv;
    }

    private void finished() {
        running = null;
        asking = null;
        streamNode = null;
        stop.setDisable(true);
        refreshConfig();
    }

    /** Ferma la risposta che sta arrivando. */
    public void stop() {
        CompletableFuture<ChatReply> f = running;
        if (f != null) {
            f.cancel(true);
        }
    }

    // ------------------------------------------------------------------ disegno

    private void render() {
        renderChips();
        messages.getChildren().clear();
        Optional<ChatConversation> conv = conversation();
        List<ChatMessage> list = conv.map(ChatConversation::messages).orElse(List.of());
        if (list.isEmpty()) {
            Label empty = new Label(I18n.t(conv.isEmpty() ? "ai.chat.opening" : "ai.chat.empty"));
            empty.setWrapText(true);
            empty.getStyleClass().add("muted");
            messages.getChildren().add(empty);
        }
        Map<String, ChatPart.ToolResult> results = new LinkedHashMap<>();
        for (ChatMessage m : list) {
            for (ChatPart p : m.parts()) {
                if (p instanceof ChatPart.ToolResult r) {
                    results.put(r.callId(), r);
                }
            }
        }
        for (int i = 0; i < list.size(); i++) {
            ChatMessage m = list.get(i);
            boolean last = i == list.size() - 1;
            messages.getChildren().add(node(m, last && running == null, results));
        }
        if (streamNode != null && conv.orElse(null) == asking) {
            messages.getChildren().add(streamNode);
        }
        refreshPreview();
    }

    private Node node(ChatMessage m, boolean interactive, Map<String, ChatPart.ToolResult> results) {
        if (m.role() == ChatMessage.Role.USER && !m.parts().isEmpty()
                && m.parts().stream().allMatch(ChatPart.ToolResult.class::isInstance)) {
            VBox box = new VBox(2);
            for (ChatPart p : m.parts()) {
                ChatPart.ToolResult r = (ChatPart.ToolResult) p;
                Label l = new Label((r.error() ? "✗ " : "✓ ") + r.name() + ": " + firstLine(r.content()));
                l.getStyleClass().add("muted");
                l.setWrapText(true);
                box.getChildren().add(l);
            }
            return box;
        }
        VBox box = bubble(m.role());
        for (ChatPart p : m.parts()) {
            switch (p) {
                case ChatPart.Text t -> {
                    if (m.role() == ChatMessage.Role.USER) {
                        Label l = new Label(t.text());
                        l.setWrapText(true);
                        box.getChildren().add(l);
                    } else {
                        box.getChildren().addAll(blocks(t.text(), m.source()));
                    }
                }
                case ChatPart.Image i -> box.getChildren().add(new Label("🖼 " + i.name()));
                case ChatPart.ToolCall c -> box.getChildren().add(results.containsKey(c.id())
                        ? toolDone(c, results.get(c.id()), m.source())
                        : interactive ? toolCard(c, m.source()) : toolLine(c));
                case ChatPart.ToolResult r -> box.getChildren().add(new Label("✓ " + r.name()));
            }
        }
        return box;
    }

    private VBox bubble(ChatMessage.Role role) {
        VBox box = new VBox(4);
        box.getStyleClass().addAll("ai-msg", role == ChatMessage.Role.USER ? "ai-msg-user" : "ai-msg-assistant");
        box.getChildren().add(roleLabel(role));
        return box;
    }

    private static Label roleLabel(ChatMessage.Role role) {
        Label who = new Label(role == ChatMessage.Role.USER ? I18n.t("ai.chat.you") : I18n.t("ai.chat.assistant"));
        who.getStyleClass().add("ai-role");
        return who;
    }

    /** Il testo della risposta: paragrafi e blocchi di codice con i loro pulsanti. */
    private List<Node> blocks(String text, String source) {
        List<Node> out = new ArrayList<>();
        for (MarkdownBlocks.Block b : MarkdownBlocks.parse(text)) {
            if (!b.code()) {
                Label l = new Label(b.text());
                l.setWrapText(true);
                l.setMinHeight(Region.USE_PREF_SIZE);
                out.add(l);
                continue;
            }
            out.add(codeBlock(b.text(), b.sql() && b.closed(), source));
        }
        return out;
    }

    private Node codeBlock(String code, boolean sql, String source) {
        TextArea area = new TextArea(code);
        area.setEditable(false);
        area.setWrapText(false);
        area.getStyleClass().addAll("output", "mono", "ai-code");
        area.setPrefRowCount(Math.max(1, Math.min(14, (int) code.lines().count())));
        Button copy = new Button(I18n.t("ai.chat.copy"));
        copy.getStyleClass().add("ai-copy");
        copy.setOnAction(e -> {
            ClipboardContent c = new ClipboardContent();
            c.putString(code);
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(c);
            note.setText(I18n.t("ai.chat.copied"));
        });
        HBox buttons = new HBox(6);
        if (sql) {
            Button insert = new Button(I18n.t("ai.chat.insert"));
            insert.getStyleClass().addAll("accent", "ai-insert");
            insert.setOnAction(e -> insertIntoEditor(code, source));
            buttons.getChildren().add(insert);
        }
        buttons.getChildren().add(copy);
        return new VBox(4, area, buttons);
    }

    /**
     * Inserisce una query nell'editor attivo, se è della stessa connessione,
     * altrimenti in un editor nuovo: segnata da un commento, mai eseguita.
     */
    public void insertIntoEditor(String sql) {
        insertIntoEditor(sql, "");
    }

    private void insertIntoEditor(String sql, String source) {
        Optional<ConnectionProfile> p = profile();
        Optional<SqlEditorTab> editor = host.editor().filter(e -> e.profile().map(ConnectionProfile::id)
                .equals(p.map(ConnectionProfile::id)));
        if (editor.isPresent()) {
            editor.get().insertStatement(GeneratedSql.mark(sql, source));
        } else {
            host.openEditor(p.orElse(null), GeneratedSql.insertion(sql, source, true));
        }
        note.setText(I18n.t("ai.inserted"));
    }

    // ------------------------------------------------------------------ strumenti

    private Node toolLine(ChatPart.ToolCall c) {
        Label l = new Label("⚙ " + c.name() + " " + c.inputJson());
        l.getStyleClass().add("muted");
        l.setWrapText(true);
        return l;
    }

    /** Una chiamata già decisa: che cosa chiedeva e l'esito; una proposta di query resta con i suoi pulsanti. */
    private Node toolDone(ChatPart.ToolCall c, ChatPart.ToolResult r, String source) {
        Label what = new Label((r.error() ? "✗ " : "✓ ") + c.name() + " " + c.inputJson());
        what.setWrapText(true);
        what.getStyleClass().add("muted");
        VBox card = new VBox(4, what);
        if (AgentTools.PROPOSE_QUERY.equals(c.name()) && !r.error()) {
            card.getChildren().add(result(c, r, source));
        }
        return card;
    }

    private Node toolCard(ChatPart.ToolCall c, String source) {
        JsonNode args = args(c.inputJson());
        String table = qualified(args.path("schema").asText(""), args.path("table").asText(""));
        Label what = new Label(switch (c.name()) {
            case AgentTools.DESCRIBE_TABLE -> I18n.t("ai.tool.describe", table);
            case AgentTools.SAMPLE_ROWS -> I18n.t("ai.tool.sample", limit(args), table);
            case AgentTools.PROPOSE_QUERY -> I18n.t("ai.tool.propose");
            default -> I18n.t("ai.tool.unknown", c.name());
        });
        what.setWrapText(true);
        VBox card = new VBox(6, what);
        card.getStyleClass().add("ai-tool");
        if (AgentTools.PROPOSE_QUERY.equals(c.name())) {
            String explanation = args.path("explanation").asText("");
            if (!explanation.isBlank()) {
                Label ex = new Label(explanation);
                ex.setWrapText(true);
                card.getChildren().add(ex);
            }
        }
        ChatPart.ToolResult done = toolResults.get(c.id());
        if (done != null) {
            card.getChildren().add(result(c, done, source));
            return card;
        }
        Button allow = new Button(I18n.t("ai.tool.allow"));
        allow.getStyleClass().addAll("accent", "ai-tool-allow");
        Button deny = new Button(I18n.t("ai.tool.deny"));
        deny.getStyleClass().add("ai-tool-deny");
        HBox buttons = new HBox(6, allow, deny);
        allow.setOnAction(e -> {
            allow.setDisable(true);
            deny.setDisable(true);
            runTool(c, args);
        });
        deny.setOnAction(e -> answered(conversation().orElse(null), c,
                new ChatPart.ToolResult(c.id(), c.name(), I18n.t("ai.tool.denied"), true)));
        card.getChildren().add(buttons);
        return card;
    }

    private Node result(ChatPart.ToolCall c, ChatPart.ToolResult r, String source) {
        if (AgentTools.PROPOSE_QUERY.equals(c.name()) && !r.error()) {
            return codeBlock(args(c.inputJson()).path("sql").asText(""), true, source);
        }
        TextArea area = new TextArea((r.error() ? "✗ " : "") + r.content());
        area.setEditable(false);
        area.setWrapText(true);
        area.setPrefRowCount(Math.max(2, Math.min(8, (int) r.content().lines().count() + 1)));
        area.getStyleClass().addAll("output", "mono");
        return area;
    }

    /** Esegue uno strumento consentito dall'utente. Nessuno esegue SQL scritto dal modello. */
    private void runTool(ChatPart.ToolCall c, JsonNode args) {
        Optional<ConnectionProfile> p = profile();
        ChatConversation conv = conversation().orElse(null);
        String dialect = dialect();
        String schema = args.path("schema").asText("");
        String table = args.path("table").asText("");
        CompletableFuture<String> out = switch (c.name()) {
            case AgentTools.DESCRIBE_TABLE -> p.isEmpty() || table.isBlank()
                    ? CompletableFuture.failedFuture(new IllegalArgumentException(I18n.t("ai.tool.noTable")))
                    : AiMeta.tableInfo(app, p.get(), schema, table).thenCombine(SchemaContexts.notes(app, p.get()),
                            (info, notes) -> ContextItem.table(dialect, SchemaContexts.table(p.get(), info, notes))
                                    .text());
            case AgentTools.SAMPLE_ROWS -> p.isEmpty() || table.isBlank()
                    ? CompletableFuture.failedFuture(new IllegalArgumentException(I18n.t("ai.tool.noTable")))
                    : sample(p.get(), schema, table, limit(args));
            case AgentTools.PROPOSE_QUERY -> CompletableFuture.completedFuture(
                    "The query was shown to the user, who may insert it into the editor. It was not executed.");
            default -> CompletableFuture.failedFuture(new IllegalArgumentException(I18n.t("ai.tool.unknown",
                    c.name())));
        };
        Fx.on(out, text -> answered(conv, c, new ChatPart.ToolResult(c.id(), c.name(), text, false)),
                e -> answered(conv, c, new ChatPart.ToolResult(c.id(), c.name(), Fx.message(e), true)));
    }

    private CompletableFuture<String> sample(ConnectionProfile p, String schema, String table, int limit) {
        DatabasePlugin plugin = AiMeta.plugin(app, p).orElse(null);
        if (plugin == null) {
            return CompletableFuture.failedFuture(new IllegalStateException(I18n.t("ai.noConnection")));
        }
        MetaNode node = AiMeta.tableNode(plugin, schema, table);
        var hidden = deer.client.app.admin.ProtectedRead.refusal(p);
        if (hidden.isPresent()) {
            return CompletableFuture.failedFuture(new IllegalStateException(hidden.get()));
        }
        String sql = plugin.previewQuery(node, limit);
        return AiMeta.metadata(app, p).thenCompose(md -> md.query(sql, limit))
                .thenApply(read -> deer.client.app.privacy.Masking.textRows(p,
                        schema.isBlank() ? table : schema + "." + table, read)).thenApply(rows -> {
            StringBuilder s = new StringBuilder(String.join(" | ", rows.columns()));
            for (List<String> r : rows.rows()) {
                s.append('\n');
                List<String> cells = new ArrayList<>();
                for (String v : r) {
                    String one = v == null ? "NULL" : v.replace('\n', ' ');
                    cells.add(one.length() > PromptBuilder.MAX_VALUE_CHARS
                            ? one.substring(0, PromptBuilder.MAX_VALUE_CHARS - 1) + "…" : one);
                }
                s.append(String.join(" | ", cells));
            }
            return s.toString();
        });
    }

    /** Un esito; quando tutte le chiamate della risposta ne hanno uno, gli esiti partono e la conversazione continua. */
    private void answered(ChatConversation conv, ChatPart.ToolCall c, ChatPart.ToolResult r) {
        if (conv == null || !shows(conv)) {
            // Nel frattempo si è passati a un'altra connessione: tornando, la chiamata si può ripetere.
            return;
        }
        toolResults.put(c.id(), r);
        List<ChatPart.ToolCall> pending = conv.pendingToolCalls();
        if (!pending.stream().allMatch(x -> toolResults.containsKey(x.id()))) {
            render();
            return;
        }
        List<ChatPart> results = new ArrayList<>();
        pending.forEach(x -> results.add(toolResults.get(x.id())));
        conv.add(new ChatMessage(ChatMessage.Role.USER, results));
        toolResults.clear();
        save();
        if (AiCalls.problem(app).isEmpty()) {
            request(conv);
        } else {
            render();
        }
    }

    /** Consente tutte le chiamate in attesa, come i loro pulsanti: per le prove. */
    public int allowPendingTools() {
        List<Button> buttons = new ArrayList<>();
        messages.lookupAll(".ai-tool-allow").forEach(n -> {
            if (n instanceof Button b && !b.isDisabled()) {
                buttons.add(b);
            }
        });
        buttons.forEach(Button::fire);
        return buttons.size();
    }

    /** I pulsanti «Inserisci nell'editor» mostrati, per le prove. */
    public List<Button> insertButtons() {
        List<Button> out = new ArrayList<>();
        messages.lookupAll(".ai-insert").forEach(n -> {
            if (n instanceof Button b) {
                out.add(b);
            }
        });
        return out;
    }

    /** I testi dei pulsanti mostrati nei messaggi, per le prove: non c'è mai «Esegui». */
    public List<String> messageButtons() {
        List<String> out = new ArrayList<>();
        messages.lookupAll(".button").forEach(n -> {
            if (n instanceof Button b) {
                out.add(b.getText());
            }
        });
        return out;
    }

    private static JsonNode args(String json) {
        try {
            JsonNode n = JSON.readTree(json);
            return n == null ? JSON.createObjectNode() : n;
        } catch (IOException e) {
            return JSON.createObjectNode();
        }
    }

    private static int limit(JsonNode args) {
        return Math.max(1, Math.min(AgentTools.MAX_SAMPLE_ROWS, args.path("limit").asInt(AgentTools.MAX_SAMPLE_ROWS)));
    }

    private static String qualified(String schema, String table) {
        return schema.isBlank() ? table : schema + "." + table;
    }

    private static String firstLine(String s) {
        String first = s == null ? "" : s.lines().findFirst().orElse("");
        return first.length() > 120 ? first.substring(0, 119) + "…" : first;
    }

    // ------------------------------------------------------------------ anteprima

    private void refreshPreview() {
        if (!previewPane.isExpanded()) {
            return;
        }
        preview.setText(PreviewLines.wrapped(previewText()));
    }

    /** Il testo esatto della prossima richiesta, con il messaggio scritto e le immagini allegate. */
    public String previewText() {
        ChatConversation conv = conversation().orElse(null);
        if (conv == null) {
            return I18n.t("ai.chat.opening");
        }
        ChatRequest base = conv.request(AiCalls.builder(), dialect(), toolsEnabled(AiSettings.load(app)));
        List<ChatMessage> msgs = new ArrayList<>(base.messages());
        List<ChatPart> parts = draft();
        if (!parts.isEmpty()) {
            msgs.add(new ChatMessage(ChatMessage.Role.USER, parts));
        }
        return new ChatRequest(base.system(), msgs, base.tools(), base.maxTokens()).preview();
    }

    /** Aggiorna la riga del provider, dopo le preferenze. */
    public void refresh() {
        refreshConfig();
        List<Optional<ConnectionProfile>> items = new ArrayList<>();
        items.add(Optional.empty());
        app.sqlConnections().forEach(p -> items.add(Optional.of(p)));
        Optional<ConnectionProfile> current = profile();
        connection.setItems(FXCollections.observableArrayList(items));
        connection.setValue(current.flatMap(this::known).map(Optional::of).orElse(Optional.empty()));
        check();
    }
}
