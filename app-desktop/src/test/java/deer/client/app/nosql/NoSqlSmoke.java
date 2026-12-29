package deer.client.app.nosql;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.navigator.NavValue;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.ReadOnlyMode;
import deer.client.db.nosql.KeyEdit;
import deer.client.db.nosql.KeyType;
import deer.client.db.nosql.KeyValue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.scene.Node;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Il modo «nosql» della prova dell'interfaccia, sui motori finti in memoria
 * ({@link FakeDocuments}, {@link FakeKeyValues}), registrati solo qui: nessun
 * server vero. Crea tre profili (documenti, chiavi, chiavi in sola lettura)
 * e prova navigator, griglia e albero JSON, filtro e proiezione, editor dei
 * comandi, indici, scritture confermate, import ed export JSON, scansione a
 * pagine con il conteggio, gli editor di ogni tipo, la scadenza, la console
 * con le conferme (una e due) e la sola lettura. Uno screenshot per passo.
 */
public final class NoSqlSmoke {
    private final Stage stage;
    private final AppContext app;
    private final NoSqlWorkbench workbench;
    private final Consumer<ConnectionProfile> openFromNavigator;
    private final Runnable connectionsChanged;
    private final Consumer<ConnectionProfile> openSqlEditor;
    private final String base;
    private final Consumer<Boolean> finish;
    private final BiConsumer<Stage, String> snapshot;
    private final List<String> failures = new ArrayList<>();
    private final FakeDocuments documents = new FakeDocuments();
    private final FakeKeyValues keyValues = new FakeKeyValues();
    private final RecordingConfirm confirm = new RecordingConfirm();
    private ConnectionProfile docProfile;
    private ConnectionProfile kvProfile;
    private ConnectionProfile roProfile;
    private DocumentWorkspace doc;
    private KeyValueWorkspace kv;
    private KeyValueWorkspace ro;
    private final List<Path> commandExports = new ArrayList<>();
    private Path exported;
    private Path previousPart;

    /**
     * @param openFromNavigator quello che fa il navigator al doppio clic su un profilo
     * @param connectionsChanged rilegge il navigator dopo che i profili sono cambiati
     * @param openSqlEditor apre un editor SQL sulla connessione data, come il menu
     */
    public NoSqlSmoke(Stage stage, AppContext app, NoSqlWorkbench workbench,
            Consumer<ConnectionProfile> openFromNavigator, Runnable connectionsChanged,
            Consumer<ConnectionProfile> openSqlEditor, String png, Consumer<Boolean> finish,
            BiConsumer<Stage, String> snapshot) {
        this.openSqlEditor = openSqlEditor;
        this.stage = stage;
        this.app = app;
        this.workbench = workbench;
        this.openFromNavigator = openFromNavigator;
        this.connectionsChanged = connectionsChanged;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.finish = finish;
        this.snapshot = snapshot;
    }

    private static ConnectionProfile profile(String id, String name, String driver, String db, boolean readOnly) {
        return new ConnectionProfile(id, name, driver, "", 0, db, "", "", Map.of(), Environment.DEV, "NoSQL",
                readOnly, true, false);
    }

    public void run() {
        try {
            app.noSql().register(documents);
            app.noSql().register(keyValues);
            workbench.setConfirm(confirm);
            docProfile = profile("smoke-doc", "Negozio (documenti)", FakeDocuments.ID, "negozio", false);
            kvProfile = profile("smoke-kv", "Cache (chiavi)", FakeKeyValues.ID, "0", false);
            roProfile = profile("smoke-kv-ro", "Cache in sola lettura", FakeKeyValues.ID, "0", true);
            app.connections().save(docProfile);
            app.connections().save(kvProfile);
            app.connections().save(roProfile);
        } catch (Exception e) {
            failures.add("profili: " + e);
            end();
            return;
        }
        connectionsChanged.run();
        waitFor(() -> navigatorItem("Negozio (documenti)") != null, 10, this::navigator, "profili nel navigator");
    }

