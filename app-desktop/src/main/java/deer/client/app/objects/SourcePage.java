package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.SqlHighlighter;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.PlainCodeArea;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.engine.MetadataService;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ToolBar;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.LineNumberFactory;

/**
 * La pagina Sorgente di una vista, procedura, funzione, trigger o package:
 * il testo della definizione, modificabile, con l'evidenziazione della
 * sintassi. «Salva» chiede al plugin le istruzioni che sostituiscono la
 * definizione ({@link DatabasePlugin#replaceSourceSql}), le mostra e le esegue
 * dopo la conferma; su una connessione in sola lettura «Salva» non c'è.
 */
final class SourcePage extends BorderPane {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final MetaNode node;
    private final DatabasePlugin plugin;
    private final Supplier<CompletableFuture<MetadataService>> metadata;
    private final Consumer<String> openSql;
    private final CodeArea code = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()), I18n.t("access.sourceCode"));
    private final Label state = new Label();
    private final Button save = Icons.with(new Button(I18n.t("objects.saveSource")), Icon.SAVE);
    private final Button reload = Icons.with(new Button(I18n.t("nav.refresh")), Icon.REFRESH);
    private String loaded = "";
    private DatabasePlugin.SourceDefinition definition = DatabasePlugin.SourceDefinition.of("");
    private boolean loading;
    /** Vero mentre si rilegge la definizione prima di salvare: il testo da salvare è già preso. */
    private boolean saving;

    SourcePage(AppContext app, ConnectionProfile profile, MetaNode node, DatabasePlugin plugin,
            Supplier<CompletableFuture<MetadataService>> metadata, Consumer<String> openSql) {
        this.app = app;
        this.profile = profile;
        this.node = node;
        this.plugin = plugin;
        this.metadata = metadata;
        this.openSql = openSql;
        getStyleClass().add("object-source");
        code.getStyleClass().add("sql-editor");
        code.setParagraphGraphicFactory(LineNumberFactory.get(code));
        code.setEditable(!profile.readOnly());
        code.textProperty().addListener((o, a, b) -> {
            if (!b.isEmpty()) {
                code.setStyleSpans(0, SqlHighlighter.highlight(b, plugin.flavor()));
            }
            updateState();
        });
        save.setOnAction(e -> save());
        save.setDisable(true);
        reload.setOnAction(e -> {
            if (!isDirty() || Fx.confirm(I18n.t("objects.sourceTitle"), I18n.t("objects.discardSource"))) {
                load();
            }
        });
        Button copy = Icons.with(new Button(I18n.t("results.copy")), Icon.COPY);
        copy.setOnAction(e -> {
            ClipboardContent c = new ClipboardContent();
            c.putString(code.getText());
            Clipboard.getSystemClipboard().setContent(c);
        });
        Button open = Icons.with(new Button(I18n.t("object.openInEditor")), Icon.SQL_EDITOR);
        open.setOnAction(e -> openSql.accept(code.getText()));
        state.getStyleClass().add("muted");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        ToolBar bar = new ToolBar(save, reload, copy, open, spacer, state);
        if (profile.readOnly()) {
            bar.getItems().remove(save);
        }
        setTop(bar);
        setCenter(new VirtualizedScrollPane<>(code));
    }

    /** Vero se il testo è diverso da quello letto dal database. */
    boolean isDirty() {
        return !loading && !code.getText().equals(loaded);
    }

    /** Legge la definizione dal database. */
    void load() {
        loading = true;
        code.replaceText("-- " + I18n.t("nav.loading"));
        Fx.on(metadata.get().thenCompose(md -> md.definition(node)), read -> {
            definition = read;
            String text = read.text();
            loaded = text == null ? "" : text.strip() + "\n";
            code.replaceText(loaded);
            code.moveTo(0);
            loading = false;
            updateState();
        }, e -> {
            loaded = SqlComment.text("✗ " + Fx.message(e));
            code.replaceText(loaded);
            loading = false;
            updateState();
        });
    }

    private void updateState() {
        boolean dirty = isDirty();
        save.setDisable(!dirty || saving);
        state.setText(dirty ? I18n.t("objects.sourceModified") : "");
    }

    private void save() {
        if (deer.client.app.readonly.ReadOnlyNotice.blocked("ddl")) {
            return;
        }
        String text = code.getText();
        String sql;
        try {
            sql = plugin.replaceSourceSql(node, text);
        } catch (IllegalArgumentException e) {
            Fx.error(I18n.t("objects.sourceTitle"), e);
            return;
        }
        if (!plugin.replacesSourceByDrop(node.kind())) {
            // Più definizioni insieme: tutto o niente, dove il motore lo permette.
            show(SqlActionDialog.Request.of(title(), header(), sql).whole(plugin.transactionalDdl()));
            return;
        }
        // Prima di togliere l'oggetto serve la definizione di adesso, per rimetterla se la nuova non si crea.
        // Se non si legge più (un salvataggio finito male l'ha tolta) resta quella caricata nella pagina.
        DatabasePlugin.SourceDefinition before = definition;
        saving(true);
        Fx.on(metadata.get().thenCompose(md -> md.definition(node)).exceptionally(e -> before), original -> {
            saving(false);
            DatabasePlugin.SourceSwap swap;
            try {
                swap = plugin.sourceSwap(node, text, original).orElseThrow();
            } catch (IllegalArgumentException e) {
                Fx.error(I18n.t("objects.sourceTitle"), e);
                return;
            }
            show(SqlActionDialog.Request.swap(title(), header(), swap));
        }, e -> {
            saving(false);
            Fx.error(I18n.t("objects.sourceTitle"), e);
        });
    }

    /** Durante l'attesa non si scrive, non si salva di nuovo e non si ricarica: si perderebbe ciò che cambia. */
    private void saving(boolean on) {
        saving = on;
        code.setEditable(!on && !profile.readOnly());
        reload.setDisable(on);
        updateState();
    }

    private String title() {
        return I18n.t("objects.sourceTitle");
    }

    private String header() {
        return I18n.t("objects.saveSourceHeader", node.qualifiedName());
    }

    private void show(SqlActionDialog.Request request) {
        SqlActionDialog.show(app, profile, request, openSql, this::load);
    }
}
