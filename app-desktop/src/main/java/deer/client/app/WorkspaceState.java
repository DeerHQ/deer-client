package deer.client.app;

import deer.client.app.notebook.Notebook;
import java.util.List;
import java.util.Objects;

/**
 * Le schede aperte alla chiusura, in {@code session.json} (o nel file di
 * un workspace con nome): alla riapertura gli editor tornano con il loro
 * testo, anche se non erano salvati su file, e così i notebook e le schede
 * degli oggetti.
 *
 * @param editors gli editor, nell'ordine delle schede
 * @param selected indice della scheda selezionata
 * @param layout la disposizione della finestra; {@code null} per lasciare quella attuale
 * @param connections le connessioni selezionate nel navigator (identificativi); {@code null} se nessuna
 * @param others le schede che non sono editor SQL, nell'ordine; {@code null} nelle sessioni di prima. Stanno
 *     a parte perché una versione precedente legga ancora gli editor
 */
public record WorkspaceState(List<Editor> editors, int selected, Layout layout, List<String> connections,
        List<OtherTab> others, Groups groups) {

    /** Un gruppo solo, senza nomi sulle schede che non sono script. */
    public WorkspaceState(List<Editor> editors, int selected, Layout layout, List<String> connections,
            List<OtherTab> others) {
        this(editors, selected, layout, connections, others, null);
    }

    /**
     * I due gruppi di schede. Le posizioni sono fra tutte le schede salvate, come in {@link OtherTab}.
     *
     * @param second le schede del secondo gruppo
     * @param firstShown la scheda visibile nel primo gruppo, o -1
     * @param secondShown la scheda visibile nel secondo, o -1
     * @param divider dove sta il divisore fra i due
     * @param marks nome e fissaggio delle schede che non sono script
     */
    public record Groups(List<Integer> second, int firstShown, int secondShown, double divider, List<Mark> marks) {
        public Groups {
            second = second == null ? List.of() : second.stream().filter(Objects::nonNull).toList();
            marks = marks == null ? List.of() : marks.stream().filter(Objects::nonNull).toList();
        }
    }

    /** Nome scelto e fissaggio della scheda in quella posizione. */
    public record Mark(int position, boolean pinned, String name) {
        public Mark {
            name = name == null ? "" : name;
        }
    }

    /** Un elenco mancante o una scheda incompleta non fanno perdere le altre. */
    public WorkspaceState {
        editors = editors == null ? List.of() : editors.stream().filter(Objects::nonNull).toList();
        connections = connections == null ? null : connections.stream().filter(Objects::nonNull).toList();
        others = others == null ? null : others.stream().filter(Objects::nonNull).toList();
    }

    /** Solo editor, come nei file delle versioni precedenti. */
    public WorkspaceState(List<Editor> editors, int selected, Layout layout, List<String> connections) {
        this(editors, selected, layout, connections, null);
    }

    /** Gli editor senza disposizione né connessioni, come nei file delle versioni precedenti. */
    public WorkspaceState(List<Editor> editors, int selected) {
        this(editors, selected, null, null);
    }

    /**
     * Un editor.
     *
     * @param title titolo della scheda
     * @param connectionId connessione associata, o vuoto
     * @param text testo
     * @param file file da cui viene, o vuoto
     * @param result l'ultimo risultato salvato ({@code shell.ResultSnapshots}), o vuoto
     * @param unsaved vero se il testo può non essere nel file
     * @param fileStamp com'era il file quando la scheda lo ha letto o scritto; vuoto nelle
     *     sessioni di prima
     * @param editorZoom lo zoom del testo in percentuale; 100 nelle sessioni di prima
     * @param resultsZoom lo zoom dei risultati in percentuale; 100 nelle sessioni di prima
     * @param resultsDivider posizione del divisore tra editor e risultati, o {@code null} nelle sessioni di prima
     * @param id l'identificativo che lega le versioni del testo, o vuoto
     * @param schema lo schema scelto nell'editor, o vuoto
     * @param marks segnalibri e blocchi piegati; vuoto nelle sessioni di prima
     */
    public record Editor(String title, String connectionId, String text, String file, String result,
            boolean unsaved, String fileStamp, int editorZoom, int resultsZoom, Double resultsDivider,
            String id, String schema, String marks, boolean pinned, String tabName, String split) {

        public Editor(String title, String connectionId, String text, String file, String result,
                boolean unsaved, String fileStamp, int editorZoom, int resultsZoom, Double resultsDivider,
                String id, String schema, String marks, boolean pinned, String tabName) {
            this(title, connectionId, text, file, result, unsaved, fileStamp, editorZoom, resultsZoom,
                    resultsDivider, id, schema, marks, pinned, tabName, "");
        }

        public Editor(String title, String connectionId, String text, String file, String result,
                boolean unsaved, String fileStamp, int editorZoom, int resultsZoom, Double resultsDivider,
                String id, String schema, String marks) {
            this(title, connectionId, text, file, result, unsaved, fileStamp, editorZoom, resultsZoom,
                    resultsDivider, id, schema, marks, false, "", "");
        }

        public Editor {
            title = title == null ? "" : title;
            id = id == null ? "" : id;
            schema = schema == null ? "" : schema;
            text = text == null ? "" : text;
            // Nei file precedenti i campi non ci sono e il lettore JSON passa 0.
            editorZoom = editorZoom > 0 ? editorZoom : 100;
            resultsZoom = resultsZoom > 0 ? resultsZoom : 100;
            marks = marks == null ? "" : marks;
            tabName = tabName == null ? "" : tabName;
            split = split == null ? "" : split;
        }

        /** Un editor senza identificativo, schema né segnalibri, come nelle sessioni di prima. */
        public Editor(String title, String connectionId, String text, String file, String result,
                boolean unsaved, String fileStamp, int editorZoom, int resultsZoom, Double resultsDivider) {
            this(title, connectionId, text, file, result, unsaved, fileStamp, editorZoom, resultsZoom,
                    resultsDivider, "", "", "");
        }

        /** Un editor senza zoom personalizzato. */
        public Editor(String title, String connectionId, String text, String file, String result,
                boolean unsaved, String fileStamp) {
            this(title, connectionId, text, file, result, unsaved, fileStamp, 100, 100, null);
        }

        /** Un editor senza l'impronta del suo file. */
        public Editor(String title, String connectionId, String text, String file, String result,
                boolean unsaved) {
            this(title, connectionId, text, file, result, unsaved, "");
        }

        /** Un editor senza risultato salvato. */
        public Editor(String title, String connectionId, String text, String file) {
            this(title, connectionId, text, file, "");
        }

        /** Un editor il cui testo è già nel suo file, o che non ha un file. */
        public Editor(String title, String connectionId, String text, String file, String result) {
            this(title, connectionId, text, file, result, false);
        }
    }

    /**
     * Una scheda che non è un editor SQL: un notebook o un oggetto del database.
     *
     * @param position il posto tra tutte le schede salvate, editor compresi
     * @param selected vero se è la scheda scelta: vale più di {@link WorkspaceState#selected}
     * @param notebook il notebook, o {@code null}
     * @param object l'oggetto, o {@code null}
     */
    public record OtherTab(int position, boolean selected, NotebookTab notebook, ObjectTab object) {}

    /**
     * Un notebook.
     *
     * @param file il suo file, o vuoto se non è mai stato salvato
     * @param content le celle, senza risultati; {@code null} se è come il suo file, che si rilegge
     * @param unsaved vero se ha modifiche da salvare
     * @param fileStamp com'era il file quando la scheda lo ha letto o scritto; vuoto se non si sa
     */
    public record NotebookTab(String file, Notebook content, boolean unsaved, String fileStamp) {
        /** Un notebook senza l'impronta del suo file. */
        public NotebookTab(String file, Notebook content, boolean unsaved) {
            this(file, content, unsaved, "");
        }
    }

    /**
     * La scheda di un oggetto del database: che cosa mostra, mai i suoi dati.
     *
     * @param connectionId la connessione
     * @param kind il tipo ({@link deer.client.db.MetaKind})
     * @param name il nome
     * @param catalog il catalogo, o {@code null}
     * @param schema lo schema, o {@code null}
     * @param table la tabella a cui appartiene, o {@code null}
     * @param page la pagina scelta ({@link deer.client.app.objects.ObjectEditorTab.Page})
     */
    public record ObjectTab(String connectionId, String kind, String name, String catalog, String schema,
            String table, String page) {}

    /**
     * La disposizione della finestra di un workspace.
     *
     * @param divider posizione del divisore del pannello di sinistra
     * @param showNavigator pannello di sinistra visibile
     * @param leftTab la scheda scelta a sinistra: 0 database, 1 script
     */
    public record Layout(double divider, boolean showNavigator, int leftTab) {}

    public static WorkspaceState empty() {
        return new WorkspaceState(List.of(), 0);
    }
}