    private TreeItem<?> navigatorItem(String name) {
        for (Node n : stage.getScene().getRoot().lookupAll(".tree-view")) {
            TreeItem<?> found = find(((TreeView<?>) n).getRoot(), name);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static TreeItem<?> find(TreeItem<?> item, String name) {
        if (item == null) {
            return null;
        }
        if (item.getValue() instanceof NavValue.Connection c && c.profile().name().equals(name)) {
            return item;
        }
        for (TreeItem<?> child : item.getChildren()) {
            TreeItem<?> f = find(child, name);
            if (f != null) {
                return f;
            }
        }
        return null;
    }

    private void navigator() {
        // Un profilo non SQL nel navigator non si espande con i metadati JDBC: è una foglia che apre lo spazio di lavoro.
        check(navigatorItem("Negozio (documenti)").getChildren().isEmpty(), "il profilo non SQL non è una foglia");
        snapshot.accept(stage, base + "-nosql-navigator.png");
        sqlSelectors();
    }

    /**
     * Nessun selettore delle funzioni SQL elenca un profilo NoSQL: editor SQL (anche chiesto su un profilo
     * NoSQL), confronto di schemi e di dati, ricerca nel database, traccia, e la connessione di una sessione
     * SQL spiega invece di dire «nessun driver».
     */
    private void sqlSelectors() {
        check(app.sqlConnections().stream().noneMatch(this::noSqlProfile), "sqlConnections con profili NoSQL");
        openSqlEditor.accept(docProfile);
        new deer.client.app.features.DatabaseSearchDialog(app, h -> { }).show();
        deer.client.app.tools.DataCompareDialog.show(app, null, (p, sql) -> { });
        deer.client.app.automation.TraceWindow.show(app, null);
        Stage compare = new Stage();
        compare.setScene(new javafx.scene.Scene(new deer.client.app.features.SchemaCompareView(app, (target, sql) -> { }),
                900, 600));
        compare.show();
        var connect = app.sessions().connect(kvProfile);
        waitFor(() -> editor().isPresent() && connect.isDone(), 10, () -> {
            check(editor().orElseThrow().profile().isEmpty(), "l'editor SQL si è legato a un profilo NoSQL");
            try {
                connect.join();
                failures.add("una sessione SQL si è aperta su un profilo NoSQL");
            } catch (java.util.concurrent.CompletionException e) {
                String msg = String.valueOf(e.getCause().getMessage());
                check(msg.contains(kvProfile.name()) && msg.contains("NoSQL"),
                        "la sessione SQL su un profilo NoSQL non spiega: " + msg);
            }
            List<String> found = new ArrayList<>();
            int windows = 0;
            int selectors = 0;
            for (javafx.stage.Window w : List.copyOf(javafx.stage.Window.getWindows())) {
                if (w.getScene() == null) {
                    continue;
                }
                windows++;
                selectors += scan(w.getScene().getRoot(), found);
            }
            check(windows >= 5 && selectors >= 5, "selettori SQL trovati: " + selectors + " in " + windows
                    + " finestre");
            check(found.isEmpty(), "profili NoSQL nei selettori SQL: " + found);
            System.out.println("SMOKE nosql selettori SQL: " + selectors + " in " + windows + " finestre, NoSQL="
                    + found.size());
            for (javafx.stage.Window w : List.copyOf(javafx.stage.Window.getWindows())) {
                if (w != stage) {
                    w.hide();
                }
            }
            editor().ifPresent(t -> t.getTabPane().getTabs().remove(t));
            later(0.3, this::openDocuments);
        }, "selettori SQL");
    }

    private java.util.Optional<deer.client.app.editor.SqlEditorTab> editor() {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (var t : ((javafx.scene.control.TabPane) n).getTabs()) {
                if (t instanceof deer.client.app.editor.SqlEditorTab e) {
                    return java.util.Optional.of(e);
                }
            }
        }
        return java.util.Optional.empty();
    }

    /** Conta i selettori con connessioni sotto {@code node} e annota quelli che elencano un profilo NoSQL. */
    private int scan(Node node, List<String> found) {
        int selectors = 0;
        List<?> items = switch (node) {
            case javafx.scene.control.ComboBox<?> c -> c.getItems();
            case javafx.scene.control.ChoiceBox<?> c -> c.getItems();
            case javafx.scene.control.ListView<?> l -> l.getItems();
            default -> List.of();
        };
        boolean connections = false;
        for (Object item : items) {
            Object p = profileOf(item);
            if (p instanceof ConnectionProfile profile) {
                connections = true;
                if (noSqlProfile(profile)) {
                    found.add(node.getClass().getSimpleName() + " in " + node.getScene().getWindow() + ": "
                            + profile.name());
                }
            }
        }
        if (connections) {
            selectors++;
        }
        if (node instanceof javafx.scene.Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                selectors += scan(child, found);
            }
        }
        return selectors;
    }

    /** Il profilo dentro una voce di un selettore: il profilo stesso, un Optional o un record che lo contiene. */
    private static Object profileOf(Object item) {
        if (item instanceof java.util.Optional<?> o) {
            return o.orElse(null);
        }
        if (item != null && item.getClass().isRecord()) {
            for (var c : item.getClass().getRecordComponents()) {
                if (c.getType() == ConnectionProfile.class) {
                    try {
                        c.getAccessor().setAccessible(true);
                        return c.getAccessor().invoke(item);
                    } catch (ReflectiveOperationException e) {
                        return null;
                    }
                }
            }
        }
        return item;
    }

    private boolean noSqlProfile(ConnectionProfile p) {
        return p.driverId().equals(FakeDocuments.ID) || p.driverId().equals(FakeKeyValues.ID);
    }

    private void openDocuments() {
        openFromNavigator.accept(docProfile);
        waitFor(() -> workbench.tab(docProfile.id()).isPresent(), 10, () -> {
            doc = (DocumentWorkspace) workbench.tab(docProfile.id()).orElseThrow();
            doc.open("negozio", "ordini");
            idle(doc, this::grid);
        }, "spazio dei documenti");
    }

