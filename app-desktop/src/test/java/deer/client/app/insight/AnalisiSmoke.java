package deer.client.app.insight;

import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.composite.RunRecord;
import deer.client.analysis.dashboard.Dashboard;
import deer.client.analysis.dashboard.DashboardStore;
import deer.client.analysis.dashboard.Tile;
import deer.client.analysis.graph.TableKey;
import deer.client.analysis.impact.Finding;
import deer.client.analysis.impact.ImpactTarget;
import deer.client.analysis.osjob.OsJobs;
import deer.client.analysis.quality.QualityRule;
import deer.client.analysis.quality.QualityRuleSet;
import deer.client.analysis.quality.QualityRun;
import deer.client.analysis.schedule.Schedule;
import deer.client.analysis.schedule.ScheduledJob;
import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.automation.Automation;
import deer.client.app.automation.FileFermi;
import deer.client.app.automation.NotificationCenter;
import deer.client.app.automation.Notifications;
import deer.client.app.automation.OsJobDialog;
import deer.client.app.automation.QualityWindow;
import deer.client.app.automation.SchedulerWindow;
import deer.client.app.automation.TraceWindow;
import deer.client.app.editor.Toast;
import deer.client.core.ConnectionProfile;
import deer.client.engine.trace.TraceEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «analisi» di UiSmoke: apre sul database SQLite di prova ogni
 * finestra di analisi e automazione e la usa davvero. Centro notifiche,
 * mappa del database, percorsi di join, analisi d'impatto (anche prima di
 * togliere una colonna), lineage delle colonne, dashboard con ogni tipo di tessera e una query che
 * scrive rifiutata, crescita, pianificatore con un'attività composta
 * eseguita e i job del sistema generati (mai registrati), regole di qualità
 * dei dati eseguite come dal pianificatore con una violazione introdotta,
 * traccia JDBC.
 */
public final class AnalisiSmoke {
    private final AppContext app;
    private final InsightHost host;
    private final ConnectionProfile profile;
    private final String base;
    private final Consumer<Boolean> finish;
    private final BiConsumer<Stage, String> snapshot;
    private final List<String> failures = new ArrayList<>();
    private Path work;

    public AnalisiSmoke(AppContext app, InsightHost host, ConnectionProfile profile, String png,
            Consumer<Boolean> finish, BiConsumer<Stage, String> snapshot) {
        this.app = app;
        this.host = host;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.finish = finish;
        this.snapshot = snapshot;
    }

    public void run() {
        try {
            String home = System.getenv("DEER_CLIENT_HOME");
            work = home == null ? Files.createTempDirectory("deer-analisi")
                    : Files.createDirectories(Path.of(home, "analisi"));
        } catch (Exception e) {
            fail("preparazione: " + e);
            end();
            return;
        }
        notifications();
    }

    // ------------------------------------------------------------------ notifiche

    private void notifications() {
        int before = Notifications.all().size();
        Toast.show("Prova", "Una notifica del modo analisi");
        Notifications.notify(Notifications.Level.WARNING, "Avviso", "Un avviso di prova");
        check(Notifications.all().size() == before + 2, "notifiche: registrate " + Notifications.all().size());
        check(Notifications.unread() >= 2, "notifiche: non lette " + Notifications.unread());
        var button = NotificationCenter.statusButton();
        check(button.getText() != null && !button.getText().isEmpty(), "notifiche: pulsante senza testo");
        Notifications.markRead();
        check(Notifications.unread() == 0, "notifiche: segna lette");
        map();
    }

    // ------------------------------------------------------------------ mappa

    private void map() {
        DatabaseMapWindow.show(app, host, profile, null, null).whenComplete((w, e) -> Platform.runLater(() -> {
            if (e != null) {
                fail("mappa: " + e);
                join();
                return;
            }
            waitFor(w::loaded, 100, () -> {
                later(0.3, () -> {
                    check(w.cells() == 2, "mappa: rettangoli " + w.cells());
                    check(w.hubs().size() == 2 && w.hubs().stream().allMatch(d -> d.total() == 1),
                            "mappa: tabelle collegate " + w.hubs());
                    snapshot.accept(w.stage(), base + "-mappa.png");
                    w.stage().close();
                    join();
                });
            });
        }));
    }

    // ------------------------------------------------------------------ percorsi

