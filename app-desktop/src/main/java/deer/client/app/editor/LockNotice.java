package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.db.lock.LockBlock;
import deer.client.db.lock.LockRule;
import deer.client.db.lock.TableState;
import deer.client.engine.LockAdvisor;
import java.util.ArrayList;
import java.util.List;

/** Le parole dell'avviso sui blocchi, uguali in editor, progettista e confronto schemi. */
public final class LockNotice {
    private LockNotice() {}

    public static String text(LockAdvisor.Advice advice) {
        List<String> lines = new ArrayList<>();
        LockRule rule = advice.rule().orElse(null);
        if (rule == null) {
            lines.add(I18n.t("lock.unknown"));
        } else {
            String blocks = "lock.blocks." + rule.blocks().name();
            lines.add(I18n.t(blocks));
            String rewrite = rule.rewrites() == null ? "lock.rewrite.unknown"
                    : rule.rewrites() ? "lock.rewrite.yes" : "lock.rewrite.no";
            lines.add(I18n.t(rewrite));
        }
        TableState state = advice.state();
        List<String> missing = new ArrayList<>();
        if (state.bytes().isPresent()) {
            lines.add(I18n.t("lock.size", Math.max(1, state.bytes().getAsLong() / (1024 * 1024))));
        } else {
            missing.add(I18n.t("lock.missing.size"));
        }
        if (state.rows().isPresent()) {
            lines.add(I18n.t("lock.rows", state.rows().getAsLong()));
        } else {
            missing.add(I18n.t("lock.missing.rows"));
        }
        if (state.sessions().isPresent()) {
            lines.add(I18n.t("lock.sessions", state.sessions().getAsInt()));
        } else {
            missing.add(I18n.t("lock.missing.sessions"));
        }
        if (!missing.isEmpty()) {
            lines.add(I18n.t("lock.missing", String.join(", ", missing)));
        }
        if (advice.variant().isPresent()) {
            String limits = "lock.variant." + rule.variant().name();
            lines.add(I18n.t(limits));
        }
        if (advice.timeout().isPresent()) {
            lines.add(I18n.t("lock.timeout", LockAdvisor.WAIT_SECONDS));
        }
        if (rule != null) {
            lines.add(I18n.t("lock.reference", rule.reference()));
        }
        return String.join("\n", lines);
    }
}
