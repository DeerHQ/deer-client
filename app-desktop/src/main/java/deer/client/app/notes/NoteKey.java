package deer.client.app.notes;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.Comparator;
import java.util.Locale;
import java.util.Optional;

/**
 * L'oggetto a cui è attaccata una nota: il database, uno schema, una tabella
 * (o vista) o una colonna. I nomi vuoti dicono il livello: tutto vuoto è il
 * database; solo lo schema è lo schema; schema e tabella la tabella; con la
 * colonna, la colonna. Nei database senza schemi (SQLite) lo schema è vuoto;
 * in quelli dove il catalogo fa da schema (MySQL) è il catalogo.
 *
 * @param schema lo schema, o vuoto
 * @param table la tabella o vista, o vuota
 * @param column la colonna, o vuota
 */
public record NoteKey(String schema, String table, String column) implements Comparable<NoteKey> {

    /** Il livello dell'oggetto. */
    public enum Level {
        DATABASE, SCHEMA, TABLE, COLUMN
    }

    private static final Comparator<NoteKey> ORDER = Comparator
            .comparing((NoteKey k) -> k.schema().toLowerCase(Locale.ROOT))
            .thenComparing(k -> k.table().toLowerCase(Locale.ROOT))
            .thenComparing(k -> k.column().toLowerCase(Locale.ROOT))
            .thenComparing((NoteKey k) -> k.schema()).thenComparing((NoteKey k) -> k.table())
            .thenComparing((NoteKey k) -> k.column());

    /** Mai {@code null}, senza spazi intorno. */
    public NoteKey {
        schema = schema == null ? "" : schema.strip();
        table = table == null ? "" : table.strip();
        column = column == null ? "" : column.strip();
        if (!column.isEmpty() && table.isEmpty()) {
            throw new IllegalArgumentException("Una colonna ha bisogno della sua tabella");
        }
    }

    /** Il database della connessione. */
    public static NoteKey database() {
        return new NoteKey("", "", "");
    }

    /** Uno schema. */
    public static NoteKey schema(String schema) {
        return new NoteKey(schema, "", "");
    }

    /** Una tabella o vista. */
    public static NoteKey table(String schema, String table) {
        return new NoteKey(schema, table, "");
    }

    /** Una colonna. */
    public static NoteKey column(String schema, String table, String column) {
        return new NoteKey(schema, table, column);
    }

    /** Il livello. */
    public Level level() {
        if (!column.isEmpty()) {
            return Level.COLUMN;
        }
        if (!table.isEmpty()) {
            return Level.TABLE;
        }
        return schema.isEmpty() ? Level.DATABASE : Level.SCHEMA;
    }

    /** La tabella della colonna, o questa stessa chiave per gli altri livelli. */
    public NoteKey tableKey() {
        return column.isEmpty() ? this : new NoteKey(schema, table, "");
    }

    /** Il nome mostrato: {@code schema.tabella.colonna}, solo le parti che ci sono. */
    public String label() {
        StringBuilder sb = new StringBuilder(schema);
        for (String part : new String[] {table, column}) {
            if (!part.isEmpty()) {
                if (!sb.isEmpty()) {
                    sb.append('.');
                }
                sb.append(part);
            }
        }
        return sb.toString();
    }

    /**
     * La chiave di un nodo del navigator, se il nodo può avere una nota:
     * catalogo, schema, tabella, vista, vista materializzata e colonna. Un
     * catalogo vale come uno schema, e lo schema di un oggetto senza schema è
     * il suo catalogo: nei database dove il catalogo fa da schema (MySQL) le
     * note combaciano con quelle della documentazione. La nota del database
     * sta sul nodo della connessione.
     */
    public static Optional<NoteKey> of(MetaNode node) {
        if (node == null) {
            return Optional.empty();
        }
        String schema = blank(node.schema()) ? nz(node.catalog()) : node.schema();
        return switch (node.kind()) {
            case CATALOG, SCHEMA -> Optional.of(schema(node.name()));
            case TABLE, VIEW, MATERIALIZED_VIEW -> Optional.of(table(schema, node.name()));
            case COLUMN -> blank(node.table()) ? Optional.empty()
                    : Optional.of(column(schema, node.table(), node.name()));
            default -> Optional.empty();
        };
    }

    /** Vero per i tipi di nodo che possono avere una nota. */
    public static boolean notable(MetaKind kind) {
        return switch (kind) {
            case CATALOG, SCHEMA, TABLE, VIEW, MATERIALIZED_VIEW, COLUMN -> true;
            default -> false;
        };
    }

    @Override
    public int compareTo(NoteKey o) {
        return ORDER.compare(this, o);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
