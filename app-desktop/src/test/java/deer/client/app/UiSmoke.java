package deer.client.app;

import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.filerule.FileRule;
import deer.client.core.ConnectionProfile;
import deer.client.core.perf.FxThreadGuard;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;
import javafx.stage.Stage;
import javafx.util.Duration;
import javax.imageio.ImageIO;

/**
 * Prova di fumo dell'interfaccia vera, con la finestra principale e le classi
 * di produzione: apre un editor sulla prima connessione, esegue una query,
 * aspetta i risultati, salva uno screenshot e la sessione. Con «restore»
 * controlla invece che la sessione salvata sia tornata. Esce con 0 se va
 * tutto bene. Si lancia con {@code ./gradlew :app-desktop:uiSmoke}.
 */
public final class UiSmoke extends Application {
    private static final String SQL = "SELECT c.nome, COUNT(*) AS ordini, ROUND(SUM(o.importo), 2) AS totale\n"
            + "FROM clienti c JOIN ordini o ON o.cliente_id = c.id\nGROUP BY c.nome ORDER BY totale DESC";

    @Override
    public void start(Stage stage) throws Exception {
        // Un errore in un callback JavaFX può lasciare la prova verde anche se
        // la finestra si è rotta. Nei modi controllati dalla CI deve fermare la JVM di prova.
        if (System.getProperty("deerclient.filerule") != null) {
            Thread.currentThread().setUncaughtExceptionHandler((thread, error) -> {
                System.err.println("Errore non gestito sul thread " + thread.getName());
                error.printStackTrace();
                System.exit(1);
            });
        }
        String mode = getParameters().getRaw().isEmpty() ? "query" : getParameters().getRaw().get(0);
        String png = System.getProperty("smoke.png", "ui-smoke.png");
        // La guardia JDBC è accesa in ogni modo, prima dell'AppContext: avvolge anche la storia
        // delle query. Annota e lascia passare; -Ddeerclient.fxguard=off la spegne, =fail rifiuta.
        if (System.getProperty(FxThreadGuard.PROPERTY) == null) {
            FxThreadGuard.setMode(FxThreadGuard.Mode.RECORD);
        }
        FxThreadGuard.reset();
        if (List.of("perf", "budget", "sessione-lunga").contains(mode)
                && System.getProperty(deer.client.app.editor.GridWarmup.PROPERTY) == null) {
            // Misurano blocchi, tempi e memoria di altro: il riscaldamento della griglia cadrebbe in mezzo.
            System.setProperty(deer.client.app.editor.GridWarmup.PROPERTY, "off");
        }
        if (mode.equals("budget")) {
            BudgetSmoke.prepare();
        }
        if (mode.equals("finestre-lente")) {
            FinestreLenteSmoke.prepare();
        }
        if (mode.equals("finestre-ferme")) {
            // Prima dell'AppContext, che sceglie l'archivio delle password.
            ArchivioFermo.prepare();
        }
        if (mode.equals("controlli-lenti")) {
            ControlliLentiSmoke.prepare();
        }
        if (mode.equals("file-lenti")) {
            FileLentiSmoke.prepare();
        }
        if (mode.equals("file-lenti-preferiti")) {
            // Prima dell'AppContext, che legge i modelli SQL appena parte.
            FileLentiPreferitiSmoke.prepare();
        }
        if (mode.equals("file-lenti-finestre")) {
            FileLentiFinestreSmoke.prepare();
        }
        if (mode.equals("file-lenti-dati")) {
            FileLentiDatiSmoke.prepare();
        }
        FakeAiProvider fakeAi = mode.equals("assistente-lento") || mode.equals("assistente-fermo")
                ? AssistenteLentoSmoke.prepare("smoke-sqlite") : null;
        if (mode.equals("spazi-lenti")) {
            SpaziLentiSmoke.prepare();
        }
        AppContext app = new AppContext();
        I18n.init(app.settings().language());
        if (mode.equals("lingue") || mode.equals("pulsanti")) {
            // La lingua scelta per la prova. Il Locale predefinito resta del sistema, come all'avvio vero.
            String lang = getParameters().getRaw().size() > 1 ? getParameters().getRaw().get(1) : "it";
            I18n.init(lang);
        }
        if (mode.equals("visual")) {
            VisualSmoke.prepare();
        }
        if (mode.equals("file-lenti-finestre")) {
            // Come DeerClientApp: senza, la prima finestra che la chiede rileggerebbe jdbc-trace.json
            // sul thread JavaFX e la misura le darebbe un fermo che nell'app è all'avvio.
            deer.client.app.automation.Automation.start(app);
        }
        if (mode.equals("restore") || mode.equals("salvataggi")) {
            // Come EarlyContext: chi ripristina la sessione la trova già letta. Solo per loro, o
            // resterebbe in attesa e una lettura successiva la troverebbe vecchia.
            app.preloadWorkspace();
        }
        // Come DeerClientApp, che li legge fuori dal thread JavaFX prima della finestra.
        MainWindowExtras.preload(app);
        // Da qui il thread JavaFX non accede ai file. Non prima: l'app vera prepara i servizi su un
        // altro thread (EarlyContext), la prova li ha appena preparati qui.
        FileRule.start();
        // Come DeerClientApp. Con -Dgriglia.timer=windows i fotogrammi partono come su Windows.
        if ("windows".equals(System.getProperty("griglia.timer"))) {
            FramePacing.install(TimerDiWindows::new,
                    Boolean.parseBoolean(System.getProperty(FramePacing.PROPERTY, "true")));
        } else {
            FramePacing.install();
        }
        MainWindow window = new MainWindow(app, stage);
        Fx.setOwner(stage);
        stage.setTitle("Deer Client");
        stage.setScene(window.scene());
        stage.setWidth(1280);
        stage.setHeight(800);
        stage.show();
        if (mode.equals("restore")) {
            window.restoreWorkspace();
            // editorTabs materializza anche gli editor ripristinati in attesa di selezione.
            later(1.5, () -> {
                List<SqlEditorTab> tabs = window.editorTabs().getTabs().stream()
                        .filter(SqlEditorTab.class::isInstance).map(SqlEditorTab.class::cast).toList();
                boolean ok = tabs.stream().anyMatch(t -> t.code().getText().contains("GROUP BY c.nome")
                        && t.profile().isPresent());
                snapshot(stage, png);
                System.out.println("SMOKE restore: editor ripristinati=" + tabs.size() + " query ritrovata=" + ok);
                finish(app, window, ok);
            });
            return;
        }
        ConnectionProfile profile = app.connections().all().getFirst();
        if (mode.equals("file-lenti-dati")) {
            new FileLentiDatiSmoke(stage, app, window, profile, ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("file-lenti")) {
            new FileLentiSmoke(stage, app, window, profile, ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("file-lenti-finestre")) {
            new FileLentiFinestreSmoke(stage, app, profile, ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("script-lenti")) {
            new ScriptLentiSmoke(app, window, ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("shots")) {
            // Per gli screenshot del README: la query e il navigator aperto fino a una tabella.
            window.openEditor(profile, SQL, true);
            expand(stage.getScene().getRoot(), List.of("Prove", profile.name(), "Tabelle", "ordini"), 0, null,
                    () -> poll(stage, app, window, profile, png, 0));
            return;
        }
        if (mode.equals("features")) {
            featuresMode(stage, app, window, profile, png);
            return;
        }
        if (mode.equals("tour")) {
            String frames = System.getProperty("tour.frames", "");
            new UiTour(stage, app, window, profile, java.nio.file.Path.of(png),
                    frames.isEmpty() ? null : java.nio.file.Path.of(frames)).run();
            return;
        }
        if (mode.equals("perf")) {
            UiPerf[] perf = new UiPerf[1];
            perf[0] = new UiPerf(stage, window, profile, () -> finish(app, window, perf[0].failures().isEmpty()));
            Platform.runLater(perf[0]::run);
            return;
        }
        if (mode.equals("budget")) {
            BudgetSmoke[] budget = new BudgetSmoke[1];
            budget[0] = new BudgetSmoke(stage, window, profile,
                    () -> finish(app, window, budget[0].failures().isEmpty()));
            Platform.runLater(budget[0]::run);
            return;
        }
        if (mode.equals("griglia-prestazioni")) {
            GrigliaPrestazioniSmoke[] griglia = new GrigliaPrestazioniSmoke[1];
            griglia[0] = new GrigliaPrestazioniSmoke(stage, window, profile,
                    () -> finish(app, window, griglia[0].failures().isEmpty()));
            Platform.runLater(griglia[0]::run);
            return;
        }
        if (mode.equals("valori")) {
            // Con DEER_SMOKE_POSTGRES=porta/database/utente su un PostgreSQL locale di prova, senza password.
            String server = System.getenv("DEER_SMOKE_POSTGRES");
            String[] at = server == null ? null : server.split("/");
            ConnectionProfile on = at == null ? profile : new ConnectionProfile("smoke-pg-valori", "Valori", "postgresql",
                    "localhost", Integer.parseInt(at[0]), at[1], at[2], "", java.util.Map.of(),
                    deer.client.core.Environment.DEV, "Prove", false, true, false,
                    deer.client.core.ConnectionOptions.DEFAULTS);
            java.util.List<String> failures = new java.util.ArrayList<>();
            new deer.client.app.editor.ValoriCertiSmoke(stage, app, (node, page) -> window.openObject(on, node, page), on,
                    failures, () -> finish(app, window, failures.isEmpty())).run();
            return;
        }
        if (mode.equals("lob")) {
            Platform.runLater(new LobSmoke(stage, app, window)::run);
            return;
        }
        if (mode.equals("script-grande")) {
            List<String> raw = getParameters().getRaw();
            ScriptGrandeSmoke[] big = new ScriptGrandeSmoke[1];
            big[0] = new ScriptGrandeSmoke(stage, window, profile, raw.subList(1, raw.size()),
                    () -> finish(app, window, big[0].failures().isEmpty()));
            Platform.runLater(big[0]::run);
            return;
        }
        if (mode.equals("salvataggi")) {
            SalvataggiSmoke[] saves = new SalvataggiSmoke[1];
            // La prova chiude da sé finestra e applicazione: sono ciò che prova.
            saves[0] = new SalvataggiSmoke(stage, app, window, () -> exit(saves[0].failures().isEmpty()));
            Platform.runLater(saves[0]::run);
            return;
        }
        if (mode.equals("sessione-lunga")) {
            new deer.client.app.editor.SessioneLungaSmoke(stage, app, (p, sql) -> window.openEditor(p, sql, true),
                    window::closeTab, profile, getParameters().getRaw(), ok -> finish(app, window, ok))
                    .windows(window::newWindow, w -> {
                        MainWindow other = (MainWindow) w;
                        if (!other.close()) {
                            return false;
                        }
                        other.stage().hide();
                        return true;
                    }).dialogs(SchedeSessioneLunga.windows(window))
                    .others(() -> List.copyOf(window.editorTabs().getTabs()),
                            p -> SchedeSessioneLunga.kinds(window, app, p)).run();
            return;
        }
        if (mode.equals("plugins")) {
            pluginsMode(app, window, png);
            return;
        }
        if (mode.equals("connections")) {
            new ConnectionsSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("connessioni2")) {
            new ConnessioniSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("editing")) {
            editingMode(stage, app, window, profile, png);
            return;
        }
        if (mode.equals("paginechiave")) {
            keysetMode(stage, app, window, profile);
            return;
        }
        if (mode.equals("file-lenti-preferiti")) {
            new FileLentiPreferitiSmoke(stage, app, window, profile, ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("a11y")) {
            List<String> raw = getParameters().getRaw();
            new A11ySmoke(stage, app, window, profile, raw.size() > 1 && raw.get(1).equals("dark") ? "dark" : "light",
                    png).run();
            return;
        }
        if (mode.equals("lingue")) {
            new LingueSmoke(stage, app, window, profile, I18n.locale().getLanguage(), png).run();
            return;
        }
        if (mode.equals("pulsanti")) {
            new PulsantiSmoke(stage, app, window, profile, I18n.locale().getLanguage(), png).run();
            return;
        }
        if (mode.equals("tastiera")) {
            new TastieraSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("spazio")) {
            new deer.client.app.editor.SpazioSmoke(stage, app, (node, page) -> window.openObject(profile, node, page),
                    profile, png, ok -> finish(app, window, ok), UiSmoke::snapshot).run();
            return;
        }
        if (mode.equals("vista")) {
            new VistaSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("admin")) {
            new AdminSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("visual")) {
            new VisualSmoke(stage, app, window, profile).run();
            return;
        }
        if (mode.equals("home")) {
            new HomeSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("script")) {
            new deer.client.app.shell.ScriptsPaneSmoke(app, ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("interfaccia")) {
            new InterfacciaSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("analisi")) {
            new deer.client.app.insight.AnalisiSmoke(app, new deer.client.app.insight.InsightHost() {
                @Override
                public void openEditor(ConnectionProfile p, String sql) {
                    window.openEditor(p, sql, false);
                }

                @Override
                public void openObject(ConnectionProfile p, deer.client.db.MetaNode n) {
                    window.openObject(p, n, deer.client.app.objects.ObjectEditorTab.Page.PROPERTIES);
                }
            }, profile, png, ok -> finish(app, window, ok), UiSmoke::snapshot).run();
            return;
        }
        if (mode.equals("strumenti2")) {
            new StrumentiSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("ai-locale")) {
            new LocalAiSmoke(stage, app, window, png).run();
            return;
        }
        if (mode.equals("ai2")) {
            new AiSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("scrittura")) {
            new deer.client.app.editor.ScritturaSmoke(stage, app, (p, sql) -> window.openEditor(p, sql, false),
                    window::openFileAt, profile, png, ok -> finish(app, window, ok), UiSmoke::snapshot).run();
            return;
        }
        if (mode.equals("catalogo-condiviso")) {
            new deer.client.app.editor.CatalogoCondivisoSmoke(stage, app, (p, sql) -> window.openEditor(p, sql, false),
                    profile, ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("attesa-completamento")) {
            new CompletionAttesaSmoke(stage, ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("piccoli-difetti")) {
            new PiccoliDifettiSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("navigatore-cache")) {
            new deer.client.app.navigator.NavigatoreCacheSmoke(app, window.navigatorPane(),
                    () -> new deer.client.app.navigator.NavigatorPane(app, window), profile,
                    ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("fasi")) {
            new deer.client.app.editor.FasiSmoke(stage, (p, sql) -> window.openEditor(p, sql, false),
                    (node, page) -> window.openObject(profile, node, page), profile, png,
                    ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("perf-latenza")) {
            new deer.client.app.editor.LatenzaSmoke(stage, app, (p, sql) -> window.openEditor(p, sql, false),
                    (p, node) -> window.openObject(p, node, deer.client.app.objects.ObjectEditorTab.Page.DATA),
                    getParameters().getRaw(), ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("fasi-esterne")) {
            new deer.client.app.editor.FasiEsterneSmoke(stage, app, (p, sql) -> window.openEditor(p, sql, false),
                    getParameters().getRaw(), ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("origine")) {
            new deer.client.app.editor.OrigineSmoke(stage, app, (p, sql) -> window.openEditor(p, sql, false),
                    getParameters().getRaw(), ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("chiusura-forzata")) {
            new deer.client.app.editor.ChiusuraForzataSmoke(stage, (p, sql) -> window.openEditor(p, sql, false),
                    profile, png, ok -> finish(app, window, ok), UiSmoke::snapshot).run();
            return;
        }
        if (mode.equals("esecuzione")) {
            new deer.client.app.editor.EsecuzioneSmoke(stage, app, (p, sql) -> window.openEditor(p, sql, false), profile, png,
                    ok -> finish(app, window, ok), UiSmoke::snapshot).run();
            return;
        }
        if (mode.equals("file")) {
            new FileSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("griglia")) {
            new deer.client.app.editor.GrigliaSmoke(stage, app, (node, page) -> window.openObject(profile, node, page),
                    profile, png, ok -> new deer.client.app.editor.RiletturaSmoke(stage, app,
                            (node, page) -> window.openObject(profile, node, page), sql -> window.openEditor(profile, sql, true),
                            profile, reread -> new deer.client.app.editor.AnteprimaSmoke(stage, app,
                                    (p, node) -> window.openObject(p, node, deer.client.app.objects.ObjectEditorTab.Page.DATA),
                                    (p, sql) -> window.openEditor(p, sql, true),
                                    preview -> new deer.client.app.editor.CopiaGriglieSmoke(stage, app,
                                            (node, page) -> window.openObject(profile, node, page),
                                            sql -> window.openEditor(profile, sql, true), profile, window::close,
                                            copied -> finish(app, window, ok && reread && preview && copied)).run())
                                    .run()).run(),
                    UiSmoke::snapshot).run();
            return;
        }
        if (mode.equals("debug")) {
            new DebugSmoke(stage, ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("note")) {
            new NoteSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("profilo")) {
            new ProfiloSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("aiuto")) {
            new AiutoSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("anonimizza")) {
            new deer.client.app.anonymize.AnonimizzaSmoke(app, png, ok -> finish(app, window, ok),
                    UiSmoke::snapshot).run();
            return;
        }
        if (mode.equals("finestre-lente")) {
            new FinestreLenteSmoke(app, window, profile).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("controlli-lenti")) {
            new ControlliLentiSmoke(app, stage).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("finestre-ferme")) {
            new FinestreFermeSmoke(app, profile).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("notebook")) {
            new deer.client.app.notebook.NotebookSmoke(stage, app, window::newNotebook,
                    (f, then) -> window.openNotebook(f, false, then), profile,
                    png, ok -> finish(app, window, ok), UiSmoke::snapshot).run();
            return;
        }
        if (mode.equals("export-lenti") || mode.equals("export-fermi")) {
            new ExportLentiSmoke(stage, app, window, profile, mode.equals("export-lenti"),
                    ok -> finish(app, window, ok)).run();
            return;
        }
        if (mode.equals("modello")) {
            new deer.client.app.model.ModelloSmoke(app, profile, png, ok -> finish(app, window, ok),
                    UiSmoke::snapshot).run();
            return;
        }
        if (mode.equals("nosql")) {
            new deer.client.app.nosql.NoSqlSmoke(stage, app, window.noSqlWorkbench(), window::openNonSql,
                    window::connectionsChangedForTest, p -> window.openEditor(p, "", false), png, ok -> finish(app, window, ok), UiSmoke::snapshot).run();
            return;
        }
        if (mode.equals("tools")) {
            toolsMode(app, window, profile, png);
            return;
        }
        if (mode.equals("simulazione")) {
            new SimulazioneSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("simulazione-interna")) {
            new SimulazioneInternaSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("assistente-lento")) {
            new AssistenteLentoSmoke(app, window, profile, fakeAi).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("assistente-fermo")) {
            new AssistenteFermoSmoke(app, window, profile, fakeAi).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("chiusura")) {
            ChiusuraSmoke closing = new ChiusuraSmoke(stage, app, window);
            Platform.runLater(closing::run);
            return;
        }
        if (mode.equals("cambio-workspace")) {
            new CambioWorkspaceSmoke(stage, app, window).run();
            return;
        }
        if (mode.equals("spazi-lenti")) {
            new SpaziLentiSmoke(app, window).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("spazi-fermi")) {
            new SpaziFermiSmoke(stage, app, window).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("ripristino")) {
            new RipristinoSmoke(stage, app, window, profile).run();
            return;
        }
        if (mode.equals("riapertura")) {
            new RiaperturaSmoke(stage, app, window, profile).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("solalettura")) {
            new SolaLetturaSmoke(stage, app, window, profile, png).run();
            return;
        }
        if (mode.equals("connessione-in-uso")) {
            new ConnessioneInUsoSmoke(stage, app, window, profile, png).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("sql-generato")) {
            SqlGeneratoSmoke.run(app, getParameters().getRaw().get(1), ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("transazione-aperta")) {
            TransazioneApertaSmoke.run(app, getParameters().getRaw().get(1), png,
                    ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("finestre-sql")) {
            new FinestreSqlSmoke(stage, app, profile, png).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("transazione-scheda")) {
            new TransazioneSchedaSmoke(stage, app, window, profile, png).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("schede")) {
            int tabs = getParameters().getRaw().size() > 1 ? Integer.parseInt(getParameters().getRaw().get(1)) : 20;
            new SchedeSmoke(stage, window, profile, tabs).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("apertura")) {
            new AperturaSmoke(window, profile).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("colori-sql")) {
            new ColoriSqlSmoke(stage, window, profile, png).run(ok -> finish(app, window, ok));
            return;
        }
        if (mode.equals("dettagli")) {
            new DettagliSmoke(app, stage, window, profile).run(ok -> finish(app, window, ok));
            return;
        }
        window.openEditor(profile, SQL, true);
        poll(stage, app, window, profile, png, 0);
    }

    /** Proprietà, Chiavi e Indici della tabella aperta: le prime tre pagine della sua scheda. */
    private static List<javafx.scene.control.Tab> structurePages(Parent root) {
        var pages = (javafx.scene.control.TabPane) root.lookup(".page-tabs");
        return List.copyOf(pages.getTabs().subList(0, 3));
    }

    private static boolean hasTable(javafx.scene.Node content) {
        if (content instanceof javafx.scene.control.TableView<?>) {
            return true;
        }
        return content instanceof Parent p && p.getChildrenUnmodifiable().stream().anyMatch(UiSmoke::hasTable);
    }

    /**
     * Le funzionalità di uso quotidiano, sulla connessione SQLite di prova: modifica
     * di una cella nell'editor della tabella e salvataggio, diagramma ER,
     * autocompletamento, formattazione, piano di esecuzione, export Excel.
     * Ogni passo scrive una riga SMOKE e uno screenshot accanto a {@code png}.
     */
    private void featuresMode(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        String base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        Parent root = stage.getScene().getRoot();
        List<String> failures = new ArrayList<>();
        Object[] editedId = new Object[1];
        deer.client.db.MetaNode ordini = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, "ordini", null,
                null, null, null, "", false);
        window.openObject(profile, ordini, deer.client.app.objects.ObjectEditorTab.Page.DATA);
        later(3.0, () -> {
            @SuppressWarnings("unchecked")
            var table = (javafx.scene.control.TableView<List<Object>>) root.lookup(".results .table-view");
            int idCol = columnIndex(table, "id");
            int amountCol = columnIndex(table, "importo");
            if (table == null || table.getItems().isEmpty() || idCol < 0 || amountCol < 0) {
                failures.add("dati della tabella non caricati");
                return;
            }
            // Aperta sui dati, la scheda non costruisce le pagine della struttura: nascono quando si scelgono.
            List<javafx.scene.control.Tab> structure = structurePages(root);
            if (structure.stream().anyMatch(t -> hasTable(t.getContent()))) {
                failures.add("pagine della struttura costruite senza aprirle");
            }
            editedId[0] = table.getItems().getFirst().get(idCol);
            table.edit(0, table.getColumns().get(amountCol));
            later(0.5, () -> {
                var field = (javafx.scene.control.TextField) table.lookup(".table-cell .text-field");
                if (field == null) {
                    failures.add("la cella non è entrata in modifica");
                    return;
                }
                field.setText("4242.5");
                field.fireEvent(new javafx.event.ActionEvent());
                later(0.5, () -> {
                    snapshot(stage, base + "-edit.png");
                    button(root, "✓ " + I18n.t("data.save")).fire();
                });
            });
        });
        later(6.0, UiSmoke::closeDialogs);
        later(6.3, () -> {
            int built = 0;
            for (javafx.scene.control.Tab t : structurePages(root)) {
                t.getTabPane().getSelectionModel().select(t);
                built += hasTable(t.getContent()) ? 1 : 0;
            }
            System.out.println("SMOKE struttura: pagine costruite quando si aprono=" + built);
            if (built != 3) {
                failures.add("pagine della struttura vuote dopo averle aperte: " + built + " su 3");
            }
        });
        later(6.5, () -> {
            try {
                var session = app.sessions().session(profile.id()).orElseThrow();
                var r = session.execute("SELECT importo FROM ordini WHERE id = " + editedId[0],
                        deer.client.engine.ExecutionOptions.DEFAULT).get();
                Object v = ((deer.client.db.ExecutionResult.Rows) r).rows().getFirst().getFirst();
                System.out.println("SMOKE modifica: id=" + editedId[0] + " importo salvato=" + v);
                if (!v.toString().startsWith("4242.5")) {
                    failures.add("la modifica non è stata salvata: " + v);
                }
            } catch (Exception e) {
                failures.add("verifica della modifica: " + e);
            }
            window.openErDiagram(profile, null, null);
        });
        later(9.5, () -> {
            var er = find(root, deer.client.app.widgets.ErDiagramView.class);
            int tables = er == null ? 0 : er.getModel().tables().size();
            int links = er == null ? 0 : er.getModel().links().size();
            System.out.println("SMOKE ER: tabelle=" + tables + " collegamenti=" + links);
            if (tables < 2 || links < 1) {
                failures.add("diagramma ER vuoto");
            }
            snapshot(stage, base + "-er.png");
            window.openEditor(profile, "SELECT o.id, o.\nFROM ordini o", false);
        });
        later(10.5, () -> {
            SqlEditorTab tab = editors(root).getLast();
            tab.code().moveTo(tab.code().getText().indexOf("o.\n") + 2);
            tab.code().requestFocus();
            tab.complete();
        });
        later(12.5, () -> {
            SqlEditorTab tab = editors(root).getLast();
            tab.complete();
        });
        later(13.5, () -> {
            var list = root.getScene().getWindow() == null ? null : findPopupList();
            int items = list == null ? 0 : list.getItems().size();
            System.out.println("SMOKE completamento: proposte=" + items);
            if (items == 0) {
                failures.add("nessuna proposta di completamento");
            }
            snapshot(stage, base + "-completion.png");
            SqlEditorTab tab = editors(root).getLast();
            // Correzioni rapide da tastiera: Alt+Invio apre il menu.
            tab.code().replaceText("select 1 where 1 = null");
            tab.code().moveTo(tab.code().getLength());
            javafx.event.Event.fireEvent(tab.code(), new javafx.scene.input.KeyEvent(
                    javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", javafx.scene.input.KeyCode.ENTER,
                    false, false, true, false));
            var menus = javafx.stage.Window.getWindows().stream()
                    .filter(w -> w instanceof javafx.scene.control.ContextMenu).toList();
            if (menus.isEmpty()) {
                failures.add("Alt+Invio non apre le correzioni rapide");
            }
            menus.forEach(javafx.stage.Window::hide);
            tab.code().replaceText("select c.nome, count(*) totale from clienti c join ordini o on o.cliente_id = "
                    + "c.id where o.importo > 10 and c.citta = 'Londra' group by c.nome order by 2 desc");
            tab.formatSql();
        });
        later(14.5, () -> {
            SqlEditorTab tab = editors(root).getLast();
            String text = tab.code().getText();
            System.out.println("SMOKE formattazione: righe=" + text.lines().count());
            if (!text.contains("\nFROM") || !text.startsWith("SELECT")) {
                failures.add("formattazione non applicata");
            }
            tab.code().moveTo(0);
            tab.explain(false);
        });
        later(15.5, () -> {
            SqlEditorTab tab = editors(root).getLast();
            String plan = root.lookupAll(".output").stream()
                    .map(n -> n instanceof javafx.scene.control.TextArea area ? area.getText()
                            : n instanceof deer.client.app.editor.PlanTextView view ? view.getText() : "")
                    .filter(t -> t.contains("SCAN") || t.contains("SEARCH")).findFirst().orElse("");
            System.out.println("SMOKE piano: " + plan.lines().findFirst().orElse("(vuoto)"));
            if (plan.isEmpty()) {
                failures.add("piano di esecuzione vuoto");
            }
            var diagram = tab.planDiagram().graph();
            System.out.println("SMOKE diagramma: operazioni=" + diagram.boxes().size());
            if (diagram.boxes().isEmpty()) {
                failures.add("diagramma del piano vuoto");
            }
            snapshot(stage, base + "-plan.png");
            tab.runCurrent();
        });
        later(17.5, () -> {
            ResultsView view = find(editors(root).getLast().getContent(), ResultsView.class);
            try {
                java.nio.file.Path xlsx = java.nio.file.Files.createTempFile("deer-smoke", ".xlsx");
                int n = deer.client.app.transfer.ExportTask.write(view.snapshotRows(), xlsx,
                        part -> deer.client.transfer.Exporters.open(deer.client.transfer.ExportFormat.XLSX, part,
                                deer.client.transfer.ExportOptions.defaults()), () -> false);
                long size = java.nio.file.Files.size(xlsx);
                System.out.println("SMOKE export: righe=" + n + " byte xlsx=" + size);
                if (n == 0 || size == 0) {
                    failures.add("export vuoto");
                }
                java.nio.file.Files.delete(xlsx);
            } catch (java.io.IOException e) {
                failures.add("export: " + e);
            }
            // Calcola e Testo sul risultato appena mostrato.
            view.lookupAll(".toggle-button").stream().map(t -> (javafx.scene.control.ToggleButton) t)
                    .filter(t -> I18n.t("results.calc").equals(t.getText())).forEach(t -> t.fire());
            @SuppressWarnings("unchecked")
            var grid = (javafx.scene.control.TableView<List<Object>>) view.lookup(".table-view");
            if (grid != null) {
                grid.getSelectionModel().selectAll();
            }
        });
        later(18.5, () -> {
            ResultsView view = find(editors(root).getLast().getContent(), ResultsView.class);
            var calc = find(view, deer.client.app.features.AggregatePanel.class);
            String calcText = calc == null ? "" : calc.text();
            snapshot(stage, base + "-calc.png");
            // «Testo» sta nel menu «Vista» della griglia.
            view.setTextView(true);
            var text = find(view, deer.client.app.features.TextResultsView.class);
            String grid = text == null ? "" : text.text();
            System.out.println("SMOKE calcola: " + calcText.replace('\n', ' '));
            System.out.println("SMOKE testo: righe=" + grid.lines().count());
            if (calcText.isBlank() || calc.result().count() == 0) {
                failures.add("pannello Calcola vuoto");
            }
            if (!grid.contains("|") && grid.lines().count() < 3) {
                failures.add("vista testo vuota");
            }
            snapshot(stage, base + "-text.png");
            // Modello SQL: «sel» + Tab.
            SqlEditorTab tab = editors(root).getLast();
            tab.code().replaceText("sel");
            tab.code().moveTo(3);
            boolean expanded = tab.expandTemplate();
            System.out.println("SMOKE modello: espanso=" + expanded + " testo=" + tab.code().getText().replace('\n', ' '));
            if (!expanded || !tab.code().getText().toUpperCase(java.util.Locale.ROOT).startsWith("SELECT")) {
                failures.add("modello sel non espanso");
            }
            deer.client.db.MetaNode clienti = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, "clienti",
                    null, null, null, null, "", false);
            window.editTable(profile, clienti);
        });
        later(20.0, () -> {
            var designer = find(root, deer.client.app.features.TableDesigner.class);
            int columns = designer == null ? 0 : designer.currentSpec().columns().size();
            System.out.println("SMOKE progettista: colonne=" + columns);
            if (columns < 3) {
                failures.add("progettista senza colonne");
            }
            snapshot(stage, base + "-designer.png");
            window.compareSchemas(profile, null);
        });
        later(21.0, () -> {
            snapshot(stage, base + "-compare.png");
            for (javafx.scene.control.Menu m : ((javafx.scene.control.MenuBar) root.lookup(".menu-bar")).getMenus()) {
                for (javafx.scene.control.MenuItem i : m.getItems()) {
                    if (I18n.t("menu.queryLog").equals(i.getText())) {
                        i.fire();
                    }
                }
            }
            var log = find(root, deer.client.app.features.QueryLogView.class);
            int entries = log == null ? 0 : log.entries().size();
            System.out.println("SMOKE log query: voci=" + entries);
            if (entries == 0) {
                failures.add("log delle query vuoto");
            }
        });
        later(22.0, () -> {
            snapshot(stage, base + "-log.png");
            // Chiude la transazione aperta, così la finestra si chiude senza chiedere.
            app.sessions().session(profile.id()).ifPresent(sess -> {
                try {
                    sess.rollback().get();
                } catch (Exception e) {
                    failures.add("rollback: " + e);
                }
            });
            System.out.println("SMOKE features: problemi=" + failures);
            finish(app, window, failures.isEmpty());
        });
    }

    /**
     * Ordinamento sul server della scheda Dati, modifica di un risultato
     * dell'editor SQL e finestra dell'assistente AI (senza provider: non
     * parte nessuna richiesta).
     */
    private void editingMode(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        String base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        Parent root = stage.getScene().getRoot();
        List<String> failures = new ArrayList<>();
        deer.client.db.MetaNode ordini = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, "ordini", null,
                null, null, null, "", false);
        window.openObject(profile, ordini, deer.client.app.objects.ObjectEditorTab.Page.DATA);
        later(3.0, () -> {
            var table = resultsTable(root);
            int amountCol = columnIndex(table, "importo");
            if (table == null || amountCol < 0) {
                failures.add("dati della tabella non caricati");
                return;
            }
            var col = table.getColumns().get(amountCol);
            col.setSortType(javafx.scene.control.TableColumn.SortType.DESCENDING);
            table.getSortOrder().setAll(List.of(col));
        });
        later(5.5, () -> {
            var table = resultsTable(root);
            int amountCol = columnIndex(table, "importo");
            Object first = table == null || table.getItems().isEmpty() ? null
                    : table.getItems().getFirst().get(amountCol);
            String order = root.lookupAll(".text-field").stream()
                    .filter(n -> n instanceof javafx.scene.control.TextField f && f.getText() != null
                            && f.getText().contains("importo"))
                    .map(n -> ((javafx.scene.control.TextField) n).getText()).findFirst().orElse("");
            System.out.println("SMOKE ordinamento server: ORDER BY=" + order + " prima riga importo=" + first);
            if (!order.contains("DESC") || first == null || !first.toString().startsWith("1500")) {
                failures.add("ordinamento sul server non applicato: " + order + " / " + first);
            }
            snapshot(stage, base + "-sort.png");
            window.openEditor(profile, "SELECT id, importo AS valore FROM ordini WHERE id <= 5", true);
        });
        later(9.0, () -> {
            var table = resultsTable(root);
            boolean editable = table != null && table.isEditable();
            System.out.println("SMOKE risultato modificabile: " + editable);
            if (!editable) {
                failures.add("il risultato da una sola tabella non è modificabile"
                        + (table == null || table.getTooltip() == null ? "" : ": " + table.getTooltip().getText()));
            }
            snapshot(stage, base + "-result-edit.png");
            int valueCol = columnIndex(table, "valore");
            if (!editable || valueCol < 0) {
                return;
            }
            table.edit(0, table.getColumns().get(valueCol));
            later(0.5, () -> {
                var field = (javafx.scene.control.TextField) table.lookup(".table-cell .text-field");
                if (field == null) {
                    failures.add("la cella del risultato non è entrata in modifica");
                    return;
                }
                field.setText("777.25");
                field.fireEvent(new javafx.event.ActionEvent());
                later(0.5, () -> button(root, "✓ " + I18n.t("data.save")).fire());
            });
        });
        later(12.0, UiSmoke::closeDialogs);
        later(13.0, () -> {
            try {
                var session = app.sessions().session(profile.id()).orElseThrow();
                var r = session.execute("SELECT importo FROM ordini WHERE id = 1",
                        deer.client.engine.ExecutionOptions.DEFAULT).get();
                Object v = ((deer.client.db.ExecutionResult.Rows) r).rows().getFirst().getFirst();
                System.out.println("SMOKE modifica dal risultato: importo salvato=" + v);
                if (!v.toString().startsWith("777.25")) {
                    failures.add("la modifica del risultato non è stata salvata: " + v);
                }
            } catch (Exception e) {
                failures.add("verifica della modifica del risultato: " + e);
            }
            window.openEditor(profile, "SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id",
                    true);
        });
        later(16.5, () -> {
            var table = resultsTable(root);
            boolean editable = table != null && table.isEditable();
            String tip = table == null || table.getTooltip() == null ? "" : table.getTooltip().getText();
            System.out.println("SMOKE join in sola lettura: modificabile=" + editable + " motivo=" + tip);
            if (editable || tip.isEmpty()) {
                failures.add("un join non deve essere modificabile e deve dire perché");
            }
            editors(root).getLast().openAiAssistant();
        });
        later(18.5, () -> {
            javafx.stage.Window ai = javafx.stage.Window.getWindows().stream()
                    .filter(w -> w instanceof Stage s && s.getTitle() != null
                            && s.getTitle().startsWith(I18n.t("ai.title")))
                    .findFirst().orElse(null);
            String preview = ai == null ? "" : ai.getScene().getRoot().lookupAll(".text-area").stream()
                    .map(n -> ((javafx.scene.control.TextArea) n).getText())
                    .filter(t -> t.startsWith("[system]")).findFirst().orElse("");
            System.out.println("SMOKE assistente AI: finestra=" + (ai != null) + " anteprima="
                    + preview.length() + " caratteri");
            if (ai == null || !preview.contains("no tables selected")) {
                failures.add("finestra dell'assistente AI o anteprima mancante");
            }
            if (ai != null) {
                ((Stage) ai).close();
            }
        });
        later(19.5, () -> {
            app.sessions().session(profile.id()).ifPresent(sess -> {
                try {
                    sess.rollback().get();
                } catch (Exception e) {
                    failures.add("rollback: " + e);
                }
            });
            System.out.println("SMOKE editing: problemi=" + failures);
            finish(app, window, failures.isEmpty());
        });
    }

    /**
     * La scheda Dati per chiave primaria: dopo «Aggiorna», con la
     * struttura della tabella nota, la prima pagina ha 200 righe ordinate per
     * chiave e ogni «Carica altre righe» aggiunge le 200 dopo, fino alle 1000
     * righe di {@code ordini}, senza duplicati né buchi.
     */
    private void keysetMode(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile) {
        Parent root = stage.getScene().getRoot();
        List<String> failures = new ArrayList<>();
        deer.client.db.MetaNode ordini = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, "ordini", null,
                null, null, null, "", false);
        window.openObject(profile, ordini, deer.client.app.objects.ObjectEditorTab.Page.DATA);
        later(3.0, () -> {
            for (Node n : root.lookupAll(".tab-pane")) {
                for (Tab t : ((TabPane) n).getTabs()) {
                    if (t instanceof deer.client.app.objects.ObjectEditorTab o) {
                        o.loadData();
                    }
                }
            }
        });
        for (int i = 0; i < 4; i++) {
            later(5.0 + i * 1.5, () -> {
                var table = resultsTable(root);
                System.out.println("SMOKE pagine per chiave: righe prima del clic=" + (table == null ? -1
                        : table.getItems().size()));
                visibleButton(root, I18n.t("results.more")).ifPresentOrElse(javafx.scene.control.Button::fire,
                        () -> failures.add("«Carica altre righe» non visibile"));
            });
        }
        later(12.0, () -> {
            var table = resultsTable(root);
            int idCol = columnIndex(table, "id");
            List<Long> ids = new ArrayList<>();
            if (table != null && idCol >= 0) {
                table.getItems().forEach(r -> ids.add(((Number) r.get(idCol)).longValue()));
            }
            List<Long> expected = new ArrayList<>();
            for (long i = 1; i <= 1000; i++) {
                expected.add(i);
            }
            boolean more = visibleButton(root, I18n.t("results.more")).filter(b -> !b.isDisabled()).isPresent();
            var view = find(root, deer.client.app.editor.ResultsView.class);
            String source = view == null || view.serverSource() == null ? "" : view.serverSource().query();
            System.out.println("SMOKE pagine per chiave: righe=" + ids.size() + " altre=" + more + " query="
                    + source.replace('\n', ' '));
            if (!source.contains("ORDER BY")) {
                failures.add("la scheda Dati non è passata alle pagine per chiave");
            }
            if (!ids.equals(expected)) {
                failures.add("righe attese 1..1000 in ordine, trovate " + ids.size());
            }
            if (more) {
                failures.add("«Carica altre righe» attivo a risultato finito");
            }
            System.out.println("SMOKE paginechiave: problemi=" + failures);
            finish(app, window, failures.isEmpty());
        });
    }

    private static java.util.Optional<javafx.scene.control.Button> visibleButton(Parent root, String text) {
        return root.lookupAll(".button").stream().map(b -> (javafx.scene.control.Button) b)
                .filter(b -> text.equals(b.getText()) && isShowing(b)).findFirst();
    }

    @SuppressWarnings("unchecked")
    private static javafx.scene.control.TableView<List<Object>> resultsTable(Parent root) {
        // La griglia visibile: quella della scheda selezionata.
        for (Node n : root.lookupAll(".results .table-view")) {
            if (n.isVisible() && n.getScene() != null && n.localToScene(n.getBoundsInLocal()).getWidth() > 0
                    && isShowing(n)) {
                return (javafx.scene.control.TableView<List<Object>>) n;
            }
        }
        return null;
    }

    private static boolean isShowing(Node n) {
        for (Node p = n; p != null; p = p.getParent()) {
            if (!p.isVisible()) {
                return false;
            }
        }
        return n.getParent() != null && n.getScene() != null && n.getBoundsInParent().getWidth() > 0
                && n.localToScreen(0, 0) != null;
    }

    static int columnIndex(javafx.scene.control.TableView<List<Object>> table, String name) {
        if (table == null) {
            return -1;
        }
        for (int i = 0; i < table.getColumns().size(); i++) {
            var col = table.getColumns().get(i);
            if (col.getGraphic() instanceof javafx.scene.control.Label l && l.getText().equals(name)) {
                return i;
            }
        }
        return -1;
    }

    private static javafx.scene.control.Button button(Parent root, String text) {
        return root.lookupAll(".button").stream().map(b -> (javafx.scene.control.Button) b)
                .filter(b -> b.getText() != null && !b.getText().isBlank()
                        && text.replaceFirst("^✓ ", "").equals(b.getText().replaceFirst("^✓ ", "")))
                .findFirst().orElseThrow();
    }

    /** Chiude con OK le finestre di dialogo aperte (gli esiti mostrati con Fx.info). */
    private static void closeDialogs() {
        for (javafx.stage.Window w : List.copyOf(javafx.stage.Window.getWindows())) {
            if (w.getScene() != null && w.getScene().getRoot() instanceof javafx.scene.control.DialogPane pane) {
                System.out.println("SMOKE dialogo: " + pane.getHeaderText() + " — " + pane.getContentText());
                var ok = pane.lookupButton(javafx.scene.control.ButtonType.OK);
                if (ok instanceof javafx.scene.control.Button b) {
                    b.fire();
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    static javafx.scene.control.ListView<Object> findPopupList() {
        for (javafx.stage.Window w : javafx.stage.Window.getWindows()) {
            if (w instanceof javafx.stage.PopupWindow && w.isShowing() && w.getScene() != null) {
                Node list = w.getScene().getRoot().lookup(".completion-list");
                if (list instanceof javafx.scene.control.ListView<?> l) {
                    return (javafx.scene.control.ListView<Object>) l;
                }
            }
        }
        return null;
    }

    private void poll(Stage stage, AppContext app, MainWindow window, ConnectionProfile connection, String png,
            int attempt) {
        later(0.5, () -> {
            int rows = editors(stage.getScene().getRoot()).stream().findFirst()
                    .map(t -> find(t.getContent(), ResultsView.class)).map(ResultsView::rowCount).orElse(0);
            if (rows == 0 && attempt < 40) {
                poll(stage, app, window, connection, png, attempt + 1);
                return;
            }
            snapshot(stage, png);
            System.out.println("SMOKE query: righe nei risultati=" + rows);
            new SchedeSmoke(stage, window, connection, 6).run(ok -> new AperturaSmoke(window, connection)
                    .run(opened -> new ScriptLungoSmoke(app, window)
                            .run(fast -> new ColoriSqlSmoke(stage, window, connection, png)
                                    .run(colored -> IntroSmoke.run(png, shown -> finish(app, window,
                                            ok && opened && fast && colored && shown && rows == 3))))));
        });
    }

    /** Apre nel navigator, un livello alla volta, i nodi con queste etichette. */
    @SuppressWarnings("unchecked")
    static void expand(Parent root, List<String> path, int index,
            javafx.scene.control.TreeItem<deer.client.app.navigator.NavValue> from, Runnable done) {
        var tree = (javafx.scene.control.TreeView<deer.client.app.navigator.NavValue>) root.lookup(".tree-view");
        var start = from == null ? tree.getRoot() : from;
        if (index == path.size()) {
            tree.getSelectionModel().select(start);
            done.run();
            return;
        }
        later(index == 0 ? 0.5 : 1.5, () -> {
            var next = start.getChildren().stream().filter(i -> i.getValue().label().equals(path.get(index)))
                    .findFirst().orElse(null);
            if (next == null) {
                done.run();
                return;
            }
            next.setExpanded(true);
            expand(root, path, index + 1, next, done);
        });
    }

    /** Chiude come {@link #finish}, per i modi scritti in altre classi. */
    static void finishSmoke(AppContext app, MainWindow window, boolean ok) {
        finish(app, window, ok);
    }

    /**
     * Scrive una riga {@code SMOKE-JDBC <quante> <chiamata> <punto>} per ogni
     * punto che ha chiamato JDBC dal thread JavaFX durante la prova, poi
     * {@code SMOKE jdbc_dal_thread_grafico=<n>}.
     *
     * @return quante chiamate ha visto la guardia
     */
    public static int reportJdbc() {
        java.util.Map<String, Integer> where = new java.util.LinkedHashMap<>();
        List<FxThreadGuard.Violation> seen = FxThreadGuard.violations();
        for (FxThreadGuard.Violation v : seen) {
            where.merge(v.call() + " " + v.where(), 1, Integer::sum);
        }
        where.forEach((k, count) -> System.out.println("SMOKE-JDBC " + count + " " + k));
        if (Boolean.getBoolean("smoke.jdbc.pile")) {
            // Con -Dsmoke.jdbc.pile=true la pila della prima chiamata di ogni punto, per capire chi chiama.
            java.util.Set<String> shown = new java.util.HashSet<>();
            for (FxThreadGuard.Violation v : seen) {
                if (shown.add(v.call() + " " + v.where())) {
                    System.out.println("SMOKE-JDBC-PILA " + v.call());
                    v.stack().stream().filter(e -> e.getClassName().startsWith("deer.client.")).limit(12)
                            .forEach(e -> System.out.println("SMOKE-JDBC-PILA     " + e));
                }
            }
        }
        System.out.println("SMOKE jdbc_dal_thread_grafico=" + seen.size() + " guardia="
                + FxThreadGuard.mode().name().toLowerCase(java.util.Locale.ROOT));
        return seen.size();
    }

    private static void exit(boolean ok) {
        boolean clean = reportJdbc() == 0 & FileRule.report() == 0;
        System.out.println("SMOKE esito=" + (ok && clean ? "OK" : "FALLITO"));
        Platform.exit();
        System.exit(ok && clean ? 0 : 1);
    }

    private static void finish(AppContext app, MainWindow window, boolean ok) {
        // Come un comando dell'utente, la chiusura parte dal giro degli eventi fuori dall'animazione.
        Platform.runLater(() -> {
            boolean closed = window.close();
            app.close();
            // Una sola chiamata JDBC dal thread JavaFX fa fallire la prova, in ogni modo.
            // Lo stesso per un accesso ai file in un punto che non è in elenco.
            boolean clean = reportJdbc() == 0 & FileRule.report() == 0;
            System.out.println("SMOKE chiusura=" + closed + " esito=" + (ok && closed && clean ? "OK" : "FALLITO"));
            Platform.exit();
            System.exit(ok && closed && clean ? 0 : 1);
        });
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    static List<SqlEditorTab> editors(Parent root) {
        List<SqlEditorTab> out = new ArrayList<>();
        for (Node n : root.lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e && !out.contains(e)) {
                    out.add(e);
                }
            }
        }
        return out;
    }

    /** Il primo nodo del tipo dato sotto {@code node}, schede comprese; serve anche a {@link UiTour}. */
    static <T> T findNode(Node node, Class<T> type) {
        return find(node, type);
    }

    private static <T> T find(Node node, Class<T> type) {
        if (type.isInstance(node)) {
            return type.cast(node);
        }
        if (node instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                T found = find(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        if (node instanceof TabPane tp) {
            for (Tab t : tp.getTabs()) {
                if (t.getContent() != null) {
                    T found = find(t.getContent(), type);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Apre le finestre degli strumenti (transazione, driver, copia, export
     * multiplo, script, backup, lock, dashboard, ricerca nei dati) e la
     * finestra della connessione, e salva uno screenshot di ognuna.
     */
    private void toolsMode(AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        String base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        List<Runnable> opens = List.of(
                () -> deer.client.app.tools.TransactionDialog.show(app, profile),
                () -> deer.client.app.tools.DriverManagerDialog.show(app),
                () -> deer.client.app.tools.DataTransferDialog.show(app, profile),
                () -> deer.client.app.tools.MultiExportDialog.show(app, profile),
                () -> deer.client.app.tools.ScriptRunDialog.show(app, profile),
                () -> deer.client.app.tools.BackupDialog.show(app, profile, false),
                () -> app.plugins().byId("sqlserver").flatMap(p -> p.serverBackup())
                        .ifPresent(b -> deer.client.app.tools.ServerBackupDialog.show(app, profile, b)),
                () -> app.plugins().byId("oracle").flatMap(p -> p.dataPump())
                        .ifPresent(b -> deer.client.app.tools.DataPumpDialog.show(app, profile, b, false)),
                () -> deer.client.app.tools.LockMonitorDialog.show(app, profile),
                () -> deer.client.app.tools.DeadlockWindow.show(app, profile),
                () -> deer.client.app.tools.ServerDashboard.show(app, profile),
                () -> deer.client.app.tools.ServerHealthWindow.show(app, profile),
                () -> deer.client.app.tools.DataSearchDialog.show(app, profile, null, null),
                () -> new deer.client.app.features.SourceSearchDialog(app, profile, (p, n) -> { }).show(),
                () -> deer.client.app.tools.SensitiveScanDialog.show(app, profile, null),
                () -> deer.client.app.tools.SavedTasksDialog.show(app),
                () -> deer.client.app.tools.UpdateDialog.show(app),
                () -> deer.client.app.objects.InvalidObjectsDialog.show(app, profile,
                        app.plugins().byId(profile.driverId()).orElseThrow(), null, () -> { }));
        List<String> failures = new ArrayList<>();
        step(opens, 0, base, failures, () -> {
            // La finestra della connessione è modale: lo screenshot si prende dal ciclo annidato.
            later(1.5, () -> {
                List<javafx.stage.Window> open = new ArrayList<>(javafx.stage.Window.getWindows());
                for (javafx.stage.Window w : open) {
                    if (w instanceof Stage s && w != Fx.owner() && w.getScene() != null) {
                        for (String tab : List.of("SSH", "Proxy", "SSL")) {
                            selectTab(s.getScene().getRoot(), tab);
                            s.getScene().getRoot().applyCss();
                            s.getScene().getRoot().layout();
                            snapshot(s, base + "-conn-" + tab.toLowerCase(java.util.Locale.ROOT) + ".png");
                        }
                        checkSignIn(s, base, failures);
                        s.close();
                    }
                }
                System.out.println("SMOKE strumenti: problemi=" + failures);
                finish(app, window, failures.isEmpty());
            });
            javafx.application.Platform.runLater(() -> window.editConnection(profile));
        });
    }

    /**
     * La finestra dei plugin: si apre, elenca i plugin esterni della cartella
     * con il loro stato (per esempio «bloccato: non firmato») e i database
     * inclusi. Scrive una riga SMOKE per ogni plugin esterno.
     */
    private void pluginsMode(AppContext app, MainWindow window, String png) {
        String base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        List<String> failures = new ArrayList<>();
        java.util.Set<javafx.stage.Window> before = new java.util.HashSet<>(javafx.stage.Window.getWindows());
        later(1.0, () -> deer.client.app.tools.PluginManagerDialog.show(app));
        later(2.5, () -> {
            List<javafx.stage.Window> added = javafx.stage.Window.getWindows().stream()
                    .filter(w -> !before.contains(w)).toList();
            if (added.size() != 1 || !(added.getFirst() instanceof Stage s)) {
                failures.add("finestra dei plugin non aperta");
            } else {
                var table = (javafx.scene.control.TableView<?>) s.getScene().getRoot().lookup(".table-view");
                int expected = app.plugins().external().size() + (int) app.plugins().all().stream()
                        .filter(p -> !app.plugins().isExternal(p.id())).count();
                if (table == null || table.getItems().size() != expected) {
                    failures.add("righe della tabella: " + (table == null ? "nessuna tabella"
                            : table.getItems().size()) + " invece di " + expected);
                }
                for (var e : app.plugins().external()) {
                    System.out.println("SMOKE plugin " + e.file() + ": " + e.status() + " " + e.reason() + " "
                            + e.fingerprint());
                }
                snapshot(s, base + "-plugins.png");
                System.out.println("SMOKE finestra: " + s.getTitle());
                s.close();
            }
            System.out.println("SMOKE plugin: problemi=" + failures);
            finish(app, window, failures.isEmpty());
        });
    }

    private void step(List<Runnable> opens, int i, String base, List<String> failures, Runnable done) {
        if (i == opens.size()) {
            done.run();
            return;
        }
        java.util.Set<javafx.stage.Window> before = new java.util.HashSet<>(javafx.stage.Window.getWindows());
        later(1.5, () -> javafx.application.Platform.runLater(() -> {
            try {
                opens.get(i).run();
            } catch (RuntimeException e) {
                failures.add("finestra " + i + ": " + e);
            }
        }));
        later(2.5, () -> {
            List<javafx.stage.Window> added = javafx.stage.Window.getWindows().stream()
                    .filter(w -> !before.contains(w)).toList();
            if (added.isEmpty()) {
                failures.add("finestra " + i + " non aperta");
            }
            for (javafx.stage.Window w : added) {
                if (w instanceof Stage s) {
                    snapshot(s, base + "-tool" + i + ".png");
                    if (s.getScene().getRoot() instanceof javafx.scene.control.DialogPane dp) {
                        System.out.println("SMOKE avviso " + i + ": " + dp.getContentText());
                    }
                    System.out.println("SMOKE strumento " + i + ": " + s.getTitle());
                    s.close();
                }
            }
            step(opens, i + 1, base, failures, done);
        });
    }

    private static void selectTab(Parent root, String text) {
        for (javafx.scene.Node n : root.lookupAll(".tab-pane")) {
            if (n instanceof javafx.scene.control.TabPane tp) {
                tp.getTabs().stream().filter(t -> text.equals(t.getText())).findFirst()
                        .ifPresent(t -> tp.getSelectionModel().select(t));
            }
        }
    }

    static void snapshot(Stage stage, String path) {
        snapshot(stage.getScene(), path);
    }

    static void snapshot(Scene scene, String path) {
        WritableImage image = scene.snapshot(null);
        int w = (int) image.getWidth();
        int h = (int) image.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        PixelReader reader = image.getPixelReader();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.setRGB(x, y, reader.getArgb(x, y));
            }
        }
        try {
            ImageIO.write(out, "png", new File(path));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** La scelta del tipo di accesso c'è, e ogni errore di accesso ha il suo messaggio. */
    private static void checkSignIn(Stage s, String base, List<String> failures) {
        selectTab(s.getScene().getRoot(), I18n.t("conn.tab.signIn"));
        s.getScene().getRoot().applyCss();
        s.getScene().getRoot().layout();
        if (!(s.getScene().getRoot().lookup("#conn-signin-kind") instanceof javafx.scene.control.ComboBox<?> kind)
                || kind.getItems().isEmpty()) {
            failures.add("manca la scelta del tipo di accesso");
            return;
        }
        for (var problem : deer.client.connections.SignInProblem.values()) {
            String text = ExplanationTexts.text(deer.client.core.Explanation.of(problem, "x"));
            if (text.isBlank() || text.contains("reason.")) {
                failures.add("errore di accesso senza messaggio: " + problem);
            }
        }
        snapshot(s, base + "-conn-signin.png");
    }
}
