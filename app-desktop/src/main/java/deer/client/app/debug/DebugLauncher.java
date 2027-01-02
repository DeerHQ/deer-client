package deer.client.app.debug;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.tools.AdminGuard;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.debug.RoutineDebugger;
import deer.client.engine.DebugRun;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

/** L'avvio del debug: controlli, scelta dell'overload, chiamata da eseguire e finestra. */
public final class DebugLauncher {
    /** Le ultime chiamate scritte, per connessione e routine: restano in memoria finché l'app è aperta. */
    private static final Map<String, String> CALLS = new HashMap<>();

    private DebugLauncher() {}

    /** In PROD il debug è spento, salvo il permesso esplicito nella policy. */
    public static boolean forbidden(ConnectionProfile profile) {
        return profile.environment() == Environment.PROD && !AdminGuard.policy().allowProductionDebug();
    }

    /**
     * La chiamata già composta dal modulo di esecuzione.
     *
     * @param shown il testo da mostrare, con i valori riservati nascosti
     * @param name il nome della routine, per proporre la sua versione
     */
    public record Prepared(String call, String shown, String name) {}

    /**
     * Avvia il debug di una routine.
     *
     * @param lines le righe del sorgente con un punto di interruzione, da 0
     */
    public static void launch(AppContext app, Window owner, ConnectionProfile profile, DatabasePlugin plugin,
            MetaNode node, String source, Set<Integer> lines) {
        launch(app, owner, profile, plugin, node, source, lines, null);
    }

    /** Dal modulo di esecuzione: senza punti di interruzione si ferma all'ingresso. */
    public static void launch(AppContext app, Window owner, ConnectionProfile profile, DatabasePlugin plugin,
            MetaNode node, Prepared prepared) {
        launch(app, owner, profile, plugin, node, "", Set.of(), prepared);
    }

    private static void launch(AppContext app, Window owner, ConnectionProfile profile, DatabasePlugin plugin,
            MetaNode node, String source, Set<Integer> lines, Prepared prepared) {
        Optional<RoutineDebugger> debugger = plugin.debugger();
        if (debugger.isEmpty() || forbidden(profile) || deer.client.app.readonly.ReadOnlyNotice.blocked("ddl")) {
            return;
        }
        if (profile.readOnly()) {
            Fx.info(I18n.t("debug.title"), I18n.t("debug.readOnly"));
            return;
        }
        Fx.on(app.sessions().connect(profile), session -> {
            DebugRun run = session.debugRun(debugger.get());
            Fx.on(run.targets(node), targets -> choose(app, owner, profile, run, node, source, lines, prepared, targets),
                    e -> fail(run, e));
        }, e -> Fx.error(I18n.t("debug.title"), e));
    }

    private static void fail(DebugRun run, Throwable e) {
        run.close();
        Fx.error(I18n.t("debug.title"), e);
    }

    private static void choose(AppContext app, Window owner, ConnectionProfile profile, DebugRun run, MetaNode node,
            String source, Set<Integer> lines, Prepared prepared, List<RoutineDebugger.Target> targets) {
        if (targets.isEmpty()) {
            run.close();
            Fx.info(I18n.t("debug.title"), I18n.t("debug.notFound"));
            return;
        }
        RoutineDebugger.Target chosen = targets.getFirst();
        if (prepared != null) {
            chosen = targets.stream()
                    .filter(t -> t.signature().toLowerCase(java.util.Locale.ROOT)
                            .contains(prepared.name().toLowerCase(java.util.Locale.ROOT) + "("))
                    .findFirst().orElse(chosen);
        }
        if (targets.size() > 1) {
            ChoiceDialog<String> choice = new ChoiceDialog<>(chosen.signature(),
                    targets.stream().map(RoutineDebugger.Target::signature).toList());
            choice.setTitle(I18n.t("debug.title"));
            choice.setHeaderText(I18n.t("debug.overload"));
            choice.initOwner(owner);
            Optional<String> picked = choice.showAndWait();
            if (picked.isEmpty()) {
                run.close();
                return;
            }
            chosen = targets.stream().filter(t -> t.signature().equals(picked.get())).findFirst().orElseThrow();
        }
        RoutineDebugger.Target target = chosen;
        Set<RoutineDebugger.Breakpoint> points = breakpoints(run.debugger().bodyStarts(source), targets, lines)
                .stream()
                .map(p -> new RoutineDebugger.Breakpoint(run.debugger().breakpointId(p.routineId()), p.line()))
                .collect(java.util.stream.Collectors.toSet());
        Fx.on(run.check(target.id()), check -> {
            if (!check.ready()) {
                run.close();
                explain(owner, check);
                return;
            }
            Fx.on(run.debugObjects(target.id()), objects -> {
                if (objects.isEmpty() || objects.getFirst().debug()) {
                    start(app, owner, profile, run, node, target, points, prepared);
                    return;
                }
                DebugCompileDialog.choose(owner, run.debugger(), "debug.needsCompile", "debug.compile", objects, true,
                        List.of(objects.getFirst())).ifPresentOrElse(
                                statements -> Fx.on(run.compile(statements),
                                        done -> start(app, owner, profile, run, node, target, points, prepared),
                                        e -> fail(run, e)),
                                run::close);
            }, e -> fail(run, e));
        }, e -> fail(run, e));
    }

