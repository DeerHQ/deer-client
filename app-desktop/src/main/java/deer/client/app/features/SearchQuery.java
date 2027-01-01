package deer.client.app.features;

import deer.client.db.MetaKind;
import java.util.EnumSet;
import java.util.Set;

/**
 * Che cosa cercare nel database.
 *
 * @param text il nome, con i jolly {@code *} e {@code ?} ({@link WildcardPattern})
 * @param kinds i tipi: {@link MetaKind#TABLE}, {@link MetaKind#VIEW},
 *     {@link MetaKind#COLUMN} e {@link MetaKind#PROCEDURE} (procedure e funzioni)
 * @param caseSensitive vero per distinguere maiuscole e minuscole
 * @param limit risultati massimi in tutto
 */
public record SearchQuery(String text, Set<MetaKind> kinds, boolean caseSensitive, int limit) {

    /** Copia l'insieme e normalizza testo e limite. */
    public SearchQuery {
        text = text == null ? "" : text.strip();
        kinds = kinds.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(kinds));
        limit = limit <= 0 ? Integer.MAX_VALUE : limit;
    }

    /** Il modello compilato del testo. */
    public WildcardPattern pattern() {
        return WildcardPattern.compile(text, caseSensitive);
    }

    /** Vero se un oggetto di questo tipo va cercato. */
    public boolean wants(MetaKind kind) {
        return switch (kind) {
            case TABLE, SYSTEM_TABLE -> kinds.contains(MetaKind.TABLE);
            case VIEW, MATERIALIZED_VIEW -> kinds.contains(MetaKind.VIEW);
            case PROCEDURE, FUNCTION -> kinds.contains(MetaKind.PROCEDURE);
            case COLUMN -> kinds.contains(MetaKind.COLUMN);
            case SEQUENCE, SYNONYM, TRIGGER, PACKAGE, TYPE -> kinds.contains(kind);
            default -> false;
        };
    }
}
