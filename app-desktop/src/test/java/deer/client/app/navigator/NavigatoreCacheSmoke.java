package deer.client.app.navigator;

import deer.client.app.AppContext;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.MetadataCache;
import deer.client.engine.MetadataService;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.util.Duration;

/**
 * Il modo «navigatore-cache» della prova dell'interfaccia: il
 * navigator legge i figli dei nodi dalla cache condivisa del profilo. Conta
 * le letture di liste di nodi ({@link MetadataCache#nodeReads()}) e misura il
 * tempo dall'apertura della cartella delle tabelle alle voci nell'albero:
 *
 * <ol>
 *   <li>prima apertura, nel navigator della finestra: lettura vera;</li>
 *   <li>un secondo navigator, come in un'altra finestra: nessuna lettura;</li>
 *   <li>il primo navigator dopo che l'albero è stato ricostruito
 *       ({@link NavigatorPane#reload()}): nessuna lettura;</li>
 *   <li>«Aggiorna» sulla cartella: una lettura sola, quella della cartella;</li>
 *   <li>«Aggiorna» sulla connessione, e poi {@link NavigatorPane#reload()}: restano
 *       aperte le tabelle aperte e resta scelta la colonna scelta, alla stessa
 *       altezza; con tutte le tabelle scelte restano scelte tutte; un nodo chiuso
 *       mentre si rilegge resta chiuso. Stampa il blocco più lungo del
 *       thread JavaFX;</li>
 *   <li>un DDL eseguito da Deer Client: la cache si svuota da sé e chi apre
 *       dopo vede la tabella nuova. Si salta in sola lettura.</li>
 *   <li>l'età massima scelta nelle preferenze arriva alla cache già creata;</li>
 *   <li>nella «Ricerca nel database» una seconda ricerca partita mentre la
 *       prima è in corso la sostituisce: nella lista restano solo i suoi
 *       risultati.</li>
 *   <li>in una riga stretta si accorcia prima il dettaglio e poi il nome.</li>
 * </ol>
 *
 * Sul database di {@code scripts/perf-home.py} o di {@code scripts/smoke-home.py}.
 */
public final class NavigatoreCacheSmoke {
    private static final String NEW_TABLE = "smoke_navigatore_cache";
    private static final long TIMEOUT_MS = 120_000;

    private final AppContext app;
    private final NavigatorPane first;
    private final Supplier<NavigatorPane> another;
    private final ConnectionProfile profile;
    private final Consumer<Boolean> finish;
    private final List<String> failures = new ArrayList<>();
    private final MetadataCache[] cacheAtStart = new MetadataCache[1];
    private String firstTable;

    /**
     * @param first il navigator della finestra
     * @param another crea un altro navigator sulla stessa applicazione
     */
    public NavigatoreCacheSmoke(AppContext app, NavigatorPane first, Supplier<NavigatorPane> another,
            ConnectionProfile profile, Consumer<Boolean> finish) {
        this.app = app;
        this.first = first;
        this.another = another;
        this.profile = profile;
        this.finish = finish;
    }

    /** Il tempo di un'apertura e la cartella aperta. */
    private record Opened(TreeItem<NavValue> folder, double ms) {}

    public void run() {
        narrowRow();
        openTables(first, a -> {
            int tables = a.folder().getChildren().size();
            if (a.folder().getChildren().getFirst().getValue() instanceof NavValue.Meta m) {
                firstTable = m.node().name();
            }
            int readsFirst = cache().nodeReads();
            cacheAtStart[0] = cache();
            NavigatorPane second = another.get();
            openTables(second, b -> {
                int readsSecond = cache().nodeReads();
                first.reload();
                openTables(first, c -> {
                    int readsReopened = cache().nodeReads();
                    line("NAVIGATORE tabelle=%d prima-apertura=%.1f ms secondo-navigator=%.1f ms "
                            + "riapertura=%.1f ms letture=%d poi %d poi %d", tables, a.ms(), b.ms(), c.ms(),
                            readsFirst, readsSecond, readsReopened);
                    if (readsFirst != 2) {
                        failures.add("la prima apertura doveva leggere due liste (connessione e cartella): "
                                + readsFirst);
                    }
                    if (readsSecond != readsFirst) {
                        failures.add("il secondo navigator ha riletto: " + readsFirst + " → " + readsSecond);
                    }
                    if (readsReopened != readsSecond) {
                        failures.add("la riapertura ha riletto: " + readsSecond + " → " + readsReopened);
                    }
                    if (b.folder().getChildren().size() != tables || c.folder().getChildren().size() != tables) {
                        failures.add("i navigator vedono tabelle diverse");
                    }
                    lists(c.folder(), () -> refresh(c.folder(), tables, second));
                });
            });
        });
    }

