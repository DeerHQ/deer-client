package deer.client.driver.postgresql;

import deer.client.db.lock.DdlOperation;
import deer.client.db.lock.LockBlock;
import deer.client.db.lock.LockRule;
import deer.client.db.lock.LockVariant;
import deer.client.db.lock.TableState;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.List;
import java.util.OptionalInt;
import java.util.OptionalLong;

/** I blocchi dei DDL di PostgreSQL, secondo la documentazione ufficiale. */
final class PostgresLocks {
    private static final String DOC = "https://www.postgresql.org/docs/current/";
    private static final String ALTER = DOC + "sql-altertable.html";
    private static final String CREATE = DOC + "sql-createindex.html";
    private static final String DROP = DOC + "sql-dropindex.html";
    private static final String LOCKS = DOC + "explicit-locking.html";

    static final List<LockRule> RULES = List.of(
            rule(DdlOperation.ADD_COLUMN, LockBlock.BOTH, false, ALTER),
            LockRule.of(DdlOperation.ADD_COLUMN_CONSTANT, 11, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.ADD_COLUMN_CONSTANT, LockBlock.BOTH, true, ALTER).upTo(10),
            rule(DdlOperation.ADD_COLUMN_EXPRESSION, LockBlock.BOTH, null, ALTER),
            rule(DdlOperation.DROP_COLUMN, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.ALTER_COLUMN_TYPE, LockBlock.BOTH, null, ALTER),
            rule(DdlOperation.SET_NOT_NULL, LockBlock.BOTH, false, ALTER).upTo(11),
            // Dalla 12 un CHECK già convalidato evita la lettura della tabella.
            LockRule.of(DdlOperation.SET_NOT_NULL, 12, LockBlock.BOTH, false, ALTER)
                    .with(LockVariant.NOT_NULL_STEPS, PostgresLocks::notNullSteps),
            rule(DdlOperation.ADD_FOREIGN_KEY, LockBlock.WRITES, false, ALTER)
                    .with(LockVariant.NOT_VALID, sql -> sql + " NOT VALID"),
            rule(DdlOperation.ADD_FOREIGN_KEY_NOT_VALID, LockBlock.WRITES, false, ALTER),
            rule(DdlOperation.ADD_CHECK, LockBlock.BOTH, false, ALTER)
                    .with(LockVariant.NOT_VALID, sql -> sql + " NOT VALID"),
            rule(DdlOperation.ADD_CHECK_NOT_VALID, LockBlock.BOTH, false, ALTER),
            rule(DdlOperation.VALIDATE_CONSTRAINT, LockBlock.NEITHER, false, ALTER),
            rule(DdlOperation.ADD_PRIMARY_KEY, LockBlock.BOTH, false, ALTER)
                    .with(LockVariant.INDEX_THEN_CONSTRAINT, PostgresLocks::indexThenConstraint),
            rule(DdlOperation.ADD_UNIQUE, LockBlock.BOTH, false, ALTER)
                    .with(LockVariant.INDEX_THEN_CONSTRAINT, PostgresLocks::indexThenConstraint),
            rule(DdlOperation.CREATE_INDEX, LockBlock.WRITES, false, CREATE)
                    .with(LockVariant.CONCURRENT_CREATE,
                            sql -> sql.replaceFirst("(?i)\\bINDEX\\b", "INDEX CONCURRENTLY")),
            rule(DdlOperation.CREATE_INDEX_CONCURRENTLY, LockBlock.NEITHER, false, CREATE),
            rule(DdlOperation.DROP_INDEX, LockBlock.BOTH, false, DROP)
                    .with(LockVariant.CONCURRENT_DROP,
                            sql -> sql.toUpperCase(java.util.Locale.ROOT).endsWith("CASCADE") ? null
                                    : sql.replaceFirst("(?i)\\bINDEX\\b", "INDEX CONCURRENTLY")),
            rule(DdlOperation.DROP_INDEX_CONCURRENTLY, LockBlock.NEITHER, false, DROP),
            rule(DdlOperation.DROP_TABLE, LockBlock.BOTH, false, LOCKS),
            rule(DdlOperation.TRUNCATE, LockBlock.BOTH, null, LOCKS),
            rule(DdlOperation.RENAME, LockBlock.BOTH, false, ALTER));