    private void grid() {
        check(deer.client.app.shell.ShellSettings.current().get().lastUsed().containsKey(docProfile.id()),
                "aperta, la connessione resta «Mai aperta»");
        check(doc.documents().size() == 12, "12 ordini, trovati " + doc.documents().size());
        check(doc.columns().containsAll(List.of("_id", "cliente", "stato", "totale", "righe", "indirizzo")),
                "colonne di primo livello: " + doc.columns());
        doc.selectDocument(1);
        check(doc.jsonView().document() != null, "albero JSON del documento scelto");
        System.out.println("SMOKE nosql documenti: " + doc.documents().size() + " colonne=" + doc.columns());
        snapshot.accept(stage, base + "-nosql-documenti.png");
        doc.setQuery("{\"stato\": \"aperto\"}", "{\"cliente\": 1, \"totale\": 1}", "{\"totale\": -1}");
        doc.find();
        idle(doc, this::filtered);
    }

    private void filtered() {
        check(doc.documents().size() == 9, "filtro stato=aperto: 9, trovati " + doc.documents().size());
        check(doc.columns().equals(List.of("_id", "cliente", "totale")), "proiezione: " + doc.columns());
        snapshot.accept(stage, base + "-nosql-filtro.png");
        doc.setQuery("", "", "");
        doc.insert("{\"_id\": 99, \"cliente\": \"Linus\", \"stato\": \"aperto\", \"totale\": 1}");
        idle(doc, this::inserted);
    }

    private void inserted() {
        check(confirm.lastWrite().contains("insertMany") && confirm.lastWrite().contains("Linus"),
                "l'inserimento si mostra prima: " + confirm.lastWrite());
        check(count("negozio", "ordini") == 13, "inserito: " + count("negozio", "ordini"));
        // Il rifiuto della conferma non scrive niente.
        confirm.answerWrite = false;
        int last = doc.documents().size() - 1;
        doc.selectDocument(last);
        doc.deleteSelected();
        idle(doc, () -> {
            check(count("negozio", "ordini") == 13, "cancellazione annullata: niente cancellato");
            check(confirm.lastWrite().contains("deleteOne"), "la cancellazione si mostra: " + confirm.lastWrite());
            confirm.answerWrite = true;
            doc.selectDocument(last);
            doc.replaceSelected("{\"cliente\": \"Linus\", \"stato\": \"chiuso\", \"totale\": 2}");
            idle(doc, this::replaced);
        });
    }

    private void replaced() {
        check(confirm.lastWrite().contains("replaceOne"), "la sostituzione si mostra: " + confirm.lastWrite());
        check(documents.data.get("negozio").get("ordini").stream().anyMatch(d -> "chiuso".equals(d.get("stato"))
                && "Linus".equals(d.get("cliente"))), "documento sostituito");
        doc.selectDocument(doc.documents().size() - 1);
        doc.deleteSelected();
        idle(doc, () -> {
            check(count("negozio", "ordini") == 12, "documento cancellato dopo la conferma");
            doc.showPage(1);
            doc.runCommand("db.ordini.aggregate([{\"$match\": {\"cliente\": \"Ada\"}}, {\"$limit\": 2}])");
            idle(doc, this::aggregated);
        });
    }

    private void aggregated() {
        check(doc.documents().size() == 2, "aggregazione: 2 documenti, trovati " + doc.documents().size());
        int writesBefore = confirm.writes.size();
        doc.showPage(1);
        snapshot.accept(stage, base + "-nosql-comandi.png");
        doc.runCommand("db.ordini.find({\"stato\": \"chiuso\"})");
        idle(doc, () -> {
            check(confirm.writes.size() == writesBefore, "una ricerca non chiede conferma");
            check(doc.documents().size() == 3, "ricerca dall'editor: 3 chiusi, trovati " + doc.documents().size());
            exportCommand(".jsonl", this::hiddenFields);
        });
    }

    /** L'export segue la find di Comandi, anche se il modulo è su un'altra collezione. */
    private void exportCommand(String suffix, Runnable next) {
        List<String> expected = doc.documents().stream().map(d -> d.json()).toList();
        Path file;
        try {
            file = Files.createTempFile("deer-comando-", suffix);
        } catch (java.io.IOException e) {
            failures.add("file per l'export da Comandi: " + e);
            end();
            return;
        }
        commandExports.add(file);
        doc.exportTo(file);
        idle(doc, () -> {
            try {
                var saved = deer.client.db.nosql.JsonDocumentFiles.split(Files.readString(file));
                check(saved.equals(expected), "export da Comandi " + suffix + ": " + saved + " invece di " + expected);
            } catch (Exception e) {
                failures.add("export da Comandi: " + e);
            }
            next.run();
        });
    }