    /** Il nome di una colonna resta intero finché c'è un dettaglio da accorciare. */
    private void narrowRow() {
        HBox row = NavigatorPane.node(new Region(), "nome", "varchar(80) NOT NULL");
        new Scene(new Group(row));
        row.applyCss();
        Region name = (Region) row.getChildren().get(1);
        Region detail = (Region) row.getChildren().get(2);
        double whole = name.prefWidth(-1);
        double all = whole + detail.maxWidth(-1) + 2 * row.getSpacing();
        for (double width : new double[] {all + 50, all - 40, whole + 2 * row.getSpacing() + 5}) {
            row.resize(width, 24);
            row.layout();
            line("NAVIGATORE riga=%.0f nome=%.1f di %.1f dettaglio=%.1f di %.1f", width, name.getWidth(), whole,
                    detail.getWidth(), detail.maxWidth(-1));
            if (name.getWidth() < whole) {
                failures.add("il nome si accorcia prima del dettaglio, a " + width);
            }
            if (width > all && detail.getWidth() < detail.maxWidth(-1)) {
                failures.add("il dettaglio non è intero anche se ci sta");
            }
        }
        row.resize(whole, 24);
        row.layout();
        if (detail.getWidth() > 1 || name.getWidth() >= whole) {
            failures.add("senza dettaglio da accorciare tocca al nome");
        }
    }

    /**
     * La sola lista delle tabelle, senza l'albero: dalla cache, e tre volte
     * dal servizio dei metadati, che è ciò che ogni apertura costava prima.
     */
    private void lists(TreeItem<NavValue> folder, Runnable then) {
        MetaNode node = ((NavValue.Meta) folder.getValue()).node();
        app.sessions().connect(profile).thenCompose(s -> {
            MetadataService md;
            try {
                md = s.metadata();
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.<Void>failedFuture(e);
            }
            long start = System.nanoTime();
            return cache().children(md, node).thenCompose(cached -> {
                double fromCache = (System.nanoTime() - start) / 1e6;
                double[] direct = new double[3];
                CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
                for (int i = 0; i < direct.length; i++) {
                    int run = i;
                    chain = chain.thenCompose(v -> {
                        long t = System.nanoTime();
                        return md.children(node).thenAccept(list -> direct[run] = (System.nanoTime() - t) / 1e6);
                    });
                }
                return chain.thenRun(() -> line("NAVIGATORE lista nodi=%d dalla-cache=%.2f ms "
                        + "dal-servizio=%.1f, %.1f e %.1f ms", cached.size(), fromCache, direct[0], direct[1],
                        direct[2]));
            });
        }).whenComplete((v, error) -> Platform.runLater(() -> {
            if (error != null) {
                fail("lista delle tabelle: " + error.getMessage());
            } else {
                then.run();
            }
        }));
    }

    /** «Aggiorna» sulla cartella delle tabelle: una lettura, quella della cartella. */
    private void refresh(TreeItem<NavValue> folder, int tables, NavigatorPane second) {
        int before = cache().nodeReads();
        int lists = cache().nodeLists();
        long start = System.nanoTime();
        first.refreshItem(folder);
        whenLoaded(first, folder, start, "«Aggiorna» sulla cartella", ms -> {
            int after = cache().nodeReads();
            line("NAVIGATORE aggiorna-cartella=%.1f ms letture=%d poi %d", ms, before, after);
            if (after != before + 1) {
                failures.add("«Aggiorna» sulla cartella doveva fare una lettura: " + before + " → " + after);
            }
            if (cache().nodeLists() != lists) {
                failures.add("«Aggiorna» sulla cartella doveva lasciare le altre liste: " + lists + " → "
                        + cache().nodeLists());
            }
            if (folder.getChildren().size() != tables) {
                failures.add("dopo «Aggiorna» le tabelle sono " + folder.getChildren().size());
            }
            keepsOpen(folder, () -> afterDdl(second));
        });
    }

