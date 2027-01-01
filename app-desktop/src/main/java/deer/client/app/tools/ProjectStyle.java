package deer.client.app.tools;

import com.fasterxml.jackson.databind.JsonNode;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.Settings;
import deer.client.app.features.SqlTemplate;
import deer.client.app.sqleditor.SnippetFiles;
import deer.client.app.sqleditor.WritingPreferences;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Le regole del linter, la formattazione e i frammenti (che sono anche i
 * modelli) scritti nel file di progetto: chi apre la cartella può adottarli.
 *
 * @param disabledRules le regole spente, o {@code null} se il file non ne parla
 * @param format la formattazione, o {@code null}
 * @param snippets i frammenti, anche nessuno
 */
public record ProjectStyle(List<String> disabledRules, Settings.Format format, List<SqlTemplate> snippets) {

    static ProjectStyle read(JsonNode root) {
        List<String> rules = null;
        if (root.path("disabledRules").isArray()) {
            rules = new ArrayList<>();
            for (JsonNode n : root.get("disabledRules")) {
                rules.add(n.asText());
            }
        }
        JsonNode f = root.path("format");
        Settings.Format format = null;
        if (f.isObject()) {
            Settings.Format d = Settings.Format.defaults();
            format = new Settings.Format(f.path("uppercaseKeywords").asBoolean(true), f.path("indent").asInt(d.indent()),
                    f.path("leadingCommas").asBoolean(d.leadingCommas()),
                    f.path("keywordCase").asText(d.keywordCase()), f.path("identifierCase").asText(d.identifierCase()),
                    f.path("useTabs").asBoolean(d.useTabs()), f.path("maxLineLength").asInt(d.maxLineLength()),
                    f.path("conditionsOnNewLine").asBoolean(d.conditionsOnNewLine()),
                    f.path("indentJoins").asBoolean(d.indentJoins()),
                    f.path("caseOnly").asBoolean(d.caseOnly()),
                    f.path("alignParameters").asBoolean(d.alignParameters()),
                    f.path("alignAssignments").asBoolean(d.alignAssignments()));
        }
        List<SqlTemplate> snippets = new ArrayList<>();
        for (JsonNode n : root.path("snippets")) {
            if (!n.path("name").asText("").isBlank()) {
                snippets.add(new SqlTemplate(n.path("name").asText(), n.path("description").asText(""),
                        n.path("text").asText("")));
            }
        }
        return new ProjectStyle(rules, format, List.copyOf(snippets));
    }

    boolean empty() {
        return disabledRules == null && format == null && snippets.isEmpty();
    }

    /** Chiede se adottarli e li applica. Sul thread JavaFX. */
    void offer(AppContext app) {
        if (empty() || !Fx.confirm(I18n.t("project.title"), I18n.t("project.useStyle"))) {
            return;
        }
        if (format != null) {
            app.updateSettings(app.settings().withFormat(format));
        }
        var config = app.platform().directories().config();
        if (disabledRules != null) {
            WritingPreferences now = WritingPreferences.load(config);
            WritingPreferences next = new WritingPreferences(now.analysis(), now.lint(), disabledRules,
                    now.acceptKeys(), now.vim(), now.codeLens(), now.tabLayout()).normalized();
            WritingPreferences.use(next);
            WritingPreferences.save(app.writes(), config, next);
        }
        if (!snippets.isEmpty()) {
            var templates = app.templates();
            templates.setAll(SnippetFiles.merge(templates.all(), snippets));
            java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {
                    templates.save();
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }, app.background()).exceptionally(e -> {
                Fx.later(() -> Fx.error(I18n.t("project.title"), e));
                return null;
            });
        }
    }
}
