package deer.client.app;

import deer.client.analysis.dashboard.Dashboard;
import deer.client.analysis.dashboard.DashboardStore;
import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.editor.FavoritesUi;
import deer.client.app.features.SqlTemplate;
import deer.client.app.shell.ShellSettings;
import deer.client.app.shell.Workspaces;
import deer.client.app.sqleditor.FavoriteQueries;
import deer.client.app.sync.ProfileCategory;
import deer.client.app.sync.ProfileDialog;
import deer.client.app.sync.ProfileFile;
import deer.client.app.sync.ProfileStores;
import deer.client.app.sync.ProfileTestHome;
import deer.client.app.sync.ProfileTransfer;
import deer.client.app.sync.SyncEngine;
import deer.client.connections.ConnectionStore;
import deer.client.connections.MasterPasswordCrypto;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javafx.animation.PauseTransition;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Il modo «profilo» di {@link UiSmoke}: due cartelle d'installazione. La
 * prima è l'app aperta (A), la seconda (B) è un altro computer che lavora sui
 * suoi file. A esporta il profilo cifrato e lo scrive nella cartella
 * sincronizzata dalla finestra; B sincronizza e riceve tutto, password
 * escluse; B aggiunge una preferita e ne toglie una; A sincronizza dalla
 * finestra, prende la nuova, e la tolta resta come conflitto; A la tiene e B
 * la riceve di nuovo; infine A importa un file cifrato di B con l'anteprima e
 * la connessione nuova dice che le serve la password.
 */