    /** Quante tabelle si aprono per la prova dei nodi che restano aperti. */
    private static final int OPEN_TABLES = 60;

    private TreeView<NavValue> firstTree() {
        @SuppressWarnings("unchecked")
        TreeView<NavValue> tree = (TreeView<NavValue>) first.lookup(".tree-view");
        return tree;
    }

    /** Dopo un aggiornamento restano aperti i nodi di prima e resta la selezione. */
    private void keepsOpen(TreeItem<NavValue> folder, Runnable then) {
        TreeView<NavValue> tree = firstTree();
        List<TreeItem<NavValue>> tables = folder.getChildren();
        int middle = tables.size() / 2;
        TreeItem<NavValue> last = tables.getLast();
        tree.getSelectionModel().clearAndSelect(tree.getRow(last));
        List<TreeItem<NavValue>> some = List.copyOf(tables.subList(middle, Math.min(tables.size(),
                middle + OPEN_TABLES)));
        some.forEach(t -> t.setExpanded(true));
        tables.getFirst().setExpanded(true);
        await(() -> some.stream().noneMatch(first::loading) && !first.loading(tables.getFirst()), "tabelle aperte", () -> {
            if (tree.getSelectionModel().getSelectedItem() != last
                    || tree.getSelectionModel().getSelectedIndex() != tree.getRow(last)) {
                failures.add("aprire le tabelle sopra sposta la selezione da " + last.getValue().label() + " a "
                        + tree.getSelectionModel().getSelectedItem());
            }
            TreeItem<NavValue> columns = some.getLast().getChildren().getFirst();
            columns.setExpanded(true);
            await(() -> !first.loading(columns), "colonne", () -> {
                TreeItem<NavValue> column = columns.getChildren().getLast();
                tree.getSelectionModel().clearAndSelect(tree.getRow(column));
                tree.scrollTo(tree.getRow(column) - 5);
                after(200, () -> {
                    String before = opened(tree);
                    line("NAVIGATORE aperti prima: %s", before);
                    TreeItem<NavValue> connection = find(tree.getRoot());
                    measured("aggiorna-connessione", () -> first.refreshItem(connection), before, () ->
                            measured("ricostruisci", first::reload, before, () -> allSelected(then)));
                });
            });
        });
    }

    /** Aggiorna, aspetta che l'albero torni come prima e dice quanto si è fermato il thread JavaFX. */
    private void measured(String what, Runnable update, String before, Runnable then) {
        boolean[] on = {true};
        double[] longest = {0};
        long[] last = {System.nanoTime()};
        Runnable[] beat = new Runnable[1];
        beat[0] = () -> {
            long now = System.nanoTime();
            longest[0] = Math.max(longest[0], (now - last[0]) / 1e6);
            last[0] = now;
            if (on[0]) {
                Platform.runLater(beat[0]);
            }
        };
        long start = System.nanoTime();
        update.run();
        double call = (System.nanoTime() - start) / 1e6;
        beat[0].run();
        TreeView<NavValue> tree = firstTree();
        String[] now = {""};
        awaitOr(10_000, () -> (now[0] = opened(tree)).equals(before), () -> {
            double ms = (System.nanoTime() - start) / 1e6;
            after(300, () -> {
                on[0] = false;
                now[0] = opened(tree);
                line("NAVIGATORE %s=%.1f ms chiamata=%.1f ms blocco-piu-lungo=%.1f ms dopo: %s", what, ms, call,
                        longest[0], now[0]);
                if (!now[0].equals(before)) {
                    failures.add(what + ": i nodi aperti o la selezione non sono quelli di prima");
                }
                then.run();
            });
        });
    }