    private void join() {
        JoinPathDialog.show(app, host, profile, null, null, new TableKey(null, "", "ordini")).whenComplete((d, e) ->
                Platform.runLater(() -> {
                    if (e != null) {
                        fail("percorsi: " + e);
                        impact();
                        return;
                    }
                    waitFor(d::loaded, 100, () -> {
                        d.choose(new TableKey(null, "", "ordini"), new TableKey(null, "", "clienti"));
                        check(d.pathCount() == 1, "percorsi: trovati " + d.pathCount());
                        String sql = d.sqlText();
                        check(sql.contains("JOIN") && sql.contains("cliente_id") && sql.startsWith("SELECT"),
                                "percorsi: SQL " + sql);
                        snapshot.accept(d.stage(), base + "-percorsi.png");
                        d.stage().close();
                        impact();
                    });
                }));
    }

    // ------------------------------------------------------------------ impatto

    private void impact() {
        ImpactDialog d = ImpactDialog.show(app, profile, new ImpactTarget(null, null, "clienti", "id"));
        waitFor(d::done, 150, () -> {
            List<Finding> found = d.findings();
            check(found.stream().anyMatch(f -> f.category() == Finding.Category.FOREIGN_KEY && f.certain()),
                    "impatto: manca la chiave esterna di ordini " + found);
            check(found.stream().anyMatch(f -> f.category() == Finding.Category.OBJECT && f.name().contains("totali")),
                    "impatto: manca la vista totali " + found);
            snapshot.accept(d.stage(), base + "-impatto.png");
            d.stage().close();
            boolean[] dropped = new boolean[1];
            ImpactDialog before = ImpactDialog.beforeDrop(app, profile,
                    new ImpactTarget(null, null, "ordini", "importo"), () -> dropped[0] = true);
            waitFor(before::done, 150, () -> {
                check(before.stage().isShowing(), "impatto: il dialogo prima di togliere la colonna non si apre");
                check(before.findings().stream().anyMatch(f -> f.name().contains("totali")),
                        "impatto: importo è usato dalla vista " + before.findings());
                before.stage().close();
                check(!dropped[0], "impatto: chiudere non deve togliere la colonna");
                lineage();
            });
        });
    }

    // ------------------------------------------------------------------ lineage

    private void lineage() {
        LineageWindow.show(app, host, profile, null, null, "totali", "totale").whenComplete((w, e) ->
                Platform.runLater(() -> {
                    if (e != null) {
                        fail("lineage: " + e);
                        dashboard();
                        return;
                    }
                    waitFor(() -> w.loaded() && w.root() != null, 150, () -> {
                        check(w.root().label().equals("totali.totale"), "lineage: al centro " + w.root());
                        check(w.upstream().contains("ordini.importo") && w.upstream().contains("clienti.id"),
                                "lineage: a monte di totali.totale " + w.upstream());
                        check(w.nodes() == w.upstream().size() + 1 && w.curves() >= w.upstream().size(),
                                "lineage: disegnati " + w.nodes() + " nodi e " + w.curves() + " linee");
                        w.showConditions(false);
                        check(w.upstream().equals(List.of("ordini.importo")),
                                "lineage: senza condizioni resta solo l'origine " + w.upstream());
                        w.showConditions(true);
                        snapshot.accept(w.stage(), base + "-lineage.png");
                        // Un clic su un'origine la mette al centro: a valle c'è la vista.
                        w.center(new deer.client.analysis.lineage.ColumnKey("", "ordini", "importo"));
                        check(w.upstream().isEmpty() && w.downstream().contains("totali.totale"),
                                "lineage: a valle di ordini.importo " + w.downstream());
                        w.stage().close();
                        LineageClicSmoke.run(app, profile, this::fail, this::callMap);
                    });
                }));
    }

    // ------------------------------------------------------------------ mappa delle chiamate

