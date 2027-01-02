package deer.client.app.help;

import static java.util.Map.entry;

import deer.client.app.I18n;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Quale sezione del manuale apre F1 o «?»: dal nodo col fuoco, risalendo,
 * il primo argomento dato con {@link #tag(Node, HelpTopic)} o legato alla
 * classe del pannello; poi quello dato alla finestra; poi quello del titolo
 * della finestra, confrontato con i testi di {@link #TITLES}; per un avviso
 * d'errore, i problemi comuni. Così ogni dialogo trova la sua pagina senza
 * che il dialogo cambi.
 */
public final class HelpContext {
    private static final Object KEY = HelpTopic.class;

    /**
     * I titoli delle finestre (chiavi dei testi) e la sezione che aprono.
     * {@code HelpTopicTest} controlla che ogni titolo scritto nel codice sia
     * qui o in {@link #NO_TOPIC}.
     */
    static final Map<String, HelpTopic> TITLES = Map.ofEntries(
            entry("palette.title", HelpTopic.WINDOW),
            entry("habits.title", HelpTopic.WINDOW),
            entry("form.design.window", HelpTopic.SAVED_TASKS),
            entry("print.windowTitle", HelpTopic.WINDOW),
            entry("quickfix.preview.title", HelpTopic.EDITOR),
            entry("quickfix.rename.title", HelpTopic.EDITOR),
            entry("objects.realignSequence", HelpTopic.OBJECT_EDIT),
            entry("simulation.settings.title", HelpTopic.SIMULATION),
            entry("menu.simulation", HelpTopic.SIMULATION),
            entry("simulation.reset", HelpTopic.SIMULATION),
            entry("profile.title", HelpTopic.PROFILE_SYNC),
            entry("nosql.conn.title", HelpTopic.NOSQL),
            entry("nosql.confirm.dangerTitle", HelpTopic.NOSQL),
            entry("nosql.doc.createIndex", HelpTopic.NOSQL),
            entry("nosql.doc.export", HelpTopic.NOSQL),
            entry("nosql.kv.newKey", HelpTopic.NOSQL),
            entry("proj.title", HelpTopic.DATABASE_PROJECTS),
            entry("model.title", HelpTopic.MODEL),
            entry("model.ddl.title", HelpTopic.MODEL),
            entry("model.ddl.runTitle", HelpTopic.MODEL),
            entry("model.compare.title", HelpTopic.MODEL),
            entry("invalid.title", HelpTopic.NAVIGATOR),
            entry("invalid.recompile", HelpTopic.NAVIGATOR),
            entry("textsearch.title", HelpTopic.TEXT_SEARCH),
            entry("textsearch.new", HelpTopic.TEXT_SEARCH),
            entry("textsearch.edit", HelpTopic.TEXT_SEARCH),
            entry("textsearch.try", HelpTopic.TEXT_SEARCH),
            entry("textsearch.drop", HelpTopic.TEXT_SEARCH),
            entry("textsearch.populate", HelpTopic.TEXT_SEARCH),
            entry("textsearch.newCatalog", HelpTopic.TEXT_SEARCH),
            entry("textsearch.dropCatalog", HelpTopic.TEXT_SEARCH),
            entry("specialindex.title", HelpTopic.TEXT_SEARCH),
            entry("notes.title", HelpTopic.NOTES),
            entry("routine.title", HelpTopic.ROUTINE),
            entry("notes.commentTitle", HelpTopic.NOTES),
            entry("notebook.close.title", HelpTopic.NOTEBOOK),
            entry("anonymize.title", HelpTopic.ANONYMIZE),
            entry("anonymize.confirm.title", HelpTopic.ANONYMIZE),
            entry("quality.title", HelpTopic.QUALITY),
            entry("advisor.title", HelpTopic.ADVISOR),
            entry("queryhistory.title", HelpTopic.QUERY_HISTORY),
            entry("debug.title", HelpTopic.OBJECT_PAGES),
            entry("advisor.missing.title", HelpTopic.ADVISOR),
            entry("admin.analysis.title", HelpTopic.ADVISOR),
            entry("admin.effect.title", HelpTopic.ADVISOR),
            entry("admin.prova.title", HelpTopic.ADVISOR),
            entry("admin.group.title", HelpTopic.ADVISOR),
            entry("qhist.title", HelpTopic.SERVER_QUERY_HISTORY),
            entry("qhist.set.title", HelpTopic.SERVER_QUERY_HISTORY),
            entry("qhist.clear", HelpTopic.SERVER_QUERY_HISTORY),
            entry("quality.set.new", HelpTopic.QUALITY),
            entry("conntable.title", HelpTopic.NEW_CONNECTION),
            entry("report.title", HelpTopic.SAVED_TASKS),
            entry("conn.title", HelpTopic.NEW_CONNECTION),
            entry("conn.driverChooser.title", HelpTopic.NEW_CONNECTION),
            entry("conn.fromLdap", HelpTopic.NEW_CONNECTION),
            entry("conn.fromWallet", HelpTopic.NEW_CONNECTION),
            entry("conn.cmd.confirmTitle", HelpTopic.NEW_CONNECTION),
            entry("discovery.title", HelpTopic.NEW_CONNECTION),
            entry("driver.downloading", HelpTopic.DRIVERS),
            entry("driver.title", HelpTopic.DRIVERS),
            entry("tools.drivers.title", HelpTopic.DRIVERS),
            entry("password.title", HelpTopic.PASSWORDS),
            entry("conn.expired.title", HelpTopic.PASSWORDS),
            entry("mp.title", HelpTopic.SECRETS),
            entry("mp.unlock.title", HelpTopic.SECRETS),
            entry("conn.jump.title", HelpTopic.NETWORK),
            entry("net.title", HelpTopic.NETWORK),
            entry("ssh.hostKey.title", HelpTopic.NETWORK),
            entry("project.title", HelpTopic.FOLDERS),
            entry("conn.import.title", HelpTopic.FOLDERS),
            entry("importTool.title", HelpTopic.FOLDERS),
            entry("found.passwords.title", HelpTopic.FOLDERS),
            entry("prefs.title", HelpTopic.THEME_LANGUAGE),
            entry("toolbar.title", HelpTopic.WINDOW),
            entry("props.title", HelpTopic.WINDOW),
            entry("tasks.title", HelpTopic.WINDOW),
            entry("tips.title", HelpTopic.HELP),
            entry("help.title", HelpTopic.HELP),
            entry("firstrun.title", HelpTopic.START),
            entry("intro.title", HelpTopic.START),
            entry("objects.filterTitle", HelpTopic.NAVIGATOR),
            entry("objects.sourceTitle", HelpTopic.OBJECT_EDIT),
            entry("grid.vkey.title", HelpTopic.OBJECT_PAGES),
            entry("er.edit.relationTitle", HelpTopic.ER_DIAGRAM),
            entry("er.edit.ddlTitle", HelpTopic.ER_DIAGRAM),
            entry("features.search.title", HelpTopic.SEARCH),
            entry("sourceSearch.title", HelpTopic.SEARCH),
            entry("tools.search.title", HelpTopic.SEARCH),
            entry("everywhere.title", HelpTopic.SEARCH),
            entry("history.title", HelpTopic.HISTORY),
            entry("restore.title", HelpTopic.HISTORY),
            entry("restore.action", HelpTopic.HISTORY),
            entry("editor.unsaved.title", HelpTopic.HISTORY),
            entry("favorites.title", HelpTopic.HISTORY),
            entry("favorites.edit.title", HelpTopic.HISTORY),
            entry("writing.diff.title", HelpTopic.HISTORY),
            entry("filediff.title", HelpTopic.HISTORY),
            entry("filediff.first", HelpTopic.HISTORY),
            entry("filediff.second", HelpTopic.HISTORY),
            entry("encoding.reopen", HelpTopic.HISTORY),
            entry("session.title", HelpTopic.HISTORY),
            entry("tools.manage", HelpTopic.RUN),
            entry("tabs.rename", HelpTopic.HISTORY),
            entry("versions.title", HelpTopic.HISTORY),
            entry("searchFiles.title", HelpTopic.HISTORY),
            entry("formatFiles.title", HelpTopic.FORMAT),
            entry("prefs.formatProfile", HelpTopic.FORMAT),
            entry("git.commit", HelpTopic.HISTORY),
            entry("repo.clone", HelpTopic.HISTORY),
            entry("repo.clone.parent", HelpTopic.HISTORY),
            entry("repo.chooseFolder", HelpTopic.HISTORY),
            entry("repo.init", HelpTopic.HISTORY),
            entry("repo.switch", HelpTopic.HISTORY),
            entry("repo.history", HelpTopic.HISTORY),
            entry("repo.historyTitle", HelpTopic.HISTORY),
            entry("repo.mergeFiles", HelpTopic.HISTORY),
            entry("repo.merge.title", HelpTopic.HISTORY),
            entry("repo.schemaTitle", HelpTopic.HISTORY),
            entry("repo.compareTitle", HelpTopic.HISTORY),
            entry("repo.toFile", HelpTopic.HISTORY),
            entry("repo.toDatabase", HelpTopic.HISTORY),
            entry("repo.updateFile", HelpTopic.HISTORY),
            entry("repo.working", HelpTopic.HISTORY),
            entry("params.title", HelpTopic.PARAMETERS),
            entry("gestures.template.fill", HelpTopic.PARAMETERS),
            entry("gestures.wrap", HelpTopic.FIND_REPLACE),
            entry("gestures.macro.replay", HelpTopic.FIND_REPLACE),
            entry("gestures.macro.save", HelpTopic.FIND_REPLACE),
            entry("gestures.macro.saved", HelpTopic.FIND_REPLACE),
            entry("gestures.aliases", HelpTopic.EDITOR),
            entry("gestures.library", HelpTopic.PARAMETERS),
            entry("refactor.preview", HelpTopic.EDITOR),
            entry("exec.syntaxCheck.title", HelpTopic.EDITOR),
            entry("exec.repeat.title", HelpTopic.RUN),
            entry("exec.plan.compareTitle", HelpTopic.PLAN),
            entry("exec.plan.open", HelpTopic.PLAN),
            entry("exec.plan.cached", HelpTopic.PLAN),
            entry("stats.title", HelpTopic.PLAN),
            entry("exec.plan.save", HelpTopic.PLAN),
            entry("plan.live.title", HelpTopic.PLAN),
            entry("plan.diagram.export", HelpTopic.PLAN),
            entry("ai.variants.title", HelpTopic.ADVISOR),
            entry("ai.trial.title", HelpTopic.ADVISOR),
            entry("sqleditor.goToLine", HelpTopic.FIND_REPLACE),
            entry("features.templates.title", HelpTopic.TEMPLATES),
            entry("grid.bulk.title", HelpTopic.EDIT_ROWS),
            entry("grid.type.editList", HelpTopic.EDIT_ROWS),
            entry("grid.type.editInterval", HelpTopic.EDIT_ROWS),
            entry("data.showSql", HelpTopic.EDIT_ROWS),
            entry("cascade.title", HelpTopic.EDIT_ROWS),
            entry("grid.compare.keysTitle", HelpTopic.VALUES),
            entry("grid.dict.title", HelpTopic.VALUES),
            entry("grid.profile.title", HelpTopic.VALUES),
            entry("grid.format.title", HelpTopic.COLORS),
            entry("results.exportMenu", HelpTopic.EXPORT),
            entry("sqleditor.exportFromQuery", HelpTopic.EXPORT),
            entry("parquet.title", HelpTopic.EXPORT),
            entry("import.title", HelpTopic.IMPORT),
            entry("paste.title", HelpTopic.IMPORT),
            entry("paste.fileTitle", HelpTopic.IMPORT),
            entry("paste.map.title", HelpTopic.IMPORT),
            entry("federation.new", HelpTopic.IMPORT),
            entry("federation.import", HelpTopic.IMPORT),
            entry("federation.copies", HelpTopic.IMPORT),
            entry("tx.pending.title", HelpTopic.PENDING_TRANSACTIONS),
            entry("pending.title", HelpTopic.PENDING_TRANSACTIONS),
            entry("tools.tx.title", HelpTopic.TRANSACTIONS),
            entry("tools.copy.title", HelpTopic.COPY_TABLES),
            entry("tools.export.title", HelpTopic.COPY_TABLES),
            entry("copyTable.title", HelpTopic.COPY_TABLES),
            entry("tools.tasks.title", HelpTopic.SAVED_TASKS),
            entry("sched.title", HelpTopic.SAVED_TASKS),
            entry("sched.new", HelpTopic.SAVED_TASKS),
            entry("sched.edit", HelpTopic.SAVED_TASKS),
            entry("comp.new", HelpTopic.SAVED_TASKS),
            entry("comp.edit", HelpTopic.SAVED_TASKS),
            entry("comp.step", HelpTopic.SAVED_TASKS),
            entry("osjob.title", HelpTopic.SAVED_TASKS),
            entry("tools.script.title", HelpTopic.SCRIPT_FILE),
            entry("tools.backup.title", HelpTopic.BACKUP),
            entry("tools.restore.title", HelpTopic.BACKUP),
            entry("backup.server.title", HelpTopic.BACKUP),
            entry("backup.pump.title", HelpTopic.BACKUP),
            entry("dbrestore.title", HelpTopic.BACKUP),
            entry("tools.locks.title", HelpTopic.SESSIONS),
            entry("blocking.chain.title", HelpTopic.SESSIONS),
            entry("deadlock.title", HelpTopic.DEADLOCKS),
            entry("events.title", HelpTopic.SERVER_EVENTS),
            entry("events.new.title", HelpTopic.SERVER_EVENTS),
            entry("events.edit.title", HelpTopic.SERVER_EVENTS),
            entry("events.run.title", HelpTopic.SERVER_EVENTS),
            entry("events.stop.title", HelpTopic.SERVER_EVENTS),
            entry("events.delete.title", HelpTopic.SERVER_EVENTS),
            entry("events.script.title", HelpTopic.SERVER_EVENTS),
            entry("events.title.short", HelpTopic.SERVER_EVENTS),
            entry("tools.dashboard.title", HelpTopic.SESSIONS),
            entry("health.title", HelpTopic.SESSIONS),
            entry("admin.keys.title", HelpTopic.ENCRYPTION),
            entry("catalog.title", HelpTopic.SESSIONS),
            entry("reports.title", HelpTopic.SESSIONS),
            entry("reports.editTitle", HelpTopic.SESSIONS),
            entry("analytics.title", HelpTopic.SESSIONS),
            entry("analytics.confirm.title", HelpTopic.SESSIONS),
            entry("analytics.role.edit", HelpTopic.SESSIONS),
            entry("catalog.preview.title", HelpTopic.SESSIONS),
            entry("cloud.confirm", HelpTopic.SESSIONS),
            entry("cloud.title", HelpTopic.SESSIONS),
            entry("admin.window.title", HelpTopic.SESSIONS),
            entry("admin.perm.title", HelpTopic.SESSIONS),
            entry("admin.space.title", HelpTopic.SESSIONS),
            entry("admin.space.script", HelpTopic.SESSIONS),
            entry("plans.note.title", HelpTopic.SERVER_PLANS),
            entry("perf.title", HelpTopic.SESSIONS),
            entry("perf.baseline", HelpTopic.SESSIONS),
            entry("perf.license.title", HelpTopic.SESSIONS),
            entry("instance.window.title", HelpTopic.INSTANCE),
            entry("panel.window.title", HelpTopic.INSTANCE),
            entry("filestore.title", HelpTopic.SERVER_TOOLS),
            entry("policy.evaluate", HelpTopic.SERVER_TOOLS),
            entry("policy.preview", HelpTopic.SERVER_TOOLS),
            entry("network.window.title", HelpTopic.INSTANCE),
            entry("obfuscate.window.title", HelpTopic.INSTANCE),
            entry("system.window.title", HelpTopic.INSTANCE),
            entry("system.trend", HelpTopic.INSTANCE),
            entry("system.crontab", HelpTopic.INSTANCE),
            entry("rest.title", HelpTopic.INSTANCE),
            entry("admin.maintenance.title", HelpTopic.SESSIONS),
            entry("jobs.title", HelpTopic.SESSIONS),
            entry("jobs.objects.title", HelpTopic.SESSIONS),
            entry("jobs.form.title", HelpTopic.SESSIONS),
            entry("jobs.startFrom", HelpTopic.SESSIONS),
            entry("jobs.sharedTitle", HelpTopic.SESSIONS),
            entry("upkeep.title", HelpTopic.SESSIONS),
            entry("dbadmin.title", HelpTopic.SESSIONS),
            entry("dbadmin.run.title", HelpTopic.SESSIONS),
            entry("admin.repl.dropTitle", HelpTopic.SESSIONS),
            entry("admin.indexes.runTitle", HelpTopic.SESSIONS),
            entry("trace.title", HelpTopic.SESSIONS),
            entry("lineage.title", HelpTopic.LINEAGE),
            entry("calls.title", HelpTopic.CALL_MAP),
            entry("map.title", HelpTopic.ANALYSIS),
            entry("join.title", HelpTopic.ANALYSIS),
            entry("impact.titleTable", HelpTopic.ANALYSIS),
            entry("impact.titleColumn", HelpTopic.ANALYSIS),
            entry("growth.title", HelpTopic.ANALYSIS),
            entry("growth.pick", HelpTopic.ANALYSIS),
            entry("builder.fromSql", HelpTopic.QUERY_BUILDER),
            entry("builder.subquery", HelpTopic.QUERY_BUILDER),
            entry("builder.view", HelpTopic.QUERY_BUILDER),
            entry("builder.change", HelpTopic.QUERY_BUILDER),
            entry("grid.pivot.drillTitle", HelpTopic.VALUES),
            entry("datacompare.title", HelpTopic.DATA_COMPARE),
            entry("recovery.title", HelpTopic.RECOVERY),
            entry("recyclebin.title", HelpTopic.RECOVERY),
            entry("recovery.redo", HelpTopic.RECOVERY),
            entry("routinetest.title", HelpTopic.ROUTINE_TESTS),
            entry("routinetest.choose", HelpTopic.ROUTINE_TESTS),
            entry("routineprofile.suites", HelpTopic.ROUTINE_TESTS),
            entry("routinetest.secretValue", HelpTopic.ROUTINE_TESTS),
            entry("datasets.title", HelpTopic.DATA_COMPARE),
            entry("load.title", HelpTopic.LOAD_TEST),
            entry("load.ready", HelpTopic.LOAD_TEST),
            entry("size.title", HelpTopic.SIZE_ESTIMATE),
            entry("scan.title", HelpTopic.CODE_QUERIES),
            entry("replay.title", HelpTopic.LOAD_TEST),
            entry("multi.title", HelpTopic.MULTI_RUN),
            entry("why.title", HelpTopic.PLAN),
            entry("group.title", HelpTopic.MULTI_RUN),
            entry("groupScript.title", HelpTopic.MULTI_RUN),
            entry("datacompare.scriptTitle", HelpTopic.DATA_COMPARE),
            entry("dash.title", HelpTopic.DASHBOARDS),
            entry("dash.new", HelpTopic.DASHBOARDS),
            entry("dash.tile.new", HelpTopic.DASHBOARDS),
            entry("dash.tile.edit", HelpTopic.DASHBOARDS),
            entry("compare.migration", HelpTopic.SCHEMA_COMPARE),
            entry("mock.title", HelpTopic.TOOLS),
            entry("mock.script", HelpTopic.TOOLS),
            entry("linkedmock.title", HelpTopic.TOOLS),
            entry("linkedmock.generators", HelpTopic.TOOLS),
            entry("linked.title", HelpTopic.DATA_COMPARE),
            entry("doc.title", HelpTopic.TOOLS),
            entry("script.title", HelpTopic.TOOLS),
            entry("dbcopy.title", HelpTopic.TOOLS),
            entry("folderlist.title", HelpTopic.TOOLS),
            entry("script.object.createAs", HelpTopic.TOOLS),
            entry("review.title", HelpTopic.CODE_REVIEW),
            entry("ai.title", HelpTopic.AI_GENERATE),
            entry("ai.preview", HelpTopic.AI_GENERATE),
            entry("ai.describe.commentTitle", HelpTopic.AI_DESCRIBE),
            entry("mcp.confirm.title", HelpTopic.MCP),
            entry("masking.title", HelpTopic.SECURITY),
            entry("sensitive.title", HelpTopic.SECURITY),
            entry("masking.exportTitle", HelpTopic.SECURITY),
            entry("tools.plugins.title", HelpTopic.PLUGINS),
            entry("updates.title", HelpTopic.UPDATES),
            entry("shortcuts.title", HelpTopic.SHORTCUTS),
            entry("shortcuts.change", HelpTopic.SHORTCUTS),
            entry("errorlog.title", HelpTopic.TROUBLESHOOTING),
            entry("app.unexpected", HelpTopic.TROUBLESHOOTING));

    /** Titoli a cui non si associa una sezione tramite il testo della finestra. */
    static final Set<String> NO_TOPIC = Set.of("ai.chat.attachImage", "ai.chat.attachFile", "grid.chart.png",
            "grid.pivot.csv", "grid.pivot.excel", "grid.pivot.save", "grid.pivot.open", "grid.value.saveFile", "grid.value.loadFile", "diag.saveTitle", "diag.perfSaveTitle",
            "discovery.chooseFolder",
            "datafiles.openFiles", "datafiles.openFolder", "widgets.er.exportTitle",
            // Scelte di file e titoli troppo generici («File», «Rinomina…»), che
            // altrimenti porterebbero all'argomento sbagliato in altre finestre.
            "anonymize.target.path", "model.ddl.saveSql", "notebook.open", "notebook.save", "nosql.kv.rename", "quality.folder.choose",
            "model.compare.apply",
            // Il pannello AI ha lo stesso titolo dell'assistente e dichiara il suo argomento.
            "ai.chat.title");

    /** I pannelli della finestra principale e le schede, per classe. */
    private static final Map<Class<?>, HelpTopic> PANELS = Map.ofEntries(
            entry(deer.client.app.navigator.NavigatorPane.class, HelpTopic.NAVIGATOR),
            entry(deer.client.app.shell.ScriptsPane.class, HelpTopic.HISTORY),
            entry(deer.client.app.shell.HomePage.class, HelpTopic.WINDOW),
            entry(deer.client.app.editor.ResultsView.class, HelpTopic.RESULTS),
            entry(deer.client.app.editor.ServerOutputPanel.class, HelpTopic.RUN),
            entry(deer.client.app.grid.ChartPanel.class, HelpTopic.VALUES),
            entry(deer.client.app.grid.PivotPanel.class, HelpTopic.VALUES),
            entry(deer.client.app.editor.SqlEditorTab.class, HelpTopic.RUN),
            entry(deer.client.app.objects.ObjectEditorTab.class, HelpTopic.OBJECT_PAGES),
            entry(deer.client.app.objects.ErDiagramTab.class, HelpTopic.ER_DIAGRAM),
            entry(deer.client.app.widgets.ErDiagramPane.class, HelpTopic.ER_DIAGRAM),
            entry(deer.client.app.features.QueryBuilderView.class, HelpTopic.QUERY_BUILDER),
            entry(deer.client.app.features.LinkedGridsWindow.class, HelpTopic.QUERY_BUILDER),
            entry(deer.client.app.features.SchemaCompareView.class, HelpTopic.SCHEMA_COMPARE),
            entry(deer.client.app.features.SessionManagerView.class, HelpTopic.SESSIONS),
            entry(deer.client.app.admin.ServerPlansPane.class, HelpTopic.SERVER_PLANS),
            entry(deer.client.app.features.QueryLogView.class, HelpTopic.HISTORY),
            entry(deer.client.app.ai.AiChatPanel.class, HelpTopic.AI_PANEL));

    private HelpContext() {}

    /** Lega un nodo (un pannello, una finestra intera tramite la sua radice) a un argomento. */
    public static <T extends Node> T tag(T node, HelpTopic topic) {
        node.getProperties().put(KEY, topic);
        return node;
    }

    /** Lega una finestra a un argomento: vale quando il fuoco non ne indica uno più preciso. */
    public static void tag(Window window, HelpTopic topic) {
        window.getProperties().put(KEY, topic);
    }

    /** L'argomento di un nodo, risalendo i genitori; vuoto se nessuno ne ha uno. */
    public static Optional<HelpTopic> of(Node start) {
        for (Node n = start; n != null; n = n.getParent()) {
            if (n.getProperties().get(KEY) instanceof HelpTopic t) {
                return Optional.of(t);
            }
            HelpTopic byClass = PANELS.get(n.getClass());
            if (byClass != null) {
                return Optional.of(byClass);
            }
            if (n instanceof TabPane tabs) {
                Tab tab = tabs.getSelectionModel().getSelectedItem();
                if (tab != null && tab.getContent() != null && isInside(start, tab.getContent())) {
                    HelpTopic t = tab.getProperties().get(KEY) instanceof HelpTopic x ? x : PANELS.get(tab.getClass());
                    if (t != null) {
                        return Optional.of(t);
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static boolean isInside(Node node, Node container) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (n == container) {
                return true;
            }
        }
        return false;
    }

    /**
     * L'argomento di una finestra, col fuoco dove si trova ora.
     *
     * @return l'argomento, o vuoto se la finestra non ne ha uno
     */
    public static Optional<HelpTopic> of(Window window) {
        if (window == null) {
            return Optional.empty();
        }
        Scene scene = window.getScene();
        if (scene != null) {
            Optional<HelpTopic> t = of(scene.getFocusOwner());
            if (t.isPresent()) {
                return t;
            }
            Parent root = scene.getRoot();
            if (root != null && root.getProperties().get(KEY) instanceof HelpTopic x) {
                return Optional.of(x);
            }
        }
        if (window.getProperties().get(KEY) instanceof HelpTopic x) {
            return Optional.of(x);
        }
        if (window instanceof Stage stage && stage.getTitle() != null) {
            Optional<HelpTopic> t = byTitle(stage.getTitle());
            if (t.isPresent()) {
                return t;
            }
        }
        return isError(window) ? Optional.of(HelpTopic.TROUBLESHOOTING) : Optional.empty();
    }

    /** L'argomento del titolo di una finestra, nella lingua dell'interfaccia. */
    public static Optional<HelpTopic> byTitle(String title) {
        String t = title.strip();
        HelpTopic best = null;
        int bestLength = -1;
        for (Map.Entry<String, HelpTopic> e : TITLES.entrySet()) {
            String pattern = I18n.t(e.getKey());
            if (pattern.equals(e.getKey())) {
                continue;
            }
            int literal = pattern.replaceAll("\\{\\d+}", "").length();
            if (literal > bestLength && regex(pattern).matcher(t).matches()) {
                best = e.getValue();
                bestLength = literal;
            }
        }
        return Optional.ofNullable(best);
    }

    /** Il testo di un titolo come espressione: i segnaposto {0}, {1} valgono qualunque testo. */
    static Pattern regex(String pattern) {
        List<String> parts = new ArrayList<>();
        Matcher m = Pattern.compile("\\{\\d+}").matcher(pattern);
        int last = 0;
        while (m.find()) {
            parts.add(Pattern.quote(pattern.substring(last, m.start())));
            parts.add(".*");
            last = m.end();
        }
        parts.add(Pattern.quote(pattern.substring(last)));
        // Alcune finestre aggiungono « — Deer Client» o simili dopo il titolo.
        return Pattern.compile(String.join("", parts) + "(\\s+[—·-].*)?", Pattern.DOTALL);
    }

    /** Vero per un avviso d'errore: lì l'aiuto porta ai problemi comuni. */
    static boolean isError(Window window) {
        return window != null && window.getScene() != null && window.getScene().getRoot() instanceof DialogPane pane
                && pane.getStyleClass().contains("alert")
                && pane.getStyleClass().contains(Alert.AlertType.ERROR.name().toLowerCase(java.util.Locale.ROOT));
    }
}