    /** Quanti nodi sono aperti e quale voce è scelta, con la sua altezza nella finestra. */
    private static String opened(TreeView<NavValue> tree) {
        int[] open = new int[1];
        count(tree.getRoot(), open);
        TreeItem<NavValue> item = tree.getSelectionModel().getSelectedItem();
        var flow = (javafx.scene.control.skin.VirtualFlow<?>) tree.lookup(".virtual-flow");
        return "nodi=" + open[0] + " righe=" + tree.getExpandedItemCount() + " scelte="
                + tree.getSelectionModel().getSelectedIndices().size() + " " + (item == null ? "nessuna"
                        : item.getValue().label() + "@" + tree.getRow(item)) + " prima-riga="
                + (flow.getFirstVisibleCell() == null ? -1 : flow.getFirstVisibleCell().getIndex());
    }

    private static void count(TreeItem<NavValue> item, int[] open) {
        for (TreeItem<NavValue> child : item.getChildren()) {
            if (child.isExpanded()) {
                open[0]++;
                count(child, open);
            }
        }
    }

    /** Con tutte le tabelle scelte l'aggiornamento le sceglie di nuovo tutte, senza fermare la finestra. */
    private void allSelected(Runnable then) {
        TreeView<NavValue> tree = firstTree();
        TreeItem<NavValue> connection = find(tree.getRoot());
        TreeItem<NavValue> folder = tablesFolder(connection);
        folder.getChildren().forEach(t -> t.setExpanded(false));
        int from = tree.getRow(folder) + 1;
        tree.getSelectionModel().clearSelection();
        tree.getSelectionModel().selectRange(from, from + folder.getChildren().size());
        tree.scrollTo(from);
        after(200, () -> measured("aggiorna-tutte-scelte", () -> first.refreshItem(connection), opened(tree),
                () -> closedWhileReading(connection, then)));
    }

    /** Chi chiude un nodo mentre si rilegge lo trova chiuso. */
    private void closedWhileReading(TreeItem<NavValue> connection, Runnable then) {
        first.refreshItem(connection);
        await(() -> !first.loading(connection), "connessione riletta", () -> {
            TreeItem<NavValue> folder = tablesFolder(connection);
            folder.setExpanded(false);
            after(500, () -> {
                line("NAVIGATORE chiuso-mentre-si-legge aperto=%s", folder.isExpanded());
                if (folder.isExpanded()) {
                    failures.add("un nodo chiuso durante l'aggiornamento si riapre");
                }
                folder.setExpanded(true);
                await(() -> !first.loading(folder), "tabelle", then);
            });
        });
    }

    private static TreeItem<NavValue> tablesFolder(TreeItem<NavValue> connection) {
        return connection.getChildren().stream().filter(i -> i.getValue() instanceof NavValue.Meta m
                && m.node().folderOf() == MetaKind.TABLE).findFirst().orElse(null);
    }

    private void after(double ms, Runnable then) {
        PauseTransition p = new PauseTransition(Duration.millis(ms));
        p.setOnFinished(e -> then.run());
        p.play();
    }

    private void await(BooleanSupplier done, String what, Runnable then) {
        awaitOr(TIMEOUT_MS, done, () -> {
            if (done.getAsBoolean()) {
                then.run();
            } else {
                fail("tempo scaduto: " + what);
            }
        });
    }

    /** Chiama {@code then} quando {@code done} è vero, o comunque dopo {@code ms}. */
    private void awaitOr(long ms, BooleanSupplier done, Runnable then) {
        long end = System.nanoTime() + ms * 1_000_000;
        Runnable[] look = new Runnable[1];
        look[0] = () -> {
            if (done.getAsBoolean() || System.nanoTime() > end) {
                then.run();
            } else {
                after(10, look[0]);
            }
        };
        look[0].run();
    }