    /** Un documento della collezione, com'è nell'archivio finto. */
    private Map<String, Object> stored(String coll, int id) {
        return documents.data.get("negozio").get(coll).stream().filter(d -> d.get("_id").equals(id)).findFirst()
                .orElse(Map.of());
    }

    /** Con una proiezione «Modifica» parte dal documento intero: i campi nascosti restano. */
    private void hiddenFields() {
        doc.setQuery("{\"_id\": 2}", "{\"cliente\": 1}", "");
        doc.find();
        idle(doc, () -> {
            check(doc.columns().equals(List.of("_id", "cliente")), "proiezione: " + doc.columns());
            doc.withOriginal(o -> {
                check(o.document().json().contains("Londra"), "l'editor si apre sul documento intero: " + o);
                doc.replace(o, o.document().json().replace("Alan", "Adele"));
            });
            idle(doc, () -> {
                Map<String, Object> d = stored("ordini", 2);
                check("Adele".equals(d.get("cliente")) && d.containsKey("indirizzo") && d.containsKey("totale"),
                        "i campi nascosti restano: " + d);
                doc.runCommand("db.ordini.aggregate([{\"$match\": {\"_id\": 2}}, {\"$project\": {\"cliente\": 1}}])");
                idle(doc, this::derived);
            });
        });
    }

    private void derived() {
        int writes = confirm.writes.size();
        check(doc.documents().size() == 1 && doc.statusText().contains(I18n.t("nosql.doc.derived")),
                "un risultato calcolato si dichiara in sola lettura: " + doc.statusText());
        doc.replaceSelected("{\"cliente\": \"X\"}");
        doc.deleteSelected();
        idle(doc, () -> {
            check(confirm.writes.size() == writes && "Adele".equals(stored("ordini", 2).get("cliente")),
                    "un risultato calcolato non si scrive");
            doc.setQuery("", "", "");
            doc.runCommand("db.clienti.find({\"_id\": 1})");
            idle(doc, () -> exportCommand(".json", this::otherCollection));
        });
    }

    /** Con «ordini» aperta, i documenti letti da «clienti» si cambiano in «clienti». */
    private void otherCollection() {
        Map<String, Object> order = Map.copyOf(stored("ordini", 1));
        doc.replaceSelected("{\"nome\": \"Lia\"}");
        idle(doc, () -> {
            check(confirm.lastWrite().contains("db.clienti.replaceOne"), "sostituzione: " + confirm.lastWrite());
            check("Lia".equals(stored("clienti", 1).get("nome")), "cambia clienti: " + stored("clienti", 1));
            check(doc.documents().size() == 1 && doc.documents().getFirst().json().contains("Lia"),
                    "la griglia rilegge i clienti: " + doc.documents());
            doc.deleteSelected();
            idle(doc, () -> {
                check(confirm.lastWrite().contains("db.clienti.deleteOne"), "cancellazione: " + confirm.lastWrite());
                check(count("negozio", "clienti") == 0, "cancellato da clienti");
                check(stored("ordini", 1).equals(order) && count("negozio", "ordini") == 12,
                        "l'ordine con lo stesso _id resta: " + stored("ordini", 1));
                doc.createIndex("{\"cliente\": 1}", "");
                idle(doc, this::indexed);
            });
        });
    }

    private void indexed() {
        check(confirm.lastWrite().contains("createIndex"), "l'indice si conferma: " + confirm.lastWrite());
        check(doc.indexList().stream().anyMatch(i -> i.name().equals("cliente_1")), "indice nella lista: "
                + doc.indexList());
        doc.showPage(2);
        snapshot.accept(stage, base + "-nosql-indici.png");
        try {
            exported = Files.createTempFile("deer-nosql-", ".json");
            previousPart = Files.writeString(exported.resolveSibling(exported.getFileName() + ".part"),
                    "da recuperare", java.nio.file.StandardOpenOption.CREATE_NEW);
            Files.delete(exported);
        } catch (java.io.IOException e) {
            failures.add("file temporaneo: " + e);
            end();
            return;
        }
        doc.showPage(0);
        doc.setQuery("{\"stato\": \"aperto\"}", "", "");
        doc.setLimit(2);
        doc.find();
        idle(doc, () -> exportLimited(() -> {
            doc.setLimit(100);
            doc.find();
            idle(doc, () -> {
                int asked = confirm.exports.size();
                check(doc.exportLimit().equals(Optional.of(0)) && confirm.exports.size() == asked,
                        "sotto il limite l'export non chiede niente");
                doc.exportTo(exported);
                idle(doc, this::exportedFile);
            });
        }));
    }