    /** Le righe del testo diventano righe nel corpo della definizione che le contiene. */
    static Set<RoutineDebugger.Breakpoint> breakpoints(List<Integer> starts, List<RoutineDebugger.Target> targets,
            Set<Integer> lines) {
        Set<RoutineDebugger.Breakpoint> out = new HashSet<>();
        for (int line : lines) {
            for (int i = Math.min(starts.size(), targets.size()) - 1; i >= 0; i--) {
                if (line >= starts.get(i)) {
                    out.add(new RoutineDebugger.Breakpoint(targets.get(i).id(), line - starts.get(i) + 1));
                    break;
                }
            }
        }
        return out;
    }

    /** Il codice che l'altra applicazione deve eseguire, in chiaro; vero se si vuole aspettare. */
    private static boolean consent(Window owner, String code) {
        Label what = new Label(I18n.t("debug.externalCode"));
        what.setWrapText(true);
        what.setMaxWidth(520);
        TextArea text = A11y.name(new TextArea(code), I18n.t("debug.externalCode"));
        text.setEditable(false);
        text.setPrefRowCount(9);
        ButtonType now = new ButtonType(I18n.t("debug.attachNow"), ButtonBar.ButtonData.OK_DONE);
        return dialog(owner, I18n.t("debug.attach"), new VBox(8, what, text), now, ButtonType.CANCEL)
                .showAndWait().orElse(ButtonType.CANCEL) == now;
    }

    /** Alla fine del debug: gli oggetti rimasti compilati per il debug, da rimettere com'erano. */
    private static void leftovers(AppContext app, Window owner, ConnectionProfile profile,
            RoutineDebugger debugger, String routineId) {
        Fx.on(app.sessions().connect(profile), session -> {
            DebugRun run = session.debugRun(debugger);
            Fx.on(run.compiledForDebug(routineId), objects -> {
                if (objects.isEmpty()) {
                    run.close();
                    return;
                }
                DebugCompileDialog.choose(owner, debugger, "debug.stillCompiled", "debug.recompile", objects, false,
                        List.of()).ifPresentOrElse(
                                statements -> Fx.on(run.compile(statements), done -> run.close(), e -> fail(run, e)),
                                run::close);
            }, e -> fail(run, e));
        }, e -> Fx.error(I18n.t("debug.title"), e));
    }

    private static void explain(Window owner, RoutineDebugger.Check check) {
        StringBuilder text = new StringBuilder();
        for (Explanation e : check.missing()) {
            text.append("• ").append(ExplanationTexts.text(e)).append('\n');
        }
        Label what = new Label(text.toString());
        what.setWrapText(true);
        what.setMaxWidth(520);
        TextArea command = A11y.name(new TextArea(check.adminCommand()), I18n.t("debug.adminCommand"));
        command.setEditable(false);
        command.setPrefRowCount(4);
        Label label = new Label(I18n.t("debug.adminCommand"));
        label.setLabelFor(command);
        dialog(owner, I18n.t("debug.unavailable"), new VBox(8, what, label, command), ButtonType.CLOSE).showAndWait();
    }

