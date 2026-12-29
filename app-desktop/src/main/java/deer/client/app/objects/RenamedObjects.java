package deer.client.app.objects;

import deer.client.analysis.keys.ObjectRename;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.notes.ObjectNotes;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

/**
 * Note, chiavi virtuali e segnalibri di un oggetto rinominato dal client: lo seguono, invece di restare al nome di prima e
 * passare alla prossima tabella che lo prende. Se la rinomina si annulla con la sua transazione, tornano
 * indietro. Solo sul thread JavaFX.
 */
public final class RenamedObjects {
    /** Le rinomine di una transazione ancora aperta, l'ultima per prima, per id della connessione. */
    private static final Map<String, Deque<Pending>> PENDING = new HashMap<>();

    private record Pending(Renamed object, NavigatorStore.BookmarkRename bookmarks) {}

    /** Una rinomina riuscita: l'oggetto com'era, il nome di adesso e le colonne con un nome nuovo. */
    private record Renamed(MetaNode was, String name, Map<String, String> columns) {
        /** La tabella, o lo schema, di adesso. */
        MetaNode now() {
            return new MetaNode(was.kind(), name, was.catalog(), was.schema(), null, null, "", false);
        }

        /** La rinomina con i nomi delle chiavi virtuali, che hanno lo schema del catalogo JDBC. */
        ObjectRename inKeys() {
            return was.kind() == MetaKind.SCHEMA ? ObjectRename.schema(was.name(), name)
                    : ObjectRename.table(was.schema(), was.name(), name, columns);
        }

        /** La rinomina con i nomi delle note, dove un catalogo senza schemi vale come schema. */
        ObjectRename inNotes() {
            return was.kind() == MetaKind.SCHEMA ? inKeys() : ObjectRename.table(was.schema() == null
                    || was.schema().isBlank() ? was.catalog() : was.schema(), was.name(), name, columns);
        }

        /** I nomi del nodo salvato, con il catalogo che distingue gli oggetti omonimi. */
        MetaNode bookmark(MetaNode node) {
            String newName = node.name();
            String schema = node.schema();
            String table = node.table();
            String parentSchema = node.parentSchema();
            if (was.kind() == MetaKind.SCHEMA) {
                if (!Objects.requireNonNullElse(was.catalog(), "").equals(Objects.requireNonNullElse(node.catalog(), ""))) {
                    return node;
                }
                if (NavigatorStore.Bookmark.sameObject(was, node)) {
                    newName = name;
                }
                schema = was.name().equals(schema) ? name : schema;
                parentSchema = was.name().equals(parentSchema) ? name : parentSchema;
            } else if (NavigatorStore.Bookmark.sameObject(was, node)) {
                newName = name;
            } else if (table != null && NavigatorStore.Bookmark.sameObject(was, new MetaNode(was.kind(), table,
                    node.catalog(), node.tableSchema(), null, null, "", false))) {
                table = name;
                if (node.kind() == MetaKind.COLUMN) {
                    newName = columns.getOrDefault(newName, newName);
                }
            }
            return new MetaNode(node.kind(), newName, node.catalog(), schema, table, node.folderOf(), node.detail(),
                    node.leaf(), parentSchema);
        }
    }

    private RenamedObjects() {}

    /** Dopo «Rinomina…»: l'oggetto {@code node} si chiama {@code name}. */
    static void renamed(AppContext app, ConnectionProfile profile, MetaNode node, String name) {
        switch (node.kind()) {
            case TABLE, VIEW, MATERIALIZED_VIEW, SCHEMA -> follow(app, profile, new Renamed(node, name, Map.of()));
            case COLUMN -> {
                if (node.table() != null) {
                    MetaNode table = new MetaNode(MetaKind.TABLE, node.table(), node.catalog(), node.schema(), null,
                            null, "", false);
                    follow(app, profile, new Renamed(table, table.name(), Map.of(node.name(), name)));
                }
            }
            default -> { }
        }
    }

