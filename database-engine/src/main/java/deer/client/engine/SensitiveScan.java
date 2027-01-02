package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.JdbcMetadata;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Cerca i dati personali nelle tabelle di uno schema leggendo un campione di
 * righe. Solo letture, su una connessione in più. I valori letti restano in
 * memoria il tempo di contarli: nel risultato ci sono solo conteggi, e gli
 * errori del database, che possono ripetere un valore, non si conservano.
 */
public final class SensitiveScan {

    /** Com'è andata la lettura di una colonna. */
    public enum Status {
        /** Letta: {@link Column#findings()} dice che cosa c'è. */
        CHECKED,
        /** La lettura è andata, ma non c'era alcun valore. */
        NO_VALUES,
        /** Non controllata: permessi. */
        PERMISSION,
        /** Non controllata: limite di tempo. */
        TIMEOUT,
        /** Non controllata: scansione annullata. */
        CANCELLED,
        /** Non controllata: tipo che non si legge come testo. */
        UNSUPPORTED,
        /** Non controllata: errore di lettura. */
        FAILED
    }

    /** Quanto è probabile che la colonna contenga quel tipo di dato. */
    public enum Confidence { LOW, MEDIUM, HIGH }

    /** Un tipo riconosciuto, con la percentuale dei valori letti. */
    public record Finding(String rule, int percent, Confidence confidence) {}

    /**
     * Una colonna.
     *
     * @param column il nome; vuoto se della tabella non si sono lette le colonne
     * @param values i valori non nulli letti
     */
    public record Column(MetaNode table, String column, Status status, int values, List<Finding> findings) {
        public Column {
            findings = List.copyOf(findings);
        }

        public boolean checked() {
            return status == Status.CHECKED || status == Status.NO_VALUES;
        }
    }

    /** Secondi massimi per leggere il campione di una tabella. */
    public static final int TIMEOUT_SECONDS = 30;

    private final DatabaseSession session;
    private final AtomicReference<Statement> running = new AtomicReference<>();
    private volatile boolean cancelled;

    public SensitiveScan(DatabaseSession session) {
        this.session = session;
    }

    public void cancel() {
        cancelled = true;
        Statement st = running.get();
        if (st != null) {
            try {
                st.cancel();
            } catch (SQLException ignored) {
                // Il driver non sa annullare: ci si ferma alla tabella successiva.
            }
        }
    }

    /**
     * Il tipo probabile di una colonna dai conteggi, o {@code null}.
     *
     * @param matched valori riconosciuti
     * @param values valori non nulli letti
     */
    static Finding finding(SensitiveRules.Rule rule, int matched, int values) {
        if (matched == 0 || values == 0 || matched < rule.minimumShare() * values) {
            return null;
        }
        double share = (double) matched / values;
        Confidence confidence = share >= 0.8 && values >= 5 ? Confidence.HIGH
                : share >= 0.5 ? Confidence.MEDIUM : Confidence.LOW;
        return new Finding(rule.id(), (int) Math.max(1, Math.round(share * 100)), confidence);
    }

    /**
     * Legge al massimo {@code maxRows} righe da ogni tabella o vista dello schema.
     *
     * @param onTable riceve le colonne di ogni tabella, da un thread in background
     * @return tutte le colonne, comprese quelle non controllate
     */
    public CompletableFuture<List<Column>> run(String catalog, String schema, int maxRows,
            List<SensitiveRules.Rule> rules, Consumer<List<Column>> onTable) {
        int limit = Math.max(1, maxRows);
        DatabasePlugin plugin = session.plugin();
        return CompletableFuture.supplyAsync(() -> {
            List<Column> out = new ArrayList<>();
            try (SideConnection.Lease lease = session.leaseSideConnection()) {
                Connection c = lease.connection();
                List<MetaNode> tables;
                Map<String, List<ColumnDef>> columns;
                try {
                    DatabaseMetaData md = c.getMetaData();
                    tables = JdbcMetadata.tables(md, catalog, schema);
                    columns = plugin.dataSearchColumns(md, catalog, schema, tables);
                } catch (SQLException e) {
                    lease.failed(e);
                    throw e;
                }
                for (MetaNode table : tables) {
                    List<ColumnDef> defs = columns.getOrDefault(table.name(), List.of());
                    List<Column> read = defs.isEmpty()
                            ? List.of(notChecked(table, "", cancelled ? Status.CANCELLED : Status.PERMISSION))
                            : cancelled ? defs.stream().map(d -> notChecked(table, d.name(), Status.CANCELLED)).toList()
                                    : scan(lease, plugin, table, defs, rules, limit);
                    out.addAll(read);
                    onTable.accept(read);
                }
            } catch (SQLException | DatabaseException e) {
                throw new CompletionException(e instanceof DatabaseException d ? d : DatabaseException.of(
                        (SQLException) e));
            }
            if (cancelled && out.isEmpty()) {
                throw new CompletionException(new ExplainedDatabaseException(
                        Explanation.of(EngineProblem.SEARCH_CANCELLED)));
            }
            return List.copyOf(out);
        }, r -> Thread.ofVirtual().name("dati-sensibili").start(r));
    }

    private static Column notChecked(MetaNode table, String column, Status status) {
        return new Column(table, column, status, 0, List.of());
    }