    /** Al limite del modulo l'export chiede se scrivere tutto o solo i primi. */
    private void exportLimited(Runnable next) {
        check(doc.documents().size() == 2, "limite di due documenti: " + doc.documents().size());
        check(doc.exportLimit().equals(Optional.of(0)) && confirm.exports.equals(List.of(2)), "tutti i documenti");
        confirm.answerExportAll = Optional.empty();
        check(doc.exportLimit().isEmpty(), "export annullato");
        confirm.answerExportAll = Optional.of(false);
        doc.exportTo(exported, doc.exportLimit().orElseThrow());
        idle(doc, () -> {
            try {
                int n = deer.client.db.nosql.JsonDocumentFiles.split(Files.readString(exported)).size();
                check(n == 2, "export dei soli primi due: " + n);
                Files.delete(exported);
            } catch (Exception e) {
                failures.add("export limitato: " + e);
            }
            next.run();
        });
    }

    private void exportedFile() {
        try {
            check(Files.readString(previousPart).equals("da recuperare"), "export: file .part alterato");
            String text = Files.readString(exported, StandardCharsets.UTF_8);
            int n = deer.client.db.nosql.JsonDocumentFiles.split(text).size();
            check(n == 9, "export: 9 documenti aperti, nel file " + n);
            System.out.println("SMOKE nosql export: " + n + " documenti, " + text.length() + " caratteri");
        } catch (Exception e) {
            failures.add("export: " + e);
        }
        doc.open("archivio", "log");
        idle(doc, () -> {
            doc.importFrom(exported);
            idle(doc, this::imported);
        });
    }

    private void imported() {
        check(confirm.lastWrite().contains("9") && confirm.lastWrite().contains("archivio"),
                "l'import mostra quanti e dove: " + confirm.lastWrite().lines().findFirst().orElse(""));
        check(count("archivio", "log") == 9, "import: 9 documenti in archivio.log, trovati " + count("archivio", "log"));
        snapshot.accept(stage, base + "-nosql-import.png");
        ReadOnlyMode.set(true);
        check(doc.readOnly(), "il blocco globale raggiunge una scheda già aperta");
        int before = confirm.refused.size();
        doc.insert("{}");
        check(confirm.refused.size() == before + 1, "inserimento bloccato");
        openFromNavigator.accept(kvProfile);
        waitFor(() -> workbench.tab(kvProfile.id()).isPresent(), 10, () -> {
            kv = (KeyValueWorkspace) workbench.tab(kvProfile.id()).orElseThrow();
            idle(kv, this::scanned);
        }, "spazio delle chiavi");
    }

    private void scanned() {
        // La prima pagina utile: 500 chiavi o più, non tutte; poi «Continua» fino alla fine.
        check(kv.readOnly(), "nuova scheda in sola lettura globale");
        check(doc.locked.get() && kv.locked.get(), "i pulsanti che scrivono sono spenti nelle due schede");
        int before = confirm.refused.size();
        kv.edit(new deer.client.db.nosql.KeyEdit.SetText("saluto", "no"));
        kv.runConsole("FLUSHALL");
        check(confirm.refused.size() == before + 2, "modifica e console bloccate");
        ReadOnlyMode.set(false);
        check(!doc.readOnly() && !kv.readOnly(), "sblocco di entrambe le schede");
        check(!kv.scanDone() && kv.keyList().size() < 1_206, "prima pagina parziale: " + kv.keyList().size());
        check(keyValues.log.stream().noneMatch(l -> l.startsWith("KEYS")), "mai KEYS");
        check(keyValues.log.stream().anyMatch(l -> l.startsWith("SCAN 0 MATCH * COUNT")), "SCAN a pagine");
        System.out.println("SMOKE nosql chiavi: " + kv.foundText());
        snapshot.accept(stage, base + "-nosql-chiavi.png");
        continueScan(5);
    }

    private void continueScan(int left) {
        if (kv.scanDone() || left == 0) {
            check(kv.scanDone() && kv.keyList().size() == 1_206, "scansione completa: " + kv.keyList().size());
            check(kv.foundText().replaceAll("[.,\u00a0\u202f]", "").contains("1206"), "conteggio: " + kv.foundText());
            kv.newKey(KeyType.STRING, "cliente:1", "Nord");
            idle(kv, this::createdKey);
            return;
        }
        kv.scan(false);
        idle(kv, () -> continueScan(left - 1));
    }

    /** Il riepilogo segue l’elenco anche senza una nuova scansione. */
    private void createdKey() {
        checkCount(1_207);
        kv.edit(new KeyEdit.Rename("cliente:1", "cliente:2"));
        idle(kv, () -> {
            checkCount(1_207);
            kv.edit(new KeyEdit.Delete("cliente:2"));
            idle(kv, () -> {
                checkCount(1_206);
                kv.setPattern("utente:*");
                kv.scan(true);
                idle(kv, this::pattern);
            });
        });
    }

    private void checkCount(int expected) {
        check(kv.keyList().size() == expected && keyValues.data.keySet().containsAll(kv.keyList()),
                "elenco dopo la modifica: " + kv.keyList().size());
        check(kv.foundText().equals(I18n.t("nosql.kv.foundAll", expected, keyValues.data.size())),
                "conteggio dopo la modifica: " + kv.foundText());
    }