    /**
     * Dopo «Modifica struttura»: la tabella si chiama {@code name}.
     *
     * @param columns le colonne con un nome nuovo, dal nome di prima a quello di adesso
     */
    public static void renamed(AppContext app, ConnectionProfile profile, MetaNode table, String name,
            Map<String, String> columns) {
        follow(app, profile, new Renamed(table, name, columns));
    }

    private static void follow(AppContext app, ConnectionProfile profile, Renamed renamed) {
        if (renamed.inKeys().unchanged()) {
            return;
        }
        move(app, profile, renamed.inNotes(), renamed.inKeys());
        NavigatorStore.BookmarkRename bookmarks = bookmarks(app).renameBookmarks(app.writes(), profile.id(), renamed::bookmark);
        bookmarkSaved(bookmarks.saved());
        if (app.sessions().session(profile.id()).filter(DatabaseSession::transactionPending).isPresent()) {
            Deque<Pending> pending = PENDING.get(profile.id());
            if (pending == null) {
                PENDING.put(profile.id(), pending = new ArrayDeque<>());
                watch(app, profile);
            }
            pending.push(new Pending(renamed, bookmarks));
        }
    }

    private static NavigatorStore bookmarks(AppContext app) {
        return NavigatorStore.open(app.platform().directories().config());
    }

    private static void bookmarkSaved(CompletableFuture<?> saved) {
        Fx.on(saved, done -> { }, e -> Fx.error(I18n.t("navigator.bookmarks"), e));
    }

    private static void move(AppContext app, ConnectionProfile profile, ObjectRename inNotes, ObjectRename inKeys) {
        Fx.on(ObjectNotes.renaming(app.writes(), profile.id(), inNotes), done -> { },
                e -> Fx.error(I18n.t("objects.rename"), e));
        Fx.on(VirtualKeyFiles.loading(app.writes(), app.platform().directories().data()), store -> {
            if (store.renameInMemory(profile.id(), inKeys)) {
                VirtualKeyFiles.saveToReport(app.writes(), store).ifPresent(write -> Fx.on(write, saved -> { },
                        e -> Fx.error(I18n.t("objects.rename"), e)));
            }
        }, e -> Fx.error(I18n.t("objects.rename"), e));
    }

    /** Aspetta la fine della transazione: annullata, i nomi tornano quelli di prima. */
    private static void watch(AppContext app, ConnectionProfile profile) {
        app.sessions().addTransactionListener(new BiConsumer<>() {
            @Override
            public void accept(DatabaseSession session, DatabaseSession.TransactionChange change) {
                if (!session.profile().id().equals(profile.id()) || session.transactionPending()) {
                    return;
                }
                app.sessions().removeTransactionListener(this);
                Deque<Pending> pending = PENDING.remove(profile.id());
                if (change == DatabaseSession.TransactionChange.UNDONE) {
                    undo(app, profile, session, pending);
                }
            }
        });
    }

    private static void undo(AppContext app, ConnectionProfile profile, DatabaseSession session,
            Deque<Pending> pending) {
        if (pending.isEmpty()) {
            return;
        }
        Pending step = pending.pop();
        Renamed last = step.object();
        Fx.on(kept(session, last), kept -> {
            if (!kept) {
                move(app, profile, last.inNotes().undone(), last.inKeys().undone());
                bookmarkSaved(bookmarks(app).undoBookmarkRename(app.writes(), step.bookmarks()));
            }
            undo(app, profile, session, pending);
        }, e -> { });
    }

    /** Vero se la rinomina è rimasta: dove il DDL si conferma da sé, come su MySQL, il rollback non la annulla. */
    private static CompletableFuture<Boolean> kept(DatabaseSession session, Renamed renamed) {
        if (renamed.was().kind() == MetaKind.SCHEMA) {
            return CompletableFuture.completedFuture(false);
        }
        return session.tableInfo(renamed.now()).handle((info, e) -> e == null && info.isPresent()
                && renamed.columns().values().stream().allMatch(c -> info.get().column(c).isPresent()));
    }
}