    private static final String ID = "(?:\"(?:[^\"]|\"\")+\"|[\\p{L}\\p{N}_$]+)";
    private static final String TABLE = "ALTER\\s+TABLE\\s+(?:IF\\s+EXISTS\\s+)?(?:ONLY\\s+)?((?:" + ID + "\\.)*("
            + ID + "))\\s+";
    private static final Pattern NOT_NULL = Pattern.compile(
            TABLE + "ALTER\\s+(?:COLUMN\\s+)?(" + ID + ")\\s+SET\\s+NOT\\s+NULL", Pattern.CASE_INSENSITIVE);
    // Solo la forma semplice: con opzioni o clausole in più non si riscrive.
    private static final Pattern KEY = Pattern.compile(TABLE + "ADD\\s+(?:CONSTRAINT\\s+(" + ID + ")\\s+)?"
            + "(PRIMARY\\s+KEY|UNIQUE)\\s*\\(\\s*(" + ID + "(?:\\s*,\\s*" + ID + ")*)\\s*\\)",
            Pattern.CASE_INSENSITIVE);

    static String notNullSteps(String sql) {
        Matcher m = NOT_NULL.matcher(sql);
        if (!m.matches()) {
            return null;
        }
        String alter = "ALTER TABLE " + m.group(1);
        String check = name(m.group(2), m.group(3), "nn");
        return alter + " ADD CONSTRAINT " + check + " CHECK (" + m.group(3) + " IS NOT NULL) NOT VALID;\n"
                + alter + " VALIDATE CONSTRAINT " + check + ";\n"
                + sql + ";\n"
                + alter + " DROP CONSTRAINT " + check;
    }

    static String indexThenConstraint(String sql) {
        Matcher m = KEY.matcher(sql);
        if (!m.matches()) {
            return null;
        }
        boolean primary = m.group(4).toUpperCase(Locale.ROOT).startsWith("PRIMARY");
        String name = m.group(3) != null ? m.group(3)
                : primary ? name(m.group(2), "pkey") : name(m.group(2), m.group(5), "key");
        return "CREATE UNIQUE INDEX CONCURRENTLY " + name + " ON " + m.group(1) + " (" + m.group(5) + ");\n"
                + "ALTER TABLE " + m.group(1) + " ADD CONSTRAINT " + name + (primary ? " PRIMARY KEY" : " UNIQUE")
                + " USING INDEX " + name;
    }

    /** Un nome composto dai pezzi, fra virgolette se serve. */
    private static String name(String... parts) {
        String joined = String.join("_", parts).replace("\"", "").replaceAll("\\s*,\\s*", "_");
        return joined.matches("[A-Za-z0-9_]+") && String.join("", parts).indexOf('"') < 0 ? joined
                : '"' + joined + '"';
    }

    private PostgresLocks() {}

    private static LockRule rule(DdlOperation op, LockBlock blocks, Boolean rewrites, String reference) {
        return LockRule.of(op, 10, blocks, rewrites, reference);
    }

    static TableState state(Connection connection, String object, boolean index) throws SQLException {
        String find = index ? "SELECT indrelid FROM pg_index WHERE indexrelid = to_regclass(?)"
                : "SELECT to_regclass(?)::oid";
        long oid;
        try (PreparedStatement s = connection.prepareStatement(find)) {
            s.setQueryTimeout(1);
            s.setString(1, object);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next() || (oid = r.getLong(1)) == 0) {
                    return TableState.UNKNOWN;
                }
            }
        }
        OptionalLong sessions = number(connection, "SELECT count(DISTINCT pid) FROM pg_locks WHERE relation = "
                + oid + " AND pid <> pg_backend_pid()");
        OptionalLong rows = number(connection, "SELECT reltuples::bigint FROM pg_class WHERE oid = " + oid
                + " AND reltuples >= 0");
        OptionalLong bytes = number(connection, "SELECT pg_total_relation_size(" + oid + ")");
        return new TableState(bytes, rows,
                sessions.isPresent() ? OptionalInt.of((int) sessions.getAsLong()) : OptionalInt.empty());
    }

    private static OptionalLong number(Connection connection, String sql) {
        try (PreparedStatement s = connection.prepareStatement(sql)) {
            s.setQueryTimeout(1);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? OptionalLong.of(r.getLong(1)) : OptionalLong.empty();
            }
        } catch (SQLException e) {
            return OptionalLong.empty();
        }
    }
}