    private void pattern() {
        check(kv.keyList().equals(List.of("utente:1")), "modello utente:*: " + kv.keyList());
        kv.selectKey("utente:1");
        idle(kv, () -> {
            check(kv.currentKey().map(k -> k.type() == KeyType.HASH).orElse(false), "hash");
            check(kv.rowList().size() == 2, "due campi");
            kv.setEditFields("eta", "36");
            kv.press(deer.client.app.I18n.t("nosql.kv.put"));
            idle(kv, this::hashEdited);
        });
    }

    private void hashEdited() {
        check(confirm.lastWrite().equals("HSET utente:1 eta 36"), "HSET mostrato: " + confirm.lastWrite());
        check(kv.rowList().size() == 3, "tre campi dopo HSET: " + kv.rowList());
        check(kv.foundText().equals(I18n.t("nosql.kv.foundAll", 1, keyValues.data.size())),
                "conteggio con filtro dopo HSET: " + kv.foundText());
        snapshot.accept(stage, base + "-nosql-hash.png");
        kv.setTtl(120);
        idle(kv, () -> {
            check(kv.currentKey().map(k -> k.expires()).orElse(false), "scadenza impostata");
            types(new ArrayList<>(List.of("coda", "tag", "classifica", "eventi", "saluto")));
        });
    }

    /** Confermare il valore appena selezionato non deve perderne i ritorni a capo. */
    private void multilineHash(String address, Runnable next) {
        var fields = new java.util.LinkedHashMap<>(Map.of("indirizzo", address));
        keyValues.data.put("contatto", fields);
        kv.openKey("contatto");
        idle(kv, () -> {
            kv.selectRow(0);
            kv.press(deer.client.app.I18n.t("nosql.kv.put"));
            idle(kv, () -> {
                check(Map.of("indirizzo", address).equals(keyValues.data.remove("contatto")),
                        "il valore di un campo hash ha perso gli a capo");
                next.run();
            });
        });
    }

    /** Un campo hash con byte non testuali si mostra in sola lettura. */
    private void binaryHash() {
        var fields = new java.util.LinkedHashMap<>(Map.of("foto", "A\ufffdB"));
        fields.put("\ufffd", "testuale");
        keyValues.data.put("immagine", fields);
        keyValues.lossy.add("foto");
        keyValues.binaryFields.put("immagine", Map.of("ff", "binario"));
        kv.openKey("immagine");
        idle(kv, () -> {
            int writes = confirm.writes.size();
            kv.selectRow(0);
            kv.press(I18n.t("nosql.kv.put"));
            check(confirm.writes.size() == writes && "A\ufffdB".equals(fields.get("foto")),
                    "il campo hash binario non si riscrive");
            check(kv.rowList().size() == 3 && kv.rowList().get(2).binaryName(),
                    "il nome binario è distinto dal nome testuale");
            kv.selectRow(2);
            kv.press(I18n.t("nosql.kv.remove"));
            check(confirm.writes.size() == writes && "testuale".equals(fields.get("\ufffd"))
                    && kv.statusText().equals(I18n.t("nosql.kv.binaryReadOnly")),
                    "Togli su un nome binario si ferma prima della conferma");
            kv.setEditFields("nota", "testo");
            kv.press(I18n.t("nosql.kv.put"));
            idle(kv, () -> {
                check("testo".equals(fields.get("nota")), "accanto a un campo binario se ne aggiunge uno nuovo");
                kv.selectRow(1);
                kv.press(I18n.t("nosql.kv.remove"));
                idle(kv, () -> {
                    check(!fields.containsKey("\ufffd") && kv.rowList().stream().anyMatch(r -> r.binaryName()
                            && r.value().equals("binario")), "Togli rimuove solo il campo testuale selezionato");
                    keyValues.data.remove("immagine");
                    keyValues.lossy.clear();
                    keyValues.binaryFields.remove("immagine");
                    replaceInList("via Po 12\nRoma", true, () -> replaceInList("via Po 12\r\nRoma", false,
                            () -> replaceInList("A\ufffdB", false, this::expired)));
                });
            });
        });
    }

    /** Una chiave scaduta non si rifà da sola e senza scadenza salvando il valore vecchio. */
    private void expired() {
        keyValues.data.put("k:tempo", "data");
        kv.setPattern("k:tempo");
        kv.scan(true);
        idle(kv, () -> {
            kv.selectKey("k:tempo");
            idle(kv, () -> {
                keyValues.data.remove("k:tempo");
                kv.scan(true);
                idle(kv, () -> {
                    check(kv.keyList().isEmpty() && kv.currentValue().isEmpty(),
                            "cercata di nuovo, la chiave scaduta non è più modificabile");
                    expiredWhileOpen();
                });
            });
        });
    }

