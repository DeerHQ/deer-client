package deer.client.app.shell;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import javafx.scene.control.TreeItem;

/**
 * L'albero degli script: mostra un elenco già letto senza perdere le cartelle
 * aperte e la selezione. Le guarda quando l'elenco arriva, non quando è stato
 * chiesto: nel frattempo l'albero di prima resta usabile. Non tocca il disco;
 * si usa dal thread dell'interfaccia. L'albero vero sta dietro {@link View},
 * perché le prove girano senza schermo.
 */
final class ScriptTree {
    /** L'albero vero: la radice e la voce selezionata. */
    interface View {
        TreeItem<ScriptFolder.Entry> root();

        TreeItem<ScriptFolder.Entry> selected();

        /** Mette una radice nuova: la selezione si perde. */
        void show(TreeItem<ScriptFolder.Entry> root);

        /** Seleziona una voce, le cui cartelle sono già aperte, e la porta in vista. */
        void select(TreeItem<ScriptFolder.Entry> item);
    }

    private final View view;
    private ScriptFolder.Node shown;
    /** La voce appena creata o rinominata, da selezionare quando un elenco la contiene. */
    private Path toSelect;
    /** Le cartelle aperte che hanno cambiato nome, con quello nuovo. */
    private final Set<Path> toExpand = new HashSet<>();

    ScriptTree(View view) {
        this.view = view;
    }

    /** La selezione è cambiata: se una voce nuova aspettava di essere selezionata, vale la scelta dell'utente. */
    void selectionChanged() {
        toSelect = null;
    }

    /** Il prossimo elenco selezionerà {@code created}. */
    void created(Path created) {
        toSelect = created;
    }

    /** Il prossimo elenco selezionerà {@code to}; se era una cartella aperta resta aperta, con ciò che contiene. */
    void renamed(Path from, Path to) {
        for (Path p : expanded()) {
            if (p.startsWith(from)) {
                toExpand.add(to.resolve(from.relativize(p)));
            }
        }
        toSelect = to;
    }

    /** Mostra {@code listing} al posto dell'elenco di prima. */
    void show(ScriptFolder.Node listing) {
        Path wanted = toSelect;
        if (!listing.equals(shown)) {
            Path selected = selected().map(ScriptFolder.Entry::path).orElse(null);
            Set<Path> open = expanded();
            open.addAll(toExpand);
            // Un albero nuovo, completo prima di entrare nella vista: aggiungere e togliere righe
            // a quello mostrato sposta la selezione e, con una riga a fuoco, costa molto di più.
            TreeItem<ScriptFolder.Entry> root = item(listing, open);
            root.setExpanded(true);
            view.show(root);
            shown = listing;
            if (!select(wanted)) {
                select(selected);
            }
        } else {
            select(wanted);
        }
        toSelect = null;
        toExpand.clear();
    }

    /** La voce selezionata. */
    Optional<ScriptFolder.Entry> selected() {
        TreeItem<ScriptFolder.Entry> item = view.selected();
        return item == null ? Optional.empty() : Optional.ofNullable(item.getValue());
    }

    private static TreeItem<ScriptFolder.Entry> item(ScriptFolder.Node node, Set<Path> open) {
        TreeItem<ScriptFolder.Entry> item = new TreeItem<>(node.entry());
        item.getChildren().addAll(node.children().stream().map(n -> item(n, open)).toList());
        item.setExpanded(node.entry().directory() && open.contains(node.entry().path()));
        return item;
    }

    private Set<Path> expanded() {
        Set<Path> out = new HashSet<>();
        if (view.root() != null) {
            collectExpanded(view.root(), out);
        }
        return out;
    }

    private static void collectExpanded(TreeItem<ScriptFolder.Entry> item, Set<Path> out) {
        if (item.isExpanded()) {
            out.add(item.getValue().path());
        }
        for (TreeItem<ScriptFolder.Entry> c : item.getChildren()) {
            collectExpanded(c, out);
        }
    }

    /** Seleziona e mostra {@code p}; falso se è null o non è nell'albero. */
    private boolean select(Path p) {
        TreeItem<ScriptFolder.Entry> item = p == null ? null : find(view.root(), p);
        if (item == null) {
            return false;
        }
        for (TreeItem<ScriptFolder.Entry> parent = item.getParent(); parent != null; parent = parent.getParent()) {
            parent.setExpanded(true);
        }
        view.select(item);
        return true;
    }

    private static TreeItem<ScriptFolder.Entry> find(TreeItem<ScriptFolder.Entry> item, Path p) {
        if (p.equals(item.getValue().path())) {
            return item;
        }
        for (TreeItem<ScriptFolder.Entry> c : item.getChildren()) {
            TreeItem<ScriptFolder.Entry> f = find(c, p);
            if (f != null) {
                return f;
            }
        }
        return null;
    }
}
