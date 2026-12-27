package deer.client.db;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Un nome esatto nelle chiamate di {@link DatabaseMetaData} che vogliono un
 * modello, come {@code getTables} e {@code getColumns}. Lì {@code _} vale
 * qualunque carattere: chiedendo lo schema {@code zona_a} arrivano anche le
 * tabelle di {@code zona1a}.
 *
 * <p>Ogni driver scrive a modo suo il carattere che toglie il significato ai
 * jolly, e qualcuno lo ignora. Quindi qui non si usa: {@link #pattern} dà un
 * modello che trova almeno il nome cercato, e {@link #matches} dice quali
 * righe sono davvero sue.
 */
public final class JdbcNames {
    private final String catalog;
    private final String schema;
    private final boolean ignoreCase;

    private JdbcNames(String catalog, String schema, boolean ignoreCase) {
        this.catalog = catalog;
        this.schema = schema;
        this.ignoreCase = ignoreCase;
    }

    /**
     * Le righe di un catalogo e di uno schema.
     *
     * @param catalog il catalogo chiesto; {@code null} o vuoto accetta ogni riga
     * @param schema lo schema chiesto; {@code null} o vuoto accetta ogni riga
     */
    public static JdbcNames of(DatabaseMetaData md, String catalog, String schema) {
        // Dove il motore non distingue le maiuscole, un nome scritto a mano può averle diverse.
        boolean ignoreCase;
        try {
            ignoreCase = !md.supportsMixedCaseQuotedIdentifiers();
        } catch (SQLException | UnsupportedOperationException e) {
            // Il driver non lo dice: meglio non scartare una riga giusta per una maiuscola.
            ignoreCase = true;
        }
        return new JdbcNames(catalog, schema, ignoreCase);
    }

    /**
     * Un modello JDBC che trova almeno {@code name}. I caratteri con cui un
     * driver scrive i suoi modelli diventano {@code _}, che vale qualunque
     * carattere: le righe in più le toglie {@link #matches}.
     */
    public static String pattern(String name) {
        if (name == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            out.append("\\/[]^".indexOf(c) >= 0 ? '_' : c);
        }
        return out.toString();
    }

    /** Vero se una riga con questo catalogo e questo schema è tra quelle chieste. */
    public boolean matches(String rowCatalog, String rowSchema) {
        return same(catalog, rowCatalog) && same(schema, rowSchema);
    }

    /**
     * Come {@link #matches(String, String)}, leggendo i due nomi dalla riga
     * corrente. Va chiamato prima di leggere le altre colonne: qualche driver
     * le dà solo in ordine.
     */
    public boolean matches(ResultSet rs, String catalogColumn, String schemaColumn) throws SQLException {
        return (blank(catalog) || same(catalog, rs.getString(catalogColumn)))
                && (blank(schema) || same(schema, rs.getString(schemaColumn)));
    }

    private boolean same(String wanted, String found) {
        // Un driver che non dice da dove viene la riga non la fa scartare.
        if (blank(wanted) || blank(found)) {
            return true;
        }
        String a = wanted.strip();
        String b = found.strip();
        return ignoreCase ? a.equalsIgnoreCase(b) : a.equals(b);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