final class ProfiloSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private final List<Supplier<CompletableFuture<?>>> steps = new ArrayList<>();
    private ProfileDialog dialog;
    private Path work;
    private Path folder;
    private ProfileStores.Dirs b;
    private String passA;
    private String passB;

    ProfiloSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        try {
            String home = System.getenv("DEER_CLIENT_HOME");
            work = home == null ? Files.createTempDirectory("deer-profilo")
                    : Files.createDirectories(Path.of(home).resolveSibling("profilo"));
            folder = Files.createDirectories(work.resolve("cartella-sincronizzata"));
            b = ProfileTestHome.dirs(work.resolve("home-b"));
            // Passphrase casuali: nessuna credenziale scritta nella prova.
            passA = "pa-" + UUID.randomUUID();
            passB = "pb-" + UUID.randomUUID();
            fillA();
        } catch (Exception e) {
            fail("preparazione: " + e);
            end();
            return;
        }
        dialog = ProfileDialog.create(app, () -> { }, () -> window.switchWorkspace(""));
        dialog.dialog().show();
        steps.add(this::export);
        steps.add(this::syncA);
        steps.add(this::syncB);
        steps.add(this::changeBAndSyncA);
        steps.add(() -> exportCounts("dopo la sincronizzazione"));
        steps.add(this::keepDeleted);
        steps.add(this::importFromB);
        steps.add(() -> exportCounts("dopo l'importazione"));
        next(0);
    }

    /** Il profilo di A: una seconda connessione con la password salvata, e un po' di tutto il resto. */
    private void fillA() throws Exception {
        Path config = app.platform().directories().config();
        Path data = app.platform().directories().data();
        // Le preferenze su disco, come dopo la prima chiusura della finestra.
        app.updateSettings(app.settings());
        app.connections().save(new ConnectionProfile("magazzino", "Magazzino (PostgreSQL)", "postgresql",
                "localhost", 5432, "magazzino", "ada", "", Map.of(), Environment.TEST, "Prove", false, true, true));
        FavoritesUi.store(app).put(new FavoriteQueries.Favorite("f-londra", "Clienti di Londra", "",
                "SELECT * FROM clienti WHERE citta = 'Londra'", null));
        List<SqlTemplate> t = new ArrayList<>(app.templates().all());
        t.add(new SqlTemplate("oggi", "Gli ordini di oggi", "SELECT * FROM ordini WHERE creato >= date('now')"));
        app.templates().setAll(t);
        app.templates().save();
        new DashboardStore(config).save(Dashboard.of("Vendite", 3, List.of()));
        new Workspaces(data).write("Analisi", WorkspaceState.empty());
        ShellSettings.current().update(p -> p.withShortcuts(Map.of("menu.newScript", "Shortcut+Alt+N")));
        VirtualKeyStore.open(data).add("smoke-sqlite", new VirtualKey("", "ordini", List.of("cliente_id"), "",
                "clienti", List.of("id")));
    }

    private void next(int i) {
        if (i >= steps.size()) {
            end();
            return;
        }
        CompletableFuture<?> f;
        try {
            f = steps.get(i).get();
        } catch (RuntimeException e) {
            fail("passo " + (i + 1) + ": " + e);
            end();
            return;
        }
        f.whenComplete((v, e) -> Fx.later(() -> {
            if (e != null) {
                fail("passo " + (i + 1) + ": " + Fx.message(e));
            }
            // Il tempo che l'esito arrivi nella finestra.
            pause(0.8, () -> next(i + 1));
        }));
    }

    private static void pause(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private <T> T node(String id, Class<T> type) {
        return type.cast(dialog.dialog().getDialogPane().lookup("#" + id));
    }

    private void tab(int index) {
        dialog.tabs().getSelectionModel().select(index);
    }

    private void shot(String name) {
        dialog.dialog().getDialogPane().applyCss();
        dialog.dialog().getDialogPane().layout();
        UiSmoke.snapshot((Stage) dialog.dialog().getDialogPane().getScene().getWindow(), base + "-" + name + ".png");
    }

    private CompletableFuture<?> afterDelay(CompletableFuture<?> f) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        f.whenComplete((v, e) -> Fx.later(() -> pause(0.6, () -> {
            if (e != null) {
                done.completeExceptionally(e);
            } else {
                done.complete(null);
            }
        })));
        return done;
    }

    // ------------------------------------------------------------------ passi

    /** A esporta il profilo cifrato con una passphrase. */
    private CompletableFuture<?> export() {
        tab(0);
        node("profile-export-encrypt", CheckBox.class).setSelected(true);
        node("profile-export-pass", PasswordField.class).setText(passA);
        node("profile-export-repeat", PasswordField.class).setText(passA);
        Path file = work.resolve("profilo-a.json");
        return afterDelay(dialog.exportTo(file)).thenRun(() -> Fx.later(() -> {
            String status = node("profile-export-status", Label.class).getText();
            System.out.println("SMOKE profilo esporta: " + status);
            try {
                String text = Files.readString(file);
                check(ProfileFile.encrypted(file), "il file esportato non è cifrato");
                check(!text.contains("Magazzino") && !text.contains(passA), "il file cifrato si legge in chiaro");
                ProfileFile.Document doc = ProfileFile.read(file, passA.toCharArray());
                long categories = doc.entries().stream().map(ProfileFile.Entry::category).distinct().count();
                System.out.println("SMOKE profilo esportato: elementi=" + doc.entries().size() + " categorie="
                        + categories);
                check(categories == ProfileCategory.values().length, "mancano categorie: " + categories);
            } catch (Exception e) {
                fail("esportazione: " + e);
            }
            shot("esporta");
            unnamed();
        }));
    }

    /** Ogni controllo che prende il fuoco, in tutte e tre le schede, ha un nome per i lettori di schermo. */
    private void unnamed() {
        List<String> missing = new ArrayList<>();
        for (javafx.scene.control.Tab t : dialog.tabs().getTabs()) {
            walk(t.getContent(), missing);
        }
        System.out.println("SMOKE profilo controlli senza nome=" + missing);
        check(missing.isEmpty(), "controlli senza nome: " + missing);
    }

    private static void walk(javafx.scene.Node n, List<String> missing) {
        if (n == null) {
            return;
        }
        if (deer.client.app.ui.A11y.needsName(n) && !(n instanceof javafx.scene.control.ScrollPane)) {
            missing.add(n.getClass().getSimpleName() + (n.getId() == null ? "" : "#" + n.getId()));
        }
        if (n instanceof javafx.scene.control.ScrollPane sp) {
            walk(sp.getContent(), missing);
        } else if (n instanceof javafx.scene.Parent p && !(n instanceof javafx.scene.control.Control)) {
            for (javafx.scene.Node c : p.getChildrenUnmodifiable()) {
                walk(c, missing);
            }
        }
    }

    /** A sceglie la cartella e sincronizza dalla finestra. */
    private CompletableFuture<?> syncA() {
        tab(2);
        node("profile-sync-folder", TextField.class).setText(folder.toString());
        node("profile-sync-machine", TextField.class).setText("Portatile");
        return afterDelay(dialog.syncNow()).thenRun(() -> Fx.later(() -> {
            System.out.println("SMOKE profilo sincronizza A: " + node("profile-sync-status", Label.class).getText());
            check(files(folder) == 1, "nella cartella non c'è il file di A");
        }));
    }

    /** B, un'altra cartella d'installazione, sincronizza e riceve tutto. */
    private CompletableFuture<?> syncB() {
        return CompletableFuture.runAsync(() -> {
            try {
                SyncEngine.Report r = engineB().sync();
                var items = ProfileStores.readAll(b, EnumSet.allOf(ProfileCategory.class));
                var mine = ProfileStores.readAll(deer.client.app.sync.ProfileSync.dirs(app), EnumSet.allOf(ProfileCategory.class));
                long same = mine.values().stream().filter(i -> items.containsKey(i.id())
                        && items.get(i.id()).hash().equals(i.hash())).count();
                System.out.println("SMOKE profilo B: presi=" + r.applied().size() + " da=" + r.machines()
                        + " uguali=" + same + "/" + mine.size() + " conflitti=" + r.conflicts().size());
                check(same == mine.size(), "B non ha tutto il profilo di A");
                check(r.conflicts().isEmpty(), "conflitti alla prima sincronizzazione di B");
                check(items.containsKey("connections/magazzino") && items.containsKey("favorites/f-londra")
                        && items.containsKey("snippets/oggi") && items.containsKey("dashboards/Vendite")
                        && items.containsKey("workspaces/Analisi") && items.containsKey("keymap/menu.newScript")
                        && items.containsKey("virtual-keys/smoke-sqlite"), "in B manca qualcosa");
                String conn = Files.readString(b.config().resolve("connections.json"));
                check(!conn.toLowerCase(java.util.Locale.ROOT).contains("\"password\""),
                        "una password è arrivata in B");
            } catch (Exception e) {
                fail("B: " + e);
            }
        }, app.background());
    }

    /** B aggiunge una preferita e toglie quella di A; A sincronizza dalla finestra. */
    private CompletableFuture<?> changeBAndSyncA() {
        CompletableFuture<Void> onB = CompletableFuture.runAsync(() -> {
            try {
                FavoriteQueries f = new FavoriteQueries(b.config());
                f.put(new FavoriteQueries.Favorite("f-fisso", "Ordini grandi", "", "SELECT * FROM ordini "
                        + "WHERE importo > 1000", null));
                f.remove("f-londra");
                engineB().sync();
            } catch (Exception e) {
                fail("cambi in B: " + e);
            }
        }, app.background());
        return onB.thenCompose(v -> {
            CompletableFuture<CompletableFuture<Void>> started = new CompletableFuture<>();
            Fx.later(() -> started.complete(dialog.syncNow()));
            return started.thenCompose(x -> afterDelay(x));
        }).thenRun(() -> Fx.later(() -> {
            System.out.println("SMOKE profilo sincronizza A di nuovo: "
                    + node("profile-sync-status", Label.class).getText().replace('\n', ' '));
            FavoriteQueries f = FavoritesUi.store(app);
            check(f.byId("f-fisso").isPresent(), "A non ha preso la preferita di B");
            check(f.byId("f-londra").isPresent(), "A ha tolto da solo la preferita tolta in B");
            @SuppressWarnings("unchecked")
            ListView<Object> list = node("profile-sync-conflicts", ListView.class);
            System.out.println("SMOKE profilo conflitti=" + list.getItems().size());
            check(list.getItems().size() == 1, "il conflitto della preferita tolta non c'è");
            list.getSelectionModel().select(0);
            shot("conflitti");
        }));
    }

    /** A tiene la preferita; B la riceve di nuovo. */
    private CompletableFuture<?> keepDeleted() {
        node("profile-sync-keep", Button.class).fire();
        CompletableFuture<Void> waited = new CompletableFuture<>();
        pause(2.5, () -> waited.complete(null));
        return waited.thenRunAsync(() -> {
            try {
                engineB().sync();
                boolean back = new FavoriteQueries(b.config()).byId("f-londra").isPresent();
                System.out.println("SMOKE profilo preferita tenuta da A e tornata in B=" + back);
                check(back, "la preferita tenuta da A non è tornata in B");
            } catch (Exception e) {
                fail("B dopo la scelta: " + e);
            }
        }, app.background()).thenRun(() -> Fx.later(() -> check(
                node("profile-sync-conflicts", ListView.class).getItems().isEmpty(), "il conflitto è rimasto")));
    }

    /** B esporta un file cifrato con una connessione nuova; A lo importa con l'anteprima. */
    private CompletableFuture<?> importFromB() {
        Path file = work.resolve("profilo-b.json");
        CompletableFuture<Void> onB = CompletableFuture.runAsync(() -> {
            try {
                ConnectionStore store = new ConnectionStore(b.config());
                store.load();
                store.save(new ConnectionProfile("archivio", "Archivio (PostgreSQL)", "postgresql", "localhost",
                        5432, "archivio", "ada", "", Map.of(), Environment.DEV, "", false, true, true));
                addSnippet(b, "fisso", "SELECT count(*) FROM ordini");
                Files.writeString(b.config().resolve("execution.json"), "{\"selectLimit\":567}");
                Files.writeString(b.config().resolve("scrittura.json"), "{\"vim\":true}");
                ProfileTransfer.export(b, EnumSet.allOf(ProfileCategory.class), file, passB.toCharArray(),
                        MasterPasswordCrypto.DEFAULT_ITERATIONS);
            } catch (Exception e) {
                fail("esportazione di B: " + e);
            }
        }, app.background());
        return onB.thenCompose(v -> {
            CompletableFuture<CompletableFuture<Void>> started = new CompletableFuture<>();
            Fx.later(() -> {
                tab(1);
                started.complete(dialog.loadImport(file));
            });
            return started.thenCompose(this::afterDelay);
        }).thenCompose(v -> {
            CompletableFuture<CompletableFuture<Void>> started = new CompletableFuture<>();
            Fx.later(() -> {
                String status = node("profile-import-status", Label.class).getText();
                System.out.println("SMOKE profilo importa senza passphrase: " + status);
                check(node("profile-import-pass", PasswordField.class).getParent() instanceof HBox row
                        && row.isVisible(), "la passphrase non è stata chiesta");
                node("profile-import-pass", PasswordField.class).setText(passB);
                started.complete(dialog.loadImport(file));
            });
            return started.thenCompose(this::afterDelay);
        }).thenCompose(v -> {
            CompletableFuture<CompletableFuture<Void>> started = new CompletableFuture<>();
            Fx.later(() -> {
                @SuppressWarnings("unchecked")
                ListView<String> list = node("profile-import-list", ListView.class);
                System.out.println("SMOKE profilo anteprima: " + list.getItems());
                check(list.getItems().stream().anyMatch(s -> s.contains("Archivio")),
                        "l'anteprima non mostra la connessione nuova");
                check(list.getItems().stream().anyMatch(s -> s.contains("fisso")),
                        "l'anteprima non mostra lo snippet nuovo");
                shot("importa");
                started.complete(dialog.applyImport());
            });
            return started.thenCompose(this::afterDelay);
        }).thenRun(() -> Fx.later(() -> {
            String status = node("profile-import-status", Label.class).getText();
            System.out.println("SMOKE profilo importato: " + status.replace('\n', ' '));
            check(app.connections().byId("archivio").isPresent(), "la connessione di B non è arrivata");
            check(app.templates().find("fisso").isPresent(), "lo snippet di B non è arrivato");
            // Le usa subito, o «OK» nelle preferenze riscriverebbe quelle di prima.
            Path config = app.platform().directories().config();
            check(deer.client.app.sqleditor.ExecutionPreferences.load(config).selectLimit() == 567,
                    "il limite proposto di B non è in uso");
            check(deer.client.app.sqleditor.WritingPreferences.load(config).vim(), "Vim di B non è in uso");
            check(status.contains("Archivio"), "non dice che la connessione nuova chiede la password");
            shot("importato");
        }));
    }

    /** I numeri di «Esporta» sono quelli del profilo com'è ora, senza riaprire la finestra. */
    private CompletableFuture<?> exportCounts(String when) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return ProfileStores.readAll(deer.client.app.sync.ProfileSync.dirs(app),
                        EnumSet.allOf(ProfileCategory.class)).values().stream()
                        .collect(java.util.stream.Collectors.groupingBy(i -> i.category(),
                                java.util.stream.Collectors.counting()));
            } catch (java.io.IOException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, app.background()).thenAccept(counts -> Fx.later(() -> {
            tab(0);
            List<String> wrong = new ArrayList<>();
            for (ProfileCategory c : ProfileCategory.values()) {
                String text = node("profile-export-" + c.id(), CheckBox.class).getText();
                if (!text.equals(I18n.t("profile.export.count", I18n.t(c.messageKey()), counts.getOrDefault(c, 0L)))) {
                    wrong.add(text + " invece di " + counts.getOrDefault(c, 0L));
                }
            }
            System.out.println("SMOKE profilo conteggi " + when + ": sbagliati=" + wrong);
            check(wrong.isEmpty(), "conteggi di «Esporta» " + when + ": " + wrong);
            shot("conteggi");
        }));
    }

    private SyncEngine engineB() {
        return new SyncEngine(b, folder, "Fisso", null, MasterPasswordCrypto.DEFAULT_ITERATIONS);
    }

    private static long files(Path dir) {
        try (Stream<Path> s = Files.list(dir)) {
            return s.count();
        } catch (java.io.IOException e) {
            return -1;
        }
    }

    private void check(boolean ok, String problem) {
        if (!ok) {
            fail(problem);
        }
    }

    private synchronized void fail(String problem) {
        failures.add(problem);
        System.out.println("SMOKE profilo PROBLEMA: " + problem);
    }

    private void end() {
        Fx.later(() -> {
            // Nessuna passphrase nei file scritti.
            for (Path root : List.of(work, app.platform().directories().config(), app.platform().directories().data())) {
                try (Stream<Path> s = Files.walk(root)) {
                    for (Path f : s.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json")).toList()) {
                        String text = Files.readString(f);
                        if (text.contains(passA) || text.contains(passB)) {
                            fail("una passphrase è in " + f.getFileName());
                        }
                    }
                } catch (Exception e) {
                    // La cartella può mancare: niente da controllare.
                }
            }
            if (dialog != null) {
                dialog.dialog().close();
            }
            System.out.println("SMOKE profilo: problemi=" + failures);
            UiSmoke.finishSmoke(app, window, failures.isEmpty());
        });
    }

    /** Uno snippet scritto nel file dei modelli di una cartella. */
    private static void addSnippet(ProfileStores.Dirs d, String name, String text) throws java.io.IOException {
        deer.client.app.features.SqlTemplates t = new deer.client.app.features.SqlTemplates(d.config());
        List<SqlTemplate> all = new ArrayList<>(t.all());
        all.add(new SqlTemplate(name, "", text));
        t.setAll(all);
        t.save();
    }
}