    private void expiredWhileOpen() {
        keyValues.data.put("k:tempo", "data");
        kv.selectKey("k:tempo");
        idle(kv, () -> {
            keyValues.data.remove("k:tempo");
            kv.typeText("dopo");
            kv.press(I18n.t("nosql.kv.save"));
            idle(kv, () -> {
                check(!keyValues.data.containsKey("k:tempo") && kv.keyList().isEmpty(),
                        "la chiave scaduta non si ricrea da «Salva»");
                kv.newKey(KeyType.STRING, "k:tempo", "nuova");
                idle(kv, () -> {
                    check("nuova".equals(keyValues.data.remove("k:tempo")), "«Nuova chiave…» la rifà");
                    removeFromList();
                });
            });
        });
    }

    /** «Sostituisci» senza toccare il testo non cambia la voce; se l'area non la conserva, non parte. */
    private void replaceInList(String original, boolean writable, Runnable next) {
        List<String> list = new ArrayList<>(List.of("x", original));
        keyValues.data.put("indirizzi", list);
        kv.openKey("indirizzi");
        idle(kv, () -> {
            int writes = confirm.writes.size();
            kv.selectRow(1);
            kv.press(I18n.t("nosql.kv.replace"));
            idle(kv, () -> {
                check(list.equals(List.of("x", original)), "la voce della lista è cambiata: " + list);
                check(confirm.writes.size() == writes + (writable ? 1 : 0), "scritture della voce " + original);
                kv.selectRow(1);
                kv.setEditFields("", "via Roma 1\nBari");
                kv.press(I18n.t("nosql.kv.replace"));
                idle(kv, () -> {
                    check(list.equals(List.of("x", "via Roma 1\nBari")), "la voce nuova su due righe: " + list);
                    keyValues.data.remove("indirizzi");
                    next.run();
                });
            });
        });
    }

    /** Apre una chiave di ogni tipo e controlla l'editor giusto. */
    private void types(List<String> left) {
        if (left.isEmpty()) {
            String original = "uno\r\ndue\rtre\nfine";
            keyValues.data.put("righe", original);
            kv.openKey("righe");
            idle(kv, () -> {
                int writes = confirm.writes.size();
                kv.press(deer.client.app.I18n.t("nosql.kv.save"));
                check(confirm.writes.size() == writes && original.equals(keyValues.data.remove("righe")),
                        "il testo con ritorni a capo non rappresentabili va protetto");
                multilineHash("via Po 12\nRoma", () -> multilineHash("via Po 12\r\nRoma", this::binaryHash));
            });
            return;
        }
        String key = left.removeFirst();
        kv.setPattern(key);
        kv.scan(true);
        idle(kv, () -> {
            check(kv.keyList().equals(List.of(key)), "ricerca di " + key + ": " + kv.keyList());
            kv.selectKey(key);
            idle(kv, () -> shown(key, left));
        });
    }

    private void shown(String key, List<String> left) {
        {
            KeyValue v = kv.currentValue().orElse(null);
            boolean ok = switch (key) {
                case "coda" -> v instanceof KeyValue.Items i && i.items().size() == 3 && kv.rowList().size() == 3;
                case "tag" -> v instanceof KeyValue.Members m && m.members().size() == 2;
                case "classifica" -> v instanceof KeyValue.Scored s && s.members().getFirst().member().equals("Grace");
                case "eventi" -> v instanceof KeyValue.Stream s && s.entries().size() == 1;
                case "saluto" -> v instanceof KeyValue.Text t && t.value().equals("ciao mondo")
                        && kv.currentKey().orElseThrow().expires();
                default -> false;
            };
            check(ok, "editor di " + key + ": " + v);
            if (key.equals("saluto")) {
                int writes = confirm.writes.size();
                kv.press(deer.client.app.I18n.t("nosql.kv.save"));
                check(confirm.writes.size() == writes, "salvare un testo invariato non riscrive il valore");
            }
            if (key.equals("classifica")) {
                snapshot.accept(stage, base + "-nosql-zset.png");
            }
            types(left);
        }
    }

    /** Con valori ripetuti «Togli» leva la riga scelta, non la prima uguale. */
    private void removeFromList() {
        keyValues.data.put("ripetuti", new ArrayList<>(List.of("A", "B", "A", "C")));
        kv.openKey("ripetuti");
        idle(kv, () -> {
            kv.selectRow(2);
            kv.press(I18n.t("nosql.kv.remove"));
            idle(kv, () -> {
                check(confirm.lastWrite().contains(I18n.t("nosql.kv.removeAt", "ripetuti", "2", "A")),
                        "la conferma dice quale voce va via: " + confirm.lastWrite());
                check(List.of("A", "B", "C").equals(keyValues.data.get("ripetuti")),
                        "tolta la voce scelta: " + keyValues.data.get("ripetuti"));
                zsetEdit();
            });
        });
    }

    private void zsetEdit() {
        kv.selectKey("classifica");
        idle(kv, () -> {
            kv.setEditFields("150", "Linus");
            kv.press(deer.client.app.I18n.t("nosql.kv.add"));
            idle(kv, () -> {
                check(confirm.lastWrite().startsWith("ZADD classifica 150"), "ZADD: " + confirm.lastWrite());
                check(kv.rowList().size() == 3, "tre membri");
                console();
            });
        });
    }

