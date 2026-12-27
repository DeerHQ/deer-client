package deer.client.app.ai;

import deer.client.ai.AiPrompt;
import deer.client.ai.PromptBuilder;
import deer.client.ai.ReplyParser;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.objects.SqlActionDialog;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.DependencyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ReferenceDef;
import deer.client.engine.MetadataService;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * «Descrivi con l'AI» dal navigator: spiega una tabella, una vista o una
 * routine dal suo DDL e dai suoi riferimenti. Il DDL non contiene righe. La
 * prima frase della risposta si può salvare come {@code COMMENT}
 * dell'oggetto, attraverso l'anteprima dell'SQL e la conferma di sempre.
 */
public final class AiDescribe {
    /** I riferimenti al massimo mandati. */
    static final int MAX_REFERENCES = 40;
    /** La lunghezza massima del commento proposto. */
    static final int MAX_COMMENT = 500;

    private AiDescribe() {}

    /** Vero per gli oggetti che si possono descrivere. */
    public static boolean describable(MetaKind kind) {
        return switch (kind) {
            case TABLE, VIEW, MATERIALIZED_VIEW, PROCEDURE, FUNCTION -> true;
            default -> false;
        };
    }

    /** Il DDL e i riferimenti, letti sul thread dei metadati. */
    record Material(String ddl, String references) {}

    /** Legge DDL e riferimenti dell'oggetto. */
    static CompletableFuture<Material> load(MetadataService md, MetaNode node) {
        CompletableFuture<String> ddl = md.ddl(node);
        boolean table = node.kind() == MetaKind.TABLE;
        CompletableFuture<List<ReferenceDef>> refs = table ? md.references(node).exceptionally(e -> List.of())
                : CompletableFuture.completedFuture(List.of());
        CompletableFuture<List<DependencyDef>> deps = md.dependencies(node).exceptionally(e -> List.of());
        return refs.thenCombine(deps, AiDescribe::references).thenCombine(ddl, (r, d) -> new Material(d, r));
    }

    /** I riferimenti in righe: chi punta alla tabella e da che cosa dipende l'oggetto. */
    static String references(List<ReferenceDef> refs, List<DependencyDef> deps) {
        List<String> lines = new ArrayList<>();
        for (ReferenceDef r : refs) {
            lines.add("referenced by " + qualified(r.schema(), r.table()) + " (foreign key "
                    + r.key().name() + ")");
        }
        for (DependencyDef d : deps) {
            lines.add((d.usedBy() ? "used by " : "uses ") + d.type().toLowerCase(java.util.Locale.ROOT) + " "
                    + qualified(d.schema(), d.name()));
        }
        return String.join("\n", lines.size() > MAX_REFERENCES ? lines.subList(0, MAX_REFERENCES) : lines);
    }

    private static String qualified(String schema, String name) {
        return schema == null || schema.isBlank() ? name : schema + "." + name;
    }

    /**
     * Il commento da proporre: la prima frase della risposta, senza
     * formattazione, al massimo {@value #MAX_COMMENT} caratteri.
     */
    static String comment(String reply) {
        String text = ReplyParser.explanation(reply == null ? "" : reply).strip();
        String first = text.lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).findFirst()
                .orElse("");
        first = first.replace("**", "").replace("`", "");
        int dot = first.indexOf(". ");
        if (dot > 0) {
            first = first.substring(0, dot + 1);
        }
        return first.length() > MAX_COMMENT ? first.substring(0, MAX_COMMENT - 1) + "…" : first;
    }

    /**
     * Apre la richiesta: legge il DDL, poi mostra che cosa parte e aspetta
     * «Invia».
     *
     * @return la finestra, quando è aperta
     */
    public static CompletableFuture<AiRequestDialog> show(AppContext app, ConnectionProfile profile, MetaNode node) {
        Optional<DatabasePlugin> plugin = AiMeta.plugin(app, profile);
        String dialect = AiMeta.dialect(app, profile);
        CompletableFuture<AiRequestDialog> opened = new CompletableFuture<>();
        Fx.on(AiMeta.metadata(app, profile).thenCompose(md -> load(md, node)),
                m -> opened.complete(open(app, profile, node, plugin, dialect, m)),
                e -> {
                    Fx.error(I18n.t("ai.describe.title"), e);
                    opened.completeExceptionally(e);
                });
        return opened;
    }

    static AiRequestDialog open(AppContext app, ConnectionProfile profile, MetaNode node,
            Optional<DatabasePlugin> plugin, String dialect, Material m) {
        PromptBuilder builder = AiCalls.builder();
        AiPrompt prompt = builder.describeObject(dialect, node.kind().name(), node.qualifiedName(), m.ddl(),
                m.references());
        List<AiRequestDialog.Action> actions = new ArrayList<>();
        boolean commentable = plugin.flatMap(p -> p.commentSql(node, "x")).isPresent();
        if (commentable) {
            actions.add(new AiRequestDialog.Action(I18n.t("ai.describe.saveComment"), reply -> {
                String sql = plugin.get().commentSql(node, comment(reply)).orElseThrow();
                SqlActionDialog.show(app, profile, SqlActionDialog.Request.of(I18n.t("ai.describe.commentTitle"),
                        I18n.t("ai.describe.commentHeader", node.qualifiedName()), sql), null, () -> { });
            }, false));
        }
        return AiRequestDialog.show(app, I18n.t("ai.describe.title"), I18n.t("ai.describe.header",
                node.qualifiedName()), prompt, actions);
    }
}
