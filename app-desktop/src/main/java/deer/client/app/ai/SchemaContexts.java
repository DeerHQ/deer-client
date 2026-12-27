package deer.client.app.ai;

import deer.client.ai.SchemaContext;
import deer.client.app.AppContext;
import deer.client.app.notes.NoteKey;
import deer.client.app.notes.ObjectNotes;
import deer.client.app.privacy.Masking;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.TableInfo;
import deer.client.engine.TextRows;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Trasforma i metadati del catalogo nel contesto dell'assistente. Partono
 * solo nomi, tipi, nullabilità e chiavi: niente commenti, predefiniti o
 * statistiche. Con la connessione partono anche le note scritte sugli
 * oggetti (la documentazione del progetto), ma non quelle delle colonne
 * mascherate: chi le ha segnate come sensibili non vuole che se ne parli
 * fuori.
 */
public final class SchemaContexts {
    private SchemaContexts() {}

    /** Una tabella del catalogo come la vede l'assistente. */
    public static SchemaContext.Table table(TableInfo info) {
        List<SchemaContext.Column> columns = new ArrayList<>();
        for (ColumnDef c : info.columns()) {
            columns.add(new SchemaContext.Column(c.name(), type(c), c.nullable()));
        }
        List<SchemaContext.ForeignKey> fks = new ArrayList<>();
        for (ForeignKeyDef fk : info.foreignKeys()) {
            String ref = fk.refSchema() == null || fk.refSchema().isEmpty() ? fk.refTable()
                    : fk.refSchema() + "." + fk.refTable();
            fks.add(new SchemaContext.ForeignKey(fk.columns(), ref, fk.refColumns()));
        }
        MetaKind kind = info.table().kind();
        boolean view = kind == MetaKind.VIEW || kind == MetaKind.MATERIALIZED_VIEW;
        return new SchemaContext.Table(info.table().schema(), info.table().name(), view, columns,
                info.primaryKey(), fks);
    }

    /**
     * Le note di una connessione, lette in sottofondo; nessuna se {@code profile} è {@code null}.
     * Un file illeggibile vale come nessuna nota.
     */
    public static CompletableFuture<ObjectNotes.Snapshot> notes(AppContext app, ConnectionProfile profile) {
        return profile == null || profile.id() == null ? CompletableFuture.completedFuture(ObjectNotes.Snapshot.NONE)
                : ObjectNotes.reading(app.writes(), profile.id());
    }

    /** Le tabelle del catalogo con le note della connessione, che si leggono in sottofondo. */
    public static CompletableFuture<List<SchemaContext.Table>> tables(AppContext app, ConnectionProfile profile,
            List<TableInfo> infos) {
        return notes(app, profile).thenApply(notes -> infos.stream().map(i -> table(profile, i, notes)).toList());
    }

    /**
     * Una tabella del catalogo con le note della connessione: quella della
     * tabella e quelle delle colonne che non sono mascherate.
     *
     * @param profile la connessione, o {@code null} per nessuna nota
     * @param notes le note della connessione, come le danno {@link #notes}
     */
    public static SchemaContext.Table table(ConnectionProfile profile, TableInfo info, ObjectNotes.Snapshot notes) {
        SchemaContext.Table base = table(info);
        if (profile == null) {
            return base;
        }
        Optional<NoteKey> tableKey = NoteKey.of(info.table());
        if (tableKey.isEmpty()) {
            return base;
        }
        NoteKey t = tableKey.get();
        String qualified = info.table().qualifiedName();
        List<SchemaContext.Column> columns = new ArrayList<>();
        for (SchemaContext.Column c : base.columns()) {
            String note = Masking.isSensitive(profile, qualified, c.name()) ? ""
                    : notes.text(NoteKey.column(t.schema(), t.table(), c.name()));
            columns.add(new SchemaContext.Column(c.name(), c.type(), c.nullable(), note));
        }
        return new SchemaContext.Table(base.schema(), base.name(), base.view(), columns, base.primaryKey(),
                base.foreignKeys(), notes.text(t));
    }

    /** Le righe di esempio lette dal database. */
    public static SchemaContext.Rows rows(TextRows rows) {
        return new SchemaContext.Rows(rows.columns(), rows.rows());
    }

    /** Il tipo con la dimensione, per i testi e i binari a lunghezza fissa o massima. */
    static String type(ColumnDef c) {
        String t = c.typeName();
        String lower = t.toLowerCase(Locale.ROOT);
        if (!lower.contains("(") && c.size() > 0 && c.size() < 1_000_000
                && (lower.contains("char") || lower.contains("binary"))) {
            return t + "(" + c.size() + ")";
        }
        return t;
    }
}