    /** Non tutti i driver dichiarano il tipo JDBC dei binari: vale anche il nome scritto nella tabella. */
    private static boolean binary(ColumnDef column) {
        int type = column.jdbcType();
        String name = column.typeName().toUpperCase(java.util.Locale.ROOT);
        return name.contains("BLOB") || name.contains("BINARY") || type == Types.BINARY || type == Types.VARBINARY || type == Types.LONGVARBINARY
                || type == Types.BLOB;
    }

    private List<Column> scan(SideConnection.Lease lease, DatabasePlugin plugin, MetaNode table,
            List<ColumnDef> defs, List<SensitiveRules.Rule> rules, int limit) {
        int[] values = new int[defs.size()];
        int[][] matched = new int[defs.size()][rules.size()];
        Status[] failed = new Status[defs.size()];
        try (Statement st = lease.connection().createStatement()) {
            running.set(st);
            st.setMaxRows(limit);
            try {
                st.setQueryTimeout(TIMEOUT_SECONDS);
            } catch (SQLException ignored) {
                // Il driver non ha un limite di tempo: resta il limite di righe.
            }
            try (ResultSet rs = st.executeQuery(plugin.dataQuery(table, "", "", limit))) {
                var md = rs.getMetaData();
                int[] at = new int[defs.size()];
                for (int i = 0; i < defs.size(); i++) {
                    for (int j = 1; j <= md.getColumnCount(); j++) {
                        if (md.getColumnLabel(j).equals(defs.get(i).name())) {
                            at[i] = j;
                        }
                    }
                    if (binary(defs.get(i))) {
                        failed[i] = Status.UNSUPPORTED;
                    } else if (at[i] == 0) {
                        failed[i] = Status.FAILED;
                    }
                }
                int rows = 0;
                long deadline = System.nanoTime() + TIMEOUT_SECONDS * 1_000_000_000L;
                while (rows < limit && !cancelled && rs.next()) {
                    rows++;
                    if (System.nanoTime() > deadline) {
                        return defs.stream().map(d -> notChecked(table, d.name(), Status.TIMEOUT)).toList();
                    }
                    for (int i = 0; i < defs.size(); i++) {
                        if (failed[i] != null) {
                            continue;
                        }
                        String value;
                        try {
                            value = rs.getString(at[i]);
                        } catch (SQLException e) {
                            failed[i] = Status.FAILED;
                            continue;
                        }
                        if (value == null || value.isBlank()) {
                            continue;
                        }
                        values[i]++;
                        String prepared = SensitiveRules.prepare(value);
                        for (int r = 0; r < rules.size(); r++) {
                            if (rules.get(r).matches().test(prepared)) {
                                matched[i][r]++;
                            }
                        }
                    }
                }
            }
        } catch (SQLException | RuntimeException e) {
            Status status = cancelled ? Status.CANCELLED : status(e);
            lease.failed(e);
            recover(lease);
            return defs.stream().map(d -> notChecked(table, d.name(), status)).toList();
        } finally {
            running.set(null);
        }
        List<Column> out = new ArrayList<>(defs.size());
        for (int i = 0; i < defs.size(); i++) {
            String name = defs.get(i).name();
            if (failed[i] != null || cancelled) {
                out.add(notChecked(table, name, failed[i] != null ? failed[i] : Status.CANCELLED));
                continue;
            }
            List<Finding> findings = new ArrayList<>();
            for (int r = 0; r < rules.size(); r++) {
                Finding f = finding(rules.get(r), matched[i][r], values[i]);
                if (f != null) {
                    findings.add(f);
                }
            }
            out.add(new Column(table, name, values[i] == 0 ? Status.NO_VALUES : Status.CHECKED, values[i], findings));
        }
        return out;
    }

    private static Status status(Exception e) {
        if (e instanceof SQLTimeoutException) {
            return Status.TIMEOUT;
        }
        if (e instanceof SQLException s) {
            // 42501 è lo standard; SQL Server usa 229 e 230, Oracle 942 e 1031.
            int code = s.getErrorCode();
            if ("42501".equals(s.getSQLState()) || code == 229 || code == 230 || code == 942 || code == 1031) {
                return Status.PERMISSION;
            }
        }
        return Status.FAILED;
    }

    /**
     * Chi può leggere una tabella secondo i permessi diretti sull'oggetto; vuoto
     * se il database non lo dice. Ruoli, gruppi e amministratori non compaiono.
     */
    public CompletableFuture<List<String>> readers(MetaNode table) {
        return CompletableFuture.supplyAsync(() -> {
            try (SideConnection.Lease lease = session.leaseSideConnection()) {
                Set<String> out = new LinkedHashSet<>();
                try (ResultSet rs = lease.connection().getMetaData()
                        .getTablePrivileges(table.catalog(), table.schema(), table.name())) {
                    while (rs.next()) {
                        if ("SELECT".equalsIgnoreCase(rs.getString("PRIVILEGE"))) {
                            out.add(rs.getString("GRANTEE"));
                        }
                    }
                } catch (SQLException e) {
                    lease.failed(e);
                    recover(lease);
                    return List.of();
                }
                return List.copyOf(out);
            } catch (DatabaseException e) {
                throw new CompletionException(e);
            }
        }, r -> Thread.ofVirtual().name("dati-sensibili-lettori").start(r));
    }

    private static void recover(SideConnection.Lease lease) {
        try {
            if (!lease.connection().getAutoCommit()) {
                lease.connection().rollback();
            }
        } catch (SQLException e) {
            lease.failed(e);
        }
    }
}