    private void callMap() {
        var table = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, "ordini", null, null, null, null, "",
                false);
        CallMapWindow.show(app, host, profile, table).whenComplete((w, e) -> Platform.runLater(() -> {
            if (e != null) {
                fail("mappa delle chiamate: " + e);
            } else {
                // SQLite non conserva le dipendenze: la finestra lo dice invece di restare vuota.
                check(w.status().equals(I18n.t("objects.noDependencySupport")), "mappa delle chiamate: " + w.status());
                w.stage().close();
            }
            dashboard();
        }));
    }

    // ------------------------------------------------------------------ dashboard

    private void dashboard() {
        DashboardWindow w = DashboardWindow.show(app, profile);
        // Arriva quando la cartella delle dashboard è letta.
        waitFor(() -> w.dashboard() != null, 30, () -> {
            check(w.dashboard() != null && w.dashboard().name().startsWith("Server"),
                    "dashboard: modello Server " + (w.dashboard() == null ? null : w.dashboard().name()));
            dashboard(w);
        });
    }

    private void dashboard(DashboardWindow w) {
        String id = profile.id();
        List<Tile> tiles = List.of(
                new Tile("n", "Clienti", Tile.Source.SQL, id, "SELECT COUNT(*) FROM clienti", Tile.Viz.NUMBER, 0, 0, 0,
                        1, 1, 0, 0, false, 0, 100, ""),
                new Tile("g", "Credito medio", Tile.Source.SQL, id, "SELECT AVG(credito) FROM clienti",
                        Tile.Viz.GAUGE, 0, 1, 0, 1, 1, 0, 0, false, 0, 50, ""),
                new Tile("b", "Credito", Tile.Source.SQL, id, "SELECT nome, credito FROM clienti", Tile.Viz.BAR, 0, 2,
                        0, 2, 1, 1, 0, false, 0, 100, ""),
                new Tile("p", "Ordini per cliente", Tile.Source.SQL, id,
                        "SELECT cliente_id, COUNT(*) FROM ordini GROUP BY cliente_id", Tile.Viz.PIE, 0, 0, 1, 1, 1, 1,
                        0, false, 0, 100, ""),
                new Tile("l", "Ordini nel tempo", Tile.Source.SQL, id, "SELECT COUNT(*) FROM ordini", Tile.Viz.LINE,
                        2, 1, 1, 1, 1, 0, 0, false, 0, 100, ""),
                new Tile("t", "Totali", Tile.Source.SQL, id, "SELECT * FROM totali", Tile.Viz.TABLE, 0, 2, 1, 2, 1, 0,
                        0, false, 0, 100, ""),
                new Tile("x", "Scrittura", Tile.Source.SQL, id, "DELETE FROM clienti", Tile.Viz.NUMBER, 0, 0, 2, 1, 1,
                        0, 0, false, 0, 100, ""),
                new Tile("c", "Crescita", Tile.Source.GROWTH, id, "", Tile.Viz.BAR, 0, 1, 2, 3, 1, 1, 0, false, 0, 100,
                        ""));
        Dashboard d = Dashboard.of("Prova analisi", 4, tiles);
        w.load(d);
        waitFor(() -> w.views().stream().allMatch(v -> v.loads() >= 1)
                && w.views().stream().filter(v -> v.tile().id().equals("l")).allMatch(v -> v.loads() >= 2), 120,
                () -> {
                    for (TileView v : w.views()) {
                        if (v.tile().id().equals("x")) {
                            check(!v.lastError().isEmpty(), "dashboard: la query che scrive deve essere rifiutata");
                        } else {
                            check(v.lastError().isEmpty(), "dashboard: tessera " + v.tile().id() + ": " + v.lastError());
                        }
                    }
                    try {
                        Path file = work.resolve("dashboard.json");
                        try {
                            DashboardStore.export(w.dashboard(), file);
                            fail("dashboard: una tessera che scrive non deve essere esportata");
                        } catch (java.io.IOException expected) {
                            // La tessera «Scrittura» non passa il controllo di sola lettura.
                        }
                        Dashboard clean = w.dashboard().without("x");
                        DashboardStore.export(clean, file);
                        Dashboard back = DashboardStore.read(file);
                        check(back.tiles().size() == tiles.size() - 1, "dashboard: export e import "
                                + back.tiles().size());
                        new DashboardStore(app.platform().directories().config()).save(clean);
                    } catch (Exception e) {
                        fail("dashboard: file " + e);
                    }
                    snapshot.accept(w.stage(), base + "-dashboard.png");
                    w.views().forEach(TileView::stop);
                    w.stage().hide();
                    growth();
                });
    }

    // ------------------------------------------------------------------ crescita

    private void growth() {
        Automation a = Automation.of(app);
        try {
            a.growthSettings().setEnabled(profile.id(), true);
        } catch (Exception e) {
            fail("crescita: impostazione " + e);
        }
        // Il file della crescita si rilegge qui, fuori dal thread JavaFX: la guardia JDBC della prova
        // conta solo ciò che fa l'applicazione.
        CompletableFuture<String> recorded = app.sessions().connect(profile).thenCompose(a::recordGrowth)
                .thenApplyAsync(ok -> {
                    try {
                        if (a.growth().snapshots(profile.id()) < 1) {
                            return "crescita: nessuna fotografia";
                        }
                        var latest = a.growth().latest(profile.id());
                        // Uno storico finto, con una stima che manca all'inizio della settimana.
                        var ordini = latest.stream().filter(s -> s.table().equals("ordini")).findFirst().orElseThrow();
                        long[][] past = {{410, 0}, {18, 0}, {5, -1}, {3, 0}};
                        for (long[] d : past) {
                            a.growth().record(profile.id(), java.time.Instant.now().minus(java.time.Duration.ofDays(d[0])),
                                    List.of(new deer.client.analysis.growth.TableStat(ordini.schema(), "ordini", d[1],
                                            32_768)));
                        }
                        return latest.stream().anyMatch(s -> s.table().equals("ordini") && s.rows() > 0) ? ""
                                : "crescita: righe di ordini " + latest;
                    } catch (Exception ex) {
                        return "crescita: lettura " + ex;
                    }
                });
        recorded.whenComplete((problem, e) -> Platform.runLater(() -> {
            if (e != null) {
                fail("crescita: " + e);
            } else if (!problem.isEmpty()) {
                fail(problem);
            }
            GrowthWindow.show(app, profile);
            later(1.0, () -> {
                Stage s = topStage("Crescita");
                if (s == null) {
                    fail("crescita: la finestra non si apre");
                } else {
                    GrowthWindow w = deer.client.app.ui.OpenWindows.find(GrowthWindow.class, profile).orElseThrow();
                    check(Integer.valueOf(-18).equals(days(w)), "crescita: a 30 giorni parte da " + w.firstDay());
                    w.period(7);
                    later(1.0, () -> {
                        check(w.rows() > 0, "crescita: a 7 giorni la tabella è vuota");
                        check(Integer.valueOf(-3).equals(days(w)), "crescita: a 7 giorni parte da " + w.firstDay());
                        System.out.println("SMOKE analisi crescita: righe=" + w.rows() + " da=" + w.firstDay());
                        snapshot.accept(s, base + "-crescita.png");
                        s.close();
                        scheduler();
                    });
                    return;
                }
                scheduler();
            });
        }));
    }

    private static Integer days(GrowthWindow w) {
        return w.firstDay() == null ? null : w.firstDay().intValue();
    }

    // ------------------------------------------------------------------ pianificatore

    private void scheduler() {
        Automation a = Automation.of(app);
        Path csv = work.resolve("clienti-" + UUID.randomUUID() + ".csv");
        CompositeTask task = new CompositeTask("Prova analisi", List.of(
                CompositeTask.Step.queryExport(profile.id(), "SELECT * FROM clienti", csv.toString(), false),
                CompositeTask.Step.waitFor(1),
                CompositeTask.Step.script(profile.id(), work.resolve("manca.sql").toString(), true),
                CompositeTask.Step.queryExport(profile.id(), "SELECT COUNT(*) FROM ordini",
                        work.resolve("ordini.csv").toString(), false)));
        ScheduledJob job = new ScheduledJob(UUID.randomUUID().toString(), ScheduledJob.Target.COMPOSITE, task.name(),
                Schedule.daily(LocalTime.of(3, 30)), true, false, System.currentTimeMillis(), 0);
        try {
            a.composites().save(task);
            a.schedules().save(job);
            check(a.scheduler().nextRun(job).isPresent(), "pianificatore: prossimo avvio");
            for (OsJobs.Os os : OsJobs.Os.values()) {
                OsJobs.OsJob j = OsJobDialog.generate(app, job, os);
                String text = OsJobDialog.describe(j);
                check(!j.files().isEmpty() && text.contains("--cli") && text.contains("Prova analisi")
                        && text.contains("composite"),
                        "pianificatore: job " + os);
                check(j.files().stream().noneMatch(f -> Files.exists(f.path())),
                        "pianificatore: il job " + os + " non deve essere scritto");
            }
        } catch (Exception e) {
            fail("pianificatore: " + e);
        }
        SchedulerWindow w = SchedulerWindow.show(app);
        a.run(task, "manuale", false, r -> { }).whenComplete((r, e) -> Platform.runLater(() -> {
            if (e != null) {
                fail("pianificatore: esecuzione " + e);
            } else {
                check(r.status() == RunRecord.Status.FAILED_CONTINUED || r.status() == RunRecord.Status.FAILED,
                        "pianificatore: esito " + r.status());
                check(r.steps().size() == 4 && r.steps().get(0).status() == RunRecord.Status.OK
                        && r.steps().get(2).status() == RunRecord.Status.FAILED_CONTINUED
                        && r.steps().get(3).status() == RunRecord.Status.OK,
                        "pianificatore: passi " + r.steps());
                check(Files.exists(csv), "pianificatore: manca il CSV");
            }
            w.reload();
            waitFor(w::loaded, 100, () -> {
                check(w.runCount() >= 1, "pianificatore: storia vuota");
                w.tabs().getSelectionModel().select(2);
                later(0.5, () -> {
                    snapshot.accept(w.stage(), base + "-pianificatore.png");
                    takenName(w, task, () -> {
                        w.stage().close();
                        editorTransaction();
                    });
                });
            });
        }));
    }

    /** Rinominare una composta con il nome di un'altra lascia la finestra aperta e i passi di tutte e due. */
    private void takenName(SchedulerWindow w, CompositeTask task, Runnable then) {
        CompositeTask other = new CompositeTask("Altra attività", List.of(CompositeTask.Step.waitFor(9)));
        Automation a = Automation.of(app);
        a.files().submit(() -> {
            a.composites().save(null, other);
            return null;
        });
        w.reload();
        waitFor(w::loaded, 100, () -> {
            w.tabs().getSelectionModel().select(1);
            BorderPane pane = (BorderPane) w.tabs().getSelectionModel().getSelectedItem().getContent();
            @SuppressWarnings("unchecked")
            ListView<CompositeTask> list = (ListView<CompositeTask>) pane.getCenter();
            list.getSelectionModel().select(task);
            for (var n : ((HBox) pane.getTop()).getChildren()) {
                if (n instanceof Button b && I18n.t("an.edit").equals(b.getText())) {
                    // La finestra di modifica aspetta la risposta: non da dentro questa.
                    Platform.runLater(b::fire);
                }
            }
            waitFor(() -> nameField(task.name()) != null, 50, () -> {
                TextField name = nameField(task.name());
                if (name == null) {
                    fail("pianificatore: la modifica della composta non si apre");
                    then.run();
                    return;
                }
                DialogPane form = (DialogPane) name.getScene().getRoot();
                name.setText(other.name());
                ((Button) form.lookupButton(form.getButtonTypes().getFirst())).fire();
                later(0.3, () -> {
                    check(form.getScene().getWindow().isShowing(), "pianificatore: nome già preso accettato");
                    check(form.lookupAll(".tile-error").stream().anyMatch(n -> n instanceof Label l
                            && l.getText().contains(other.name())), "pianificatore: il nome già preso non si dice");
                    snapshot.accept((Stage) form.getScene().getWindow(), base + "-pianificatore-nome.png");
                    ((Button) form.lookupButton(ButtonType.CANCEL)).fire();
                    a.files().submit(() -> a.composites().all()).whenComplete((all, e) -> Platform.runLater(() -> {
                        check(e == null && all.contains(task) && all.contains(other),
                                "pianificatore: composte dopo il nome già preso " + all);
                        System.out.println("SMOKE pianificatore: nome già preso rifiutato");
                        then.run();
                    }));
                });
            });
        });
    }

    /** Il campo del nome nella finestra che modifica l'attività composta, se è aperta. */
    private static TextField nameField(String text) {
        return Window.getWindows().stream().filter(x -> x.getScene() != null)
                .map(x -> x.getScene().getRoot()).filter(DialogPane.class::isInstance)
                .flatMap(p -> p.lookupAll(".text-field").stream()).filter(TextField.class::isInstance)
                .map(TextField.class::cast).filter(f -> text.equals(f.getText())).findFirst().orElse(null);
    }

    /** Una modifica in sospeso nell'editor non è dell'attività: non la vede, non la conferma e non l'annulla. */
    private void editorTransaction() {
        Automation a = Automation.of(app);
        String read = "SELECT nome FROM clienti WHERE id = 1";
        Path csv = work.resolve("isolata.csv");
        CompletableFuture<String> run = app.sessions().connect(profile).thenApplyAsync(editor -> {
            try {
                String before = outside(read);
                check(!editor.isAutoCommit(), "isolamento: la connessione di prova è in auto-commit");
                editor.execute("UPDATE clienti SET nome = 'Prova' WHERE id = 1",
                        deer.client.engine.ExecutionOptions.DEFAULT).join();
                Path good = Files.writeString(work.resolve("lettura.sql"), "SELECT 1;");
                Path bad = Files.writeString(work.resolve("rotto.sql"), "SELECT * FROM tabella_inesistente;");
                CompositeTask task = new CompositeTask("Isolata", List.of(
                        CompositeTask.Step.script(profile.id(), good.toString(), false),
                        CompositeTask.Step.script(profile.id(), bad.toString(), true),
                        CompositeTask.Step.queryExport(profile.id(), read, csv.toString(), false)));
                a.composites().save(task);
                for (String how : List.of("manuale", "pianificata")) {
                    Files.deleteIfExists(csv);
                    if (how.equals("manuale")) {
                        a.run(task, how, false, r -> { }).join();
                    } else {
                        a.runJob(new ScheduledJob(UUID.randomUUID().toString(), ScheduledJob.Target.COMPOSITE,
                                task.name(), Schedule.daily(LocalTime.of(3, 30)), false, false,
                                System.currentTimeMillis(), 0)).join();
                    }
                    check(editor.transactionPending(), "isolamento " + how + ": transazione dell'editor chiusa");
                    check(outside(read).equals(before), "isolamento " + how + ": da fuori " + outside(read));
                    String text = Files.readString(csv);
                    check(text.contains(before) && !text.contains("Prova"), "isolamento " + how + ": CSV " + text);
                    check(app.sessions().taskSessions() == 0, "isolamento " + how + ": connessioni rimaste aperte");
                }
                editor.rollback().join();
                var after = (deer.client.db.ExecutionResult.Rows) editor.execute(read,
                        deer.client.engine.ExecutionOptions.DEFAULT).join();
                check(after.rows().getFirst().getFirst().equals(before), "isolamento: dopo il rollback "
                        + after.rows());
                return "pendente, invisibile e annullabile";
            } catch (Exception e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        });
        run.whenComplete((said, e) -> Platform.runLater(() -> {
            System.out.println("SMOKE transazione dell'editor durante un'attività: " + said);
            if (e != null) {
                fail("isolamento: " + e);
            }
            quality();
        }));
    }

    /** Il primo valore letto da una connessione che non è dell'applicazione. */
    private String outside(String sql) throws java.sql.SQLException {
        try (var c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + profile.database());
                var st = c.createStatement(); var rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    // ------------------------------------------------------------------ qualità

    /** Scrive nel database di prova dalla sessione dell'applicazione e conferma, come farebbe un editor. */
    private CompletableFuture<Void> write(String sql) {
        return app.sessions().connect(profile).thenCompose(s -> s.execute(sql,
                new deer.client.engine.ExecutionOptions(100, 100, true)).thenCompose(r -> s.transactionPending()
                        ? s.commit() : CompletableFuture.<Void>completedFuture(null)));
    }

    private void quality() {
        Automation a = Automation.of(app);
        QualityRuleSet set = QualityRuleSet.of("Negozio in ordine", profile.id(), List.of(
                QualityRule.foreignKey("orfani", "ordini", "cliente_id", "clienti", "id").named("Ordini senza cliente"),
                QualityRule.notNull("nome", "clienti", "nome"),
                QualityRule.unique("id", "ordini", "id"),
                QualityRule.range("importo", "ordini", "importo", "0", "2000"),
                QualityRule.regex("creato", "ordini", "creato", "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}"),
                QualityRule.customSql("negativi", "Crediti negativi", "SELECT id FROM clienti WHERE credito < 0")));
        ScheduledJob job = new ScheduledJob(UUID.randomUUID().toString(), ScheduledJob.Target.QUALITY, set.name(),
                Schedule.everyMinutes(15), true, false, System.currentTimeMillis(), 0);
        try {
            a.qualitySettings().store().save(set);
            a.schedules().save(job);
            check(a.scheduler().nextRun(job).isPresent(), "qualità: prossimo avvio");
            OsJobs.OsJob j = OsJobDialog.generate(app, job, OsJobs.Os.LINUX);
            check(OsJobDialog.describe(j).contains("--quality"), "qualità: il job del sistema usa --quality");
        } catch (Exception e) {
            fail("qualità: " + e);
        }
        int before = Notifications.all().size();
        // Come quando la pianificazione scade: prima sui dati buoni, poi con una chiave orfana introdotta.
        a.runJob(job).thenCompose(v -> write(
                "INSERT INTO ordini (id, cliente_id, importo, creato) VALUES (900001, 404, 10, '2026-01-02T10:00')"))
                .thenCompose(v -> a.runJob(job)).handle((v, e) -> e)
                .thenCompose(e -> write("DELETE FROM ordini WHERE id = 900001").handle((v, e2) -> e != null ? e : e2))
                .thenAccept(e -> Platform.runLater(() -> {
            if (e != null) {
                fail("qualità: esecuzione " + e);
            }
            try {
                List<QualityRun> runs = a.qualityHistory().all().stream()
                        .filter(r -> r.ruleSet().equals(set.name())).toList();
                check(runs.size() >= 2, "qualità: storia " + runs.size());
                if (runs.size() >= 2) {
                    QualityRun last = runs.get(0);
                    check(runs.get(1).status() == QualityRun.Status.OK, "qualità: sui dati buoni "
                            + runs.get(1).summary());
                    check(last.status() == QualityRun.Status.VIOLATED && last.trigger().equals("pianificata")
                            && last.problems().size() == 1 && last.problems().getFirst().ruleId().equals("orfani")
                            && last.problems().getFirst().violations() == 1, "qualità: violazione " + last.results());
                }
            } catch (Exception ex) {
                fail("qualità: storia " + ex);
            }
            List<Notifications.Entry> fresh = Notifications.all().subList(0, Math.max(0, Notifications.all().size()
                    - before));
            check(fresh.stream().anyMatch(n -> n.level() == Notifications.Level.WARNING
                    && n.title().contains(set.name()) && n.text().contains("Ordini senza cliente")
                    && n.text().contains("1 chiave orfana")), "qualità: notifica della violazione " + fresh);
            check(fresh.stream().anyMatch(n -> n.level() == Notifications.Level.OK && n.title().contains(set.name())),
                    "qualità: notifica del controllo riuscito " + fresh);
            QualityWindow w = QualityWindow.show(app);
            waitFor(w::loaded, 100, () -> {
                w.select(set.name());
                check(w.ruleCount() == 6, "qualità: regole mostrate " + w.ruleCount());
                check(w.runCount() >= 2, "qualità: storia mostrata " + w.runCount());
                check(!w.lastOutcome(set.rules().get(1)).equals("—"), "qualità: ultimo esito perso");
                // La stessa regola con un'altra colonna non prende l'esito di quella di prima.
                check(w.lastOutcome(QualityRule.notNull("nome", "clienti", "credito")).equals("—"),
                        "qualità: esito di un'altra regola");
                refusedDraft(w, () -> {
                    snapshot.accept(w.stage(), base + "-qualita.png");
                    w.tabs().getSelectionModel().select(1);
                    later(0.3, () -> {
                        snapshot.accept(w.stage(), base + "-qualita-storia.png");
                        w.stage().close();
                        trace();
                    });
                });
            });
        }));
    }

    /** Una query rifiutata lascia il modulo aperto, con il testo scritto e il motivo; corretta, si salva. */
    private void refusedDraft(QualityWindow w, Runnable then) {
        String wrong = "SELECT id FROM clienti WHERE credito < 0;\nSELECT 34 AS prova;";
        String right = "SELECT id FROM clienti WHERE credito < -1";
        var rules = FileFermi.rules(w.stage().getScene().getRoot());
        rules.getSelectionModel().select(5);
        for (var n : FileFermi.rulesPane(w.stage().getScene().getRoot()).lookupAll(".button")) {
            if (n instanceof Button b && I18n.t("an.edit").equals(b.getText())) {
                // Se la lettura della regola è già finita il modulo si apre dentro fire(): qui bloccherebbe la
                // prova, e dentro un'animazione non si aprirebbe. Da solo, come con un clic, va sempre.
                Platform.runLater(b::fire);
            }
        }
        waitFor(() -> ruleForm() != null, 50, () -> later(0.3, () -> {
            DialogPane form = ruleForm();
            if (form == null) {
                then.run();
                return;
            }
            TextArea sql = (TextArea) form.lookup(".code-area");
            Button save = (Button) form.lookupButton(form.getButtonTypes().getFirst());
            sql.setText(wrong);
            save.fire();
            later(0.3, () -> {
                String why = I18n.t("quality.sqlcheck.severalStatements", "2");
                boolean said = form.lookupAll(".label").stream()
                        .anyMatch(n -> n instanceof Label l && why.equals(l.getText()));
                check(ruleForm() == form && sql.getText().equals(wrong) && said, "qualità: query rifiutata, modulo aperto="
                        + (ruleForm() == form) + " motivo mostrato=" + said + " testo=" + sql.getText());
                System.out.println("SMOKE analisi: query di qualità rifiutata, modulo aperto=" + (ruleForm() == form)
                        + " motivo mostrato=" + said);
                snapshot.accept((Stage) form.getScene().getWindow(), base + "-qualita-rifiuto.png");
                sql.setText(right);
                save.fire();
                waitFor(() -> right.equals(savedSql()), 50, () -> {
                    check(ruleForm() == null && right.equals(savedSql()), "qualità: query corretta non salvata: "
                            + savedSql());
                    then.run();
                });
            });
        }));
    }

    /** Il modulo di una regola, se è aperto. */
    private static DialogPane ruleForm() {
        return Window.getWindows().stream().filter(w -> w.getScene() != null)
                .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance).map(DialogPane.class::cast)
                .filter(p -> p.lookup(".code-area") instanceof TextArea).findFirst().orElse(null);
    }

    private String savedSql() {
        try {
            return Automation.of(app).qualitySettings().store().byName("Negozio in ordine").orElseThrow().rules()
                    .stream().filter(r -> r.id().equals("negativi")).findFirst().orElseThrow().sql();
        } catch (Exception e) {
            return String.valueOf(e);
        }
    }

    // ------------------------------------------------------------------ traccia

    private void trace() {
        Automation a = Automation.of(app);
        try {
            a.trace().setEnabled(profile.id(), true);
        } catch (Exception e) {
            fail("traccia: " + e);
        }
        app.sessions().disconnect(profile.id());
        a.trace().clear();
        CompletableFuture<?> q = app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().query("SELECT COUNT(*) FROM clienti WHERE nome <> 'password'", 1);
            } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        q.whenComplete((x, e) -> Platform.runLater(() -> {
            if (e != null) {
                fail("traccia: query " + e);
            }
            List<TraceEvent> events = a.trace().events();
            check(events.stream().anyMatch(t -> t.sql().contains("FROM clienti")), "traccia: manca la query "
                    + events.size());
            TraceWindow w = TraceWindow.show(app, profile);
            later(0.5, () -> {
                check(w.rows() >= 1, "traccia: pannello vuoto");
                snapshot.accept(w.stage(), base + "-traccia.png");
                w.stage().close();
                try {
                    a.trace().setEnabled(profile.id(), false);
                } catch (Exception ex) {
                    fail("traccia: " + ex);
                }
                end();
            });
        }));
    }

    // ------------------------------------------------------------------ attrezzi

    private static Stage topStage(String titlePrefix) {
        return javafx.stage.Window.getWindows().stream().filter(w -> w instanceof Stage s && s.getTitle() != null
                && s.getTitle().startsWith(titlePrefix) && s.isShowing()).map(w -> (Stage) w).findFirst().orElse(null);
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE analisi problema: " + what);
    }

    private void waitFor(BooleanSupplier condition, int tries, Runnable then) {
        if (condition.getAsBoolean()) {
            then.run();
        } else if (tries <= 0) {
            fail("attesa scaduta");
            then.run();
        } else {
            later(0.1, () -> waitFor(condition, tries - 1, then));
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private void end() {
        System.out.println("SMOKE analisi: problemi=" + failures);
        finish.accept(failures.isEmpty());
    }
}
