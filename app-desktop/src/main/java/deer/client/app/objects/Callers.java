package deer.client.app.objects;

import deer.client.analysis.calls.CallMap;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.MetadataService;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/** Chi usa una routine, detto prima di cambiarne il nome o la firma. */
final class Callers {
    private static final int LIMIT = 100;
    private static final int SHOWN = 20;

    private Callers() {}

    static boolean routine(MetaNode node) {
        return node.kind() == MetaKind.PROCEDURE || node.kind() == MetaKind.FUNCTION;
    }

    /** Il testo da aggiungere all'intestazione della conferma; non fallisce mai: dice ciò che non sa. */
    static CompletableFuture<String> describe(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            MetaNode node) {
        if (plugin.dependenciesQuery().isEmpty() || !plugin.readsRoutineDependencies()) {
            return CompletableFuture.completedFuture(I18n.t("calls.noRoutines"));
        }
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                MetadataService md = s.metadata();
                return CallMap.users(node, md::dependencies, LIMIT);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }).thenApply(Callers::text).exceptionally(e -> I18n.t("calls.callersFailed", Fx.message(e)));
    }

    private static String text(CallMap.Users users) {
        if (users.objects().isEmpty()) {
            return I18n.t("calls.noCallers");
        }
        String names = users.objects().stream().limit(SHOWN).map(MetaNode::qualifiedName)
                .collect(Collectors.joining("\n"));
        if (users.truncated() || users.objects().size() > SHOWN) {
            names += "\n…";
        }
        return I18n.t("calls.callers") + "\n" + names;
    }
}