    private static Dialog<ButtonType> dialog(Window owner, String header, VBox content, ButtonType... buttons) {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle(I18n.t("debug.title"));
        d.setHeaderText(header);
        d.initOwner(owner);
        d.getDialogPane().setContent(content);
        d.getDialogPane().getButtonTypes().addAll(buttons);
        return d;
    }

    /** La prova di un trigger si annulla sempre: la scelta di confermare non c'è. */
    private static VBox chosenContent(RoutineDebugger.Target target, Label label, TextArea call, CheckBox commit,
            Label list) {
        return target.trigger() ? new VBox(8, label, call, list) : new VBox(8, label, call, commit, list);
    }

    private static void start(AppContext app, Window owner, ConnectionProfile profile, DebugRun run, MetaNode node,
            RoutineDebugger.Target target, Set<RoutineDebugger.Breakpoint> points, Prepared prepared) {
        String key = profile.id() + " " + target.signature();
        boolean hidden = prepared != null && !prepared.shown().equals(prepared.call());
        TextArea call = A11y.name(new TextArea(prepared != null ? prepared.shown()
                : CALLS.getOrDefault(key, target.callTemplate())), I18n.t("debug.call"));
        // Con valori riservati si mostra la chiamata mascherata e si esegue quella del modulo.
        call.setEditable(!hidden);
        call.setPrefRowCount(4);
        Label label = new Label(I18n.t("debug.call"));
        label.setLabelFor(call);
        CheckBox commit = new CheckBox(I18n.t("debug.commit"));
        StringBuilder kept = new StringBuilder(I18n.t("debug.notRolledBack")).append('\n');
        for (Explanation e : run.debugger().notRolledBack()) {
            kept.append("• ").append(ExplanationTexts.text(e)).append('\n');
        }
        Label list = new Label(kept.toString());
        list.setWrapText(true);
        list.setMaxWidth(520);
        String debugId = "DEER_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        Optional<String> code = run.debugger().externalCode(debugId);
        ButtonType external = new ButtonType(I18n.t("debug.attach"), ButtonBar.ButtonData.LEFT);
        List<ButtonType> buttons = new java.util.ArrayList<>(List.of(ButtonType.OK, ButtonType.CANCEL));
        code.ifPresent(c -> buttons.add(external));
        ButtonType picked = dialog(owner, I18n.t("debug.startHeader", node.qualifiedName()),
                chosenContent(target, label, call, commit, list), buttons.toArray(ButtonType[]::new))
                .showAndWait().orElse(ButtonType.CANCEL);
        boolean attach = picked == external && consent(owner, code.orElseThrow());
        if (!attach && (picked != ButtonType.OK || call.getText().isBlank())) {
            run.close();
            return;
        }
        String sql = hidden ? prepared.call() : call.getText();
        if (!attach && !hidden) {
            CALLS.put(key, sql);
        }
        var config = app.platform().directories().config();
        String object = profile.id() + " " + node.kind() + " " + node.distinctName()
                + (node.triggerTable() == null ? "" : " " + node.triggerTable());
        Fx.on(java.util.concurrent.CompletableFuture.supplyAsync(() -> Map.entry(DebugPreferences.read(config),
                DebugWatches.read(config, object))), read -> {
            DebugPreferences prefs = read.getKey();
            DebugWindow window = new DebugWindow(owner, run, node.qualifiedName(), points, prefs.warnSeconds(),
                    seconds -> {
                        var store = DebugPreferences.store(config);
                        app.writes().save(store.file(), new DebugPreferences(seconds), value -> {
                            store.write(value);
                            return true;
                        });
                    }, read.getValue(), expressions -> DebugWatches.save(app.writes(), config, object, expressions));
            window.stage().addEventHandler(WindowEvent.WINDOW_HIDDEN,
                    e -> leftovers(app, owner, profile, run.debugger(), target.id()));
            window.show();
            if (attach) {
                window.attach(debugId, target.id());
            } else {
                window.start(target.id(), sql, commit.isSelected());
            }
        }, e -> fail(run, e));
    }
}
