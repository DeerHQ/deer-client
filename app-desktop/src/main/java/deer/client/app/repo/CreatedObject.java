package deer.client.app.repo;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Dopo un CREATE eseguito nell'editor: se l'oggetto ha un file collegato, si propone di aggiornarlo. */
public final class CreatedObject {
    private static final String ID = "(\"(?:[^\"]|\"\")+\"|\\[[^\\]]+\\]|`[^`]+`|[\\p{L}\\p{N}_$#]+)";
    private static final Pattern CREATE = Pattern.compile("(?is)^(?:\\s|--[^\\n]*\\n|/\\*.*?\\*/)*"
            + "(?:create|alter)\\s+(?:or\\s+(?:replace|alter)\\s+)?"
            + "(?:(?:editionable|noneditionable|force)\\s+)*"
            + "(materialized\\s+view|view|procedure|proc|function|trigger|package(?:\\s+body)?)\\s+"
            + "(?:if\\s+not\\s+exists\\s+)?(?:" + ID + "\\s*\\.\\s*)?" + ID + ".*");

    /** Che cosa nomina l'istruzione; {@code schema} è {@code null} se non è scritto. */
    record Target(MetaKind kind, String schema, String name) {}

    private CreatedObject() {}

    static Optional<Target> parse(String sql) {
        Matcher m = CREATE.matcher(sql);
        if (!m.matches()) {
            return Optional.empty();
        }
        String type = m.group(1).toUpperCase(Locale.ROOT);
        MetaKind kind = type.startsWith("MATERIALIZED") ? MetaKind.MATERIALIZED_VIEW
                : type.startsWith("PACKAGE") ? MetaKind.PACKAGE
                : type.startsWith("PROC") ? MetaKind.PROCEDURE : MetaKind.valueOf(type);
        return Optional.of(new Target(kind, bare(m.group(2)), bare(m.group(3))));
    }

    private static String bare(String id) {
        return id == null || !"\"[`".contains(id.substring(0, 1)) ? id : id.substring(1, id.length() - 1);
    }

    /**
     * Da chiamare dal thread di JavaFX o no: legge catalogo e file in sottofondo. Senza un collegamento non
     * succede nulla.
     */
    public static void executed(AppContext app, ConnectionProfile profile, String sql, Consumer<String> log) {
        Target target = parse(sql).orElse(null);
        if (target == null) {
            return;
        }
        Fx.on(RepoViews.metadata(app, profile)
                .thenCompose(md -> md.search(target.name(), Set.of(target.kind()), 0))
                .thenComposeAsync(found -> RepoViews.background(app.background(), () -> {
                    var same = found.stream().filter(n -> n.name().equalsIgnoreCase(target.name())
                            && (target.schema() == null || target.schema().equalsIgnoreCase(n.schema()))).toList();
                    var links = new RepoLinks(app.platform().directories().data());
                    // Con omonimi in più schemi non si indovina quale sia.
                    if (same.isEmpty() || same.stream().map(MetaNode::distinctName).distinct().count() > 1) {
                        return null;
                    }
                    var folder = links.folder(profile, same.getFirst()).orElse(null);
                    return folder == null ? null : new Found(same.getFirst(),
                            WorkingMarks.read(folder, same.getFirst(), Instant.now()).orElse(null));
                }), app.background()), found -> {
                    if (found == null) {
                        return;
                    }
                    if (found.mark() != null) {
                        log.accept("⚠ " + I18n.t("repo.workingBy", found.mark().who(),
                                WorkingBanner.format(found.mark().until())));
                    }
                    new WorkingBanner(app, profile, found.node()).saved();
                }, e -> org.slf4j.LoggerFactory.getLogger(CreatedObject.class).warn("File collegato: {}",
                        e.getMessage()));
    }

    private record Found(MetaNode node, WorkingMarks.Mark mark) {}
}