    /** Un DDL eseguito da Deer Client: la cache si svuota e la prossima apertura vede la tabella nuova. */
    private void afterDdl(NavigatorPane second) {
        if (profile.readOnly()) {
            line("NAVIGATORE dopo-ddl saltato: connessione in sola lettura");
            preferences();
            return;
        }
        app.sessions().connect(profile).thenCompose(s -> s.execute(
                "CREATE TABLE " + NEW_TABLE + " (id INTEGER PRIMARY KEY)", ExecutionOptions.DEFAULT)
                // Senza auto-commit la connessione dei metadati vede il DDL solo dopo il commit.
                .thenCompose(r -> s.commit())).whenComplete((v, error) -> Platform.runLater(() -> {
                    if (error != null) {
                        fail("DDL non riuscito: " + error.getMessage());
                        return;
                    }
                    int lists = cache().nodeLists();
                    int before = cache().nodeReads();
                    if (cache() != cacheAtStart[0]) {
                        failures.add("la cache del profilo è stata sostituita");
                    }
                    if (lists != 0) {
                        failures.add("dopo il DDL restano " + lists + " liste nella cache");
                    }
                    second.reload();
                    openTables(second, d -> {
                        boolean seen = d.folder().getChildren().stream().anyMatch(i -> i.getValue()
                                instanceof NavValue.Meta m && m.node().name().equals(NEW_TABLE));
                        line("NAVIGATORE dopo-ddl liste-in-cache=%d letture=%d poi %d tabella-nuova=%s", lists,
                                before, cache().nodeReads(), seen ? "vista" : "assente");
                        if (!seen) {
                            failures.add("dopo il DDL il navigator non vede " + NEW_TABLE);
                        }
                        // Niente DROP: chiederebbe conferma; il database di prova si rifà a ogni corsa.
                        preferences();
                    });
                }));
    }

    /** L'età dei metadati scelta nelle preferenze vale subito per la cache del profilo. */
    private void preferences() {
        deer.client.app.Settings before = app.settings();
        java.time.Duration initial = cache().maxAge();
        app.updateSettings(before.withConnections(new deer.client.app.Settings.Connections(
                before.connections().connectTimeoutSeconds(), before.connections().editorConnection(),
                before.connections().historyRetentionDays(), 1)));
        java.time.Duration changed = cache().maxAge();
        app.updateSettings(before);
        line("NAVIGATORE eta-metadati iniziale=%s dopo-preferenze=%s ripristinata=%s", initial, changed,
                cache().maxAge());
        if (!changed.equals(java.time.Duration.ofMinutes(1))) {
            failures.add("l'età scelta nelle preferenze non arriva alla cache: " + changed);
        }
        if (!cache().maxAge().equals(initial)) {
            failures.add("l'età non torna quella di prima: " + cache().maxAge());
        }
        replacedSearch();
    }

    /** Due ricerche di seguito: la seconda annulla la prima e nella lista restano solo i suoi risultati. */
    private void replacedSearch() {
        if (firstTable == null) {
            fail("nessuna tabella da cercare");
            return;
        }
        deer.client.app.features.DatabaseSearchDialog dialog =
                new deer.client.app.features.DatabaseSearchDialog(app, h -> { });
        dialog.setConnection(profile);
        dialog.setText("*");
        dialog.restart();
        boolean firstRunning = dialog.searching();
        dialog.setText(firstTable);
        long start = System.nanoTime();
        dialog.restart();
        boolean[] done = new boolean[1];
        javafx.animation.Timeline poll = new javafx.animation.Timeline();
        poll.getKeyFrames().add(new javafx.animation.KeyFrame(Duration.millis(20), e -> {
            if (done[0] || dialog.searching()) {
                return;
            }
            done[0] = true;
            poll.stop();
            double ms = (System.nanoTime() - start) / 1e6;
            List<String> names = dialog.hits().stream().map(h -> h.name()).toList();
            String wanted = firstTable.toLowerCase(Locale.ROOT);
            long foreign = names.stream().filter(n -> !n.toLowerCase(Locale.ROOT).contains(wanted)).count();
            line("NAVIGATORE ricerca-sostituita prima-in-corso=%s seconda=%.1f ms risultati=%d estranei=%d",
                    firstRunning, ms, names.size(), foreign);
            if (names.isEmpty()) {
                failures.add("la seconda ricerca non trova " + firstTable);
            }
            if (foreign > 0) {
                failures.add("nella lista restano " + foreign + " risultati della prima ricerca");
            }
            end();
        }));
        poll.setCycleCount(javafx.animation.Animation.INDEFINITE);
        poll.play();
        timeout(() -> done[0], "ricerca nel database");
    }

