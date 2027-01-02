package deer.client.driver.sqlserver;

import deer.client.db.lock.DdlOperation;
import deer.client.db.lock.LockBlock;
import deer.client.db.lock.LockRule;
import deer.client.db.lock.LockVariant;
import deer.client.db.lock.TableState;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.OptionalInt;
import java.util.OptionalLong;

/** I blocchi dei DDL di SQL Server (2016 e successivi), secondo la documentazione ufficiale. */
final class SqlServerLocks {
    private static final String DOC = "https://learn.microsoft.com/en-us/sql/";
    private static final String ALTER = DOC + "t-sql/statements/alter-table-transact-sql";
    private static final String INDEX = DOC + "relational-databases/indexes/guidelines-for-online-index-operations";
    private static final String CREATE = DOC + "t-sql/statements/create-index-transact-sql";

    static final List<LockRule> RULES = List.of(
            rule(DdlOperation.ADD_COLUMN, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.ADD_COLUMN_CONSTANT, LockBlock.BOTH, null, ALTER),
            rule(DdlOperation.DROP_COLUMN, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.ALTER_COLUMN_TYPE, LockBlock.BOTH, null, ALTER),
            rule(DdlOperation.ADD_FOREIGN_KEY, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.ADD_CHECK, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.ADD_PRIMARY_KEY, LockBlock.BOTH, null, ALTER)
                    .with(LockVariant.ONLINE_INDEX, SqlServerLocks::onlineKey),
            rule(DdlOperation.ADD_UNIQUE, LockBlock.BOTH, null, ALTER)
                    .with(LockVariant.ONLINE_INDEX, SqlServerLocks::onlineKey),
            // Mentre costruisce l'indice le letture passano, ma alla fine prende Sch-M e lo tiene fino alla
            // conferma della transazione: anche le letture restano ferme, come vede LiveDdlLockTest.
            rule(DdlOperation.CREATE_INDEX, LockBlock.BOTH, false, CREATE)
                    .with(LockVariant.ONLINE_INDEX, sql -> sql.toUpperCase(java.util.Locale.ROOT).contains("WITH")
                            ? null : sql + " WITH (ONLINE = ON)"),
            rule(DdlOperation.CREATE_CLUSTERED_INDEX, LockBlock.BOTH, true, INDEX),
            rule(DdlOperation.DROP_INDEX, LockBlock.BOTH, null, INDEX),
            rule(DdlOperation.DROP_TABLE, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.TRUNCATE, LockBlock.BOTH, false, DOC + "t-sql/statements/truncate-table-transact-sql"));

    private SqlServerLocks() {}

    /** Solo il vincolo senza opzioni: dopo la parentesi delle colonne non c'è altro. */
    static String onlineKey(String sql) {
        return sql.endsWith(")") && !sql.toUpperCase(java.util.Locale.ROOT).matches("(?s).*\\bWITH\\b.*")
                ? sql + " WITH (ONLINE = ON)" : null;
    }

    private static LockRule rule(DdlOperation op, LockBlock blocks, Boolean rewrites, String reference) {
        return LockRule.of(op, 13, blocks, rewrites, reference);
    }

    static TableState state(Connection connection, String object, boolean index) {
        // Con un indice senza «ON tabella» la tabella non si conosce.
        if (index) {
            return TableState.UNKNOWN;
        }
        OptionalLong bytes = number(connection, "SELECT SUM(reserved_page_count) * 8192 "
                + "FROM sys.dm_db_partition_stats WHERE object_id = OBJECT_ID(?)", object);
        OptionalLong rows = number(connection, "SELECT SUM(rows) FROM sys.partitions "
                + "WHERE object_id = OBJECT_ID(?) AND index_id IN (0, 1)", object);
        OptionalLong sessions = number(connection, "SELECT COUNT(DISTINCT request_session_id) "
                + "FROM sys.dm_tran_locks WHERE resource_type = 'OBJECT' AND resource_database_id = DB_ID() "
                + "AND resource_associated_entity_id = OBJECT_ID(?) AND request_session_id <> @@SPID", object);
        return new TableState(bytes, rows,
                sessions.isPresent() ? OptionalInt.of((int) sessions.getAsLong()) : OptionalInt.empty());
    }

    private static OptionalLong number(Connection connection, String sql, String object) {
        try (PreparedStatement s = connection.prepareStatement(sql)) {
            s.setQueryTimeout(1);
            s.setString(1, object);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) {
                    return OptionalLong.empty();
                }
                long value = r.getLong(1);
                return r.wasNull() ? OptionalLong.empty() : OptionalLong.of(value);
            }
        } catch (SQLException e) {
            return OptionalLong.empty();
        }
    }
}