    private void console() {
        kv.showPage(1);
        int writes = confirm.writes.size();
        kv.runConsole("GET saluto");
        idle(kv, () -> {
            check(confirm.writes.size() == writes, "GET senza conferma");
            check(kv.consoleText().contains("\"ciao mondo\""), "risposta di GET");
            kv.runConsole("SET nuova \"valore con spazi\"");
            idle(kv, () -> {
                check(confirm.lastWrite().equals("SET nuova \"valore con spazi\""), "SET confermato: "
                        + confirm.lastWrite());
                check("valore con spazi".equals(keyValues.data.get("nuova")), "SET eseguito");
                // FLUSHDB: prima conferma sì, ma il nome riscritto è sbagliato → non si esegue.
                confirm.typedName = "FLUSH";
                kv.runConsole("FLUSHDB");
                idle(kv, this::dangerous);
            });
        });
    }

    private void dangerous() {
        check(confirm.dangerous.size() == 1, "FLUSHDB chiede la doppia conferma");
        check(keyValues.data.size() > 1_000, "FLUSHDB non eseguito senza la seconda conferma");
        check(kv.consoleText().contains(deer.client.app.I18n.t("nosql.kv.notRun")), "console: non eseguito");
        kv.runConsole("AUTH segreto");
        check(kv.consoleText().contains("(error) password nella console"), "AUTH rifiutato dalla console");
        snapshot.accept(stage, base + "-nosql-console.png");
        openFromNavigator.accept(roProfile);
        waitFor(() -> workbench.tab(roProfile.id()).isPresent(), 10, () -> {
            ro = (KeyValueWorkspace) workbench.tab(roProfile.id()).orElseThrow();
            idle(ro, this::readOnly);
        }, "spazio in sola lettura");
    }

    private void readOnly() {
        check(ro.readOnly(), "profilo in sola lettura");
        int before = confirm.refused.size();
        ro.selectKey("saluto");
        idle(ro, () -> {
            ro.edit(new deer.client.db.nosql.KeyEdit.SetText("saluto", "no"));
            ro.runConsole("FLUSHALL");
            idle(ro, () -> {
                check(confirm.refused.size() == before + 2, "due scritture rifiutate: " + confirm.refused);
                check("ciao mondo".equals(keyValues.data.get("saluto")), "il valore non è cambiato");
                ro.showPage(1);
                ro.runConsole("DBSIZE");
                idle(ro, () -> {
                    check(ro.consoleText().contains("(integer)"), "in sola lettura si legge");
                    snapshot.accept(stage, base + "-nosql-solalettura.png");
                    closeAll();
                });
            });
        });
    }

    private void closeAll() {
        workbench.closeAll();
        later(0.5, () -> {
            check(documents.opened.stream().allMatch(s -> s.closed), "connessioni dei documenti chiuse");
            check(keyValues.opened.stream().allMatch(s -> s.closed), "connessioni delle chiavi chiuse");
            end();
        });
    }

    private long count(String db, String coll) {
        synchronized (documents.data) {
            return documents.data.getOrDefault(db, Map.of()).getOrDefault(coll, List.of()).size();
        }
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    /** Aspetta che lo spazio di lavoro finisca i suoi lavori, poi va avanti. */
    private void idle(NoSqlTab tab, Runnable then) {
        waitFor(() -> !tab.busy(), 10, then, "lavoro di " + tab.getText());
    }

    private void waitFor(BooleanSupplier condition, double seconds, Runnable then, String what) {
        poll(condition, (int) (seconds / 0.1), then, what);
    }

    private void poll(BooleanSupplier condition, int left, Runnable then, String what) {
        later(0.1, () -> {
            boolean ok;
            try {
                ok = condition.getAsBoolean();
            } catch (RuntimeException e) {
                ok = false;
            }
            if (ok) {
                try {
                    then.run();
                } catch (RuntimeException e) {
                    failures.add(what + ": " + e);
                    end();
                }
            } else if (left <= 0) {
                failures.add("tempo scaduto: " + what);
                end();
            } else {
                poll(condition, left - 1, then, what);
            }
        });
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private final boolean initialLock = ReadOnlyMode.isOn();
    private boolean ended;

    private void end() {
        if (ended) {
            return;
        }
        ReadOnlyMode.set(initialLock);
        ended = true;
        try {
            for (String id : List.of("smoke-doc", "smoke-kv", "smoke-kv-ro")) {
                app.connections().delete(id);
            }
            for (Path commandExport : commandExports) {
                Files.deleteIfExists(commandExport);
            }
            if (previousPart != null) {
                Files.deleteIfExists(previousPart);
            }
            if (exported != null) {
                Files.deleteIfExists(exported);
            }
        } catch (Exception e) {
            failures.add("pulizia: " + e);
        }
        System.out.println("SMOKE nosql: problemi=" + failures);
        finish.accept(failures.isEmpty());
    }
}