    private MetadataCache cache() {
        return app.sessions().metadataCache(profile.id());
    }

    /** Apre la connessione e poi la cartella delle tabelle; il tempo è quello della cartella. */
    private void openTables(NavigatorPane pane, Consumer<Opened> then) {
        @SuppressWarnings("unchecked")
        TreeView<NavValue> tree = (TreeView<NavValue>) pane.lookup(".tree-view");
        TreeItem<NavValue> connection = tree == null ? null : find(tree.getRoot());
        if (connection == null) {
            fail("connessione non trovata nel navigator");
            return;
        }
        connection.setExpanded(true);
        whenLoaded(pane, connection, System.nanoTime(), "nodi della connessione", ignored -> {
            TreeItem<NavValue> folder = tablesFolder(connection);
            if (folder == null) {
                fail("cartella delle tabelle non trovata");
                return;
            }
            long start = System.nanoTime();
            folder.setExpanded(true);
            whenLoaded(pane, folder, start, "tabelle", ms -> {
                NavigatorPane.LoadTimes t = pane.lastLoad();
                if (t != null) {
                    line("NAVIGATORE costi prime-voci=%.1f ms tutte=%.1f ms costruzione=%.1f ms fx=%.1f ms",
                            t.firstMs(), t.allMs(), t.buildMs(), t.fxMs());
                }
                then.accept(new Opened(folder, ms));
            });
        });
    }

    private TreeItem<NavValue> find(TreeItem<NavValue> from) {
        for (TreeItem<NavValue> child : from.getChildren()) {
            if (child.getValue() instanceof NavValue.Connection c && c.profile().id().equals(profile.id())) {
                return child;
            }
            if (child.getValue() instanceof NavValue.Folder) {
                TreeItem<NavValue> found = find(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean loaded(NavigatorPane pane, TreeItem<NavValue> item) {
        return !pane.loading(item) && !item.getChildren().isEmpty() && item.getChildren().getFirst().getValue() instanceof NavValue.Meta;
    }

    /**
     * Chiama {@code then} quando sotto il nodo ci sono i figli veri, con i
     * millisecondi passati da {@code start}. Ascolta la lista dei figli, così
     * il tempo non dipende da quanto spesso si guarda.
     */
    private void whenLoaded(NavigatorPane pane, TreeItem<NavValue> item, long start, String what,
            Consumer<Double> then) {
        if (loaded(pane, item)) {
            then.accept((System.nanoTime() - start) / 1e6);
            return;
        }
        boolean[] done = new boolean[1];
        ListChangeListener<TreeItem<NavValue>> listener = new ListChangeListener<>() {
            @Override
            public void onChanged(Change<? extends TreeItem<NavValue>> change) {
                if (!done[0] && loaded(pane, item)) {
                    done[0] = true;
                    double ms = (System.nanoTime() - start) / 1e6;
                    item.getChildren().removeListener(this);
                    // Fuori dal cambiamento in corso: chi segue può toccare la stessa lista.
                    Platform.runLater(() -> then.accept(ms));
                }
            }
        };
        item.getChildren().addListener(listener);
        timeout(() -> done[0], what);
    }

    private void timeout(BooleanSupplier done, String what) {
        PauseTransition p = new PauseTransition(Duration.millis(TIMEOUT_MS));
        p.setOnFinished(e -> {
            if (!done.getAsBoolean()) {
                fail("tempo scaduto: " + what + " (letture " + cache().nodeReads() + ")");
            }
        });
        p.play();
    }

    private void fail(String why) {
        failures.add(why);
        end();
    }

    private void end() {
        failures.forEach(f -> System.out.println("NAVIGATORE ERRORE " + f));
        System.out.println(failures.isEmpty() ? "NAVIGATORE OK" : "NAVIGATORE FALLITO");
        finish.accept(failures.isEmpty());
    }

    private static void line(String format, Object... args) {
        System.out.println(String.format(Locale.ROOT, format, args));
    }
}
