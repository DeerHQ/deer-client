package deer.client.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;

/**
 * Le colonne di una tabella a cui il valore lo assegna il server, oltre a quelle calcolate da una formula
 * ({@link ColumnDef#generated()}). Un {@code UPDATE} che dà loro un valore è rifiutato.
 *
 * @param never colonne che nemmeno un {@code INSERT} può scrivere, come {@code ROWVERSION}
 * @param identity chiavi con un numero sempre del server, come {@code GENERATED ALWAYS AS IDENTITY}
 * @param insert come un {@code INSERT} scrive una di {@code identity}
 */
public record AssignedColumns(Set<String> never, Set<String> identity, IdentityInsert insert) {
    /** Nessuna colonna. */
    public static final AssignedColumns NONE = new AssignedColumns(Set.of(), Set.of(), IdentityInsert.OVERRIDING);

    /** Copia gli insiemi. */
    public AssignedColumns {
        never = Set.copyOf(never);
        identity = Set.copyOf(identity);
    }

    /**
     * Le chiavi identity lette dal catalogo. Se nessuna colonna ha un valore automatico non chiede niente.
     *
     * @param sql una query con schema e tabella come parametri, che dà i nomi delle colonne
     */
    public static AssignedColumns read(Connection connection, TableInfo table, String sql, IdentityInsert insert)
            throws SQLException {
        if (table.columns().stream().noneMatch(ColumnDef::autoIncrement)) {
            return NONE;
        }
        Set<String> names = new HashSet<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, table.table().schema());
            ps.setString(2, table.table().name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    names.add(rs.getString(1));
                }
            }
        }
        return new AssignedColumns(Set.of(), names, insert);
    }
}
