package deer.client.engine;

import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExplainedDatabaseException;
import deer.client.sql.DmlTarget;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlWrites;
import deer.client.sql.StatementKind;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * La prova senza salvare: esegue le istruzioni in una transazione, conta le
 * righe toccate e annulla sempre tutto alla fine. Per un {@code UPDATE} o
 * {@code DELETE} su una sola tabella legge anche le righe prima e dopo, con
 * la stessa condizione, dentro la stessa transazione.
 *
 * <p>Si rifiuta su una connessione in sola lettura, con istruzioni di
 * transazione ({@code COMMIT}, {@code ROLLBACK}) e, sui motori il cui DDL
 * conferma da solo la transazione ({@link DatabasePlugin#transactionalDdl()}
 * falso), con istruzioni di schema. In una transazione manuale già aperta si
 * torna a un savepoint, così il lavoro di prima resta; senza savepoint si
 * rifiuta. Ciò che non è transazionale (sequenze, effetti fuori dal
 * database) non si annulla.
 */
public final class DryRun {
    private static final Logger LOG = LoggerFactory.getLogger(DryRun.class);

    /** Righe lette al massimo prima e dopo. */
    public static final int SNAPSHOT_ROWS = 200;

    /** Di queste il server non dice quante righe hanno toccato: il driver dà zero. */
    private static final Set<String> UNCOUNTED = Set.of("DO", "CALL", "TRUNCATE");

    private DryRun() {}

    /**
     * Righe lette prima o dopo la modifica.
     *
     * @param columns le colonne
     * @param rows le righe, al massimo {@link #SNAPSHOT_ROWS}
     * @param truncated vero se ce n'erano di più
     */
    public record Snapshot(List<ColumnInfo> columns, List<List<Object>> rows, boolean truncated) {
        /** Copia le liste. */
        public Snapshot {
            columns = List.copyOf(columns);
            rows = List.copyOf(rows);
        }
    }

    /**
     * L'esito di un'istruzione della prova.
     *
     * @param sql l'istruzione
     * @param kind che cosa fa
     * @param count le righe toccate; -1 se l'istruzione legge soltanto o se il numero non si sa
     * @param unknown vero se l'istruzione può aver toccato delle righe e non si sa quante
     */
    public record Step(String sql, StatementKind kind, long count, boolean unknown) {}

    /**
     * L'esito della prova, già annullata.
     *
     * @param steps le istruzioni eseguite, in ordine
     * @param target la tabella e la condizione lette prima e dopo, se c'erano
     * @param before le righe prima, se lette
     * @param after le righe dopo, se lette
     * @param elapsed il tempo delle istruzioni, senza le letture prima e dopo
     */
    public record Outcome(List<Step> steps, Optional<DmlTarget> target, Optional<Snapshot> before,
            Optional<Snapshot> after, Duration elapsed) {
        /** Copia le istruzioni. */
        public Outcome {
            steps = List.copyOf(steps);
        }

        /**
         * Le righe toccate in tutto, senza quelle delle istruzioni di cui non si sa il numero:
         * se {@link #complete()} è falso è un minimo, non il totale.
         *
         * @return la somma
         */
        public long affected() {
            return steps.stream().mapToLong(s -> Math.max(0, s.count())).sum();
        }

        /**
         * Vero se {@link #affected()} conta tutte le istruzioni.
         *
         * @return falso se di almeno una non si sa quante righe ha toccato
         */
        public boolean complete() {
            return steps.stream().noneMatch(Step::unknown);
        }
    }

    /**
     * Perché la prova non si può fare, se non si può.
     *
     * @param plugin il plugin della connessione
     * @param profile la connessione
     * @param statements le istruzioni
     * @return il motivo, vuoto se la prova si può fare
     */
    public static Optional<Explanation> refusal(DatabasePlugin plugin, ConnectionProfile profile,
            List<String> statements) {
        if (statements.isEmpty()) {
            return Optional.of(Explanation.of(EngineProblem.DRY_NOTHING));
        }
        if (deer.client.core.ReadOnlyMode.isOn() && statements.stream()
                .anyMatch(s -> SqlWrites.writes(s, plugin.flavor()))) {
            return Optional.of(Explanation.of(EngineProblem.DRY_GLOBAL_READ_ONLY));
        }
        if (profile.readOnly()) {
            return Optional.of(Explanation.of(EngineProblem.DRY_READ_ONLY, profile.name()));
        }
        for (String sql : statements) {
            if (SqlClassifier.classify(sql, plugin.flavor()) == StatementKind.TRANSACTION) {
                return Optional.of(Explanation.of(EngineProblem.DRY_TRANSACTION, DataChange.firstWord(sql)));
            }
            if (DataChange.changesSchema(sql) && !plugin.transactionalDdl()) {
                return Optional.of(Explanation.of(EngineProblem.DRY_SCHEMA, plugin.displayName(),
                        DataChange.firstWord(sql)));
            }
        }
        return Optional.empty();
    }

    /**
     * Esegue la prova e annulla.
     *
     * @param session la sessione dell'editor
     * @param statements le istruzioni, con variabili e parametri già sostituiti
     * @return l'esito; un errore se la prova si rifiuta o se un'istruzione fallisce (anche allora si annulla)
     */
    public static CompletableFuture<Outcome> run(DatabaseSession session, List<String> statements) {
        List<String> list = List.copyOf(statements);
        Optional<Explanation> refused = refusal(session.plugin(), session.profile(), list);
        if (refused.isPresent()) {
            return CompletableFuture.failedFuture(new ExplainedDatabaseException(refused.get()));
        }
        DatabasePlugin plugin = session.plugin();
        Optional<DmlTarget> target = list.size() == 1
                ? DmlTarget.parse(list.getFirst(), plugin.flavor()) : Optional.empty();
        return session.onConnection(c -> {
            boolean auto = c.getAutoCommit();
            Savepoint savepoint = null;
            if (auto) {
                c.setAutoCommit(false);
            } else {
                try {
                    savepoint = c.setSavepoint();
                } catch (SQLException e) {
                    throw new ExplainedDatabaseException(Explanation.of(EngineProblem.DRY_NO_SAVEPOINT), e);
                }
            }
            try {
                Optional<Snapshot> before = Optional.empty();
                Optional<Snapshot> after = Optional.empty();
                String select = target.map(t -> plugin.limitQuery(t.selectSql(), SNAPSHOT_ROWS + 1)).orElse(null);
                if (select != null) {
                    before = snapshot(session, c, select);
                }
                long start = System.nanoTime();
                List<Step> steps = new ArrayList<>();
                for (String sql : list) {
                    if (session.cancelRequested()) {
                        throw new ExplainedDatabaseException(Explanation.of(EngineProblem.DRY_CANCELLED));
                    }
                    steps.add(step(session, c, sql));
                }
                Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
                if (select != null) {
                    // La stessa condizione dopo: per un DELETE di solito nessuna riga.
                    after = snapshot(session, c, select);
                }
                return new Outcome(steps, target, before, after, elapsed);
            } finally {
                boolean closed = session.realignTransaction();
                try {
                    if (auto) {
                        c.rollback();
                    } else if (!closed) {
                        c.rollback(savepoint);
                        try {
                            c.releaseSavepoint(savepoint);
                        } catch (SQLException e) {
                            LOG.debug("Rilascio del savepoint: {}", e.getMessage());
                        }
                    }
                } finally {
                    if (auto) {
                        c.setAutoCommit(true);
                    }
                }
            }
        });
    }

    private static Step step(DatabaseSession session, Connection c, String sql) throws SQLException {
        StatementKind kind = SqlClassifier.classify(sql, session.plugin().flavor());
        try (Statement st = c.createStatement()) {
            session.running(st);
            boolean rows = st.execute(session.plugin().serverText(sql));
            long count = -1;
            if (!rows) {
                count = session.plugin().statementUpdateCount(st, sql);
            } else if (SqlClassifier.returnsChangedRows(sql, session.plugin().flavor())) {
                // Con RETURNING il driver dà le righe al posto del conteggio: una per ogni riga toccata.
                try (ResultSet rs = st.getResultSet()) {
                    count = 0;
                    while (rs.next()) {
                        count++;
                    }
                }
            } else {
                st.getResultSet().close();
            }
            String verb = DataChange.firstWord(sql);
            boolean silent = count < 0 || count == 0 && UNCOUNTED.contains(verb);
            boolean unknown = silent && kind != StatementKind.DDL && !verb.equals("DROP")
                    && SqlWrites.writes(sql, session.plugin().flavor());
            return new Step(sql, kind, unknown ? -1 : count, unknown);
        } finally {
            session.running(null);
        }
    }

    /** Le righe della lettura; vuoto se la lettura non riesce, così la prova resta valida. */
    private static Optional<Snapshot> snapshot(DatabaseSession session, Connection c, String select)
            throws SQLException {
        Savepoint mark = null;
        try {
            mark = c.setSavepoint();
        } catch (SQLException e) {
            LOG.debug("Savepoint per la lettura non disponibile: {}", e.getMessage());
        }
        try (Statement st = c.createStatement()) {
            session.running(st);
            try (ResultSet rs = st.executeQuery(select)) {
                ResultSetMetaData md = rs.getMetaData();
                List<ColumnInfo> columns = new ArrayList<>();
                for (int i = 1; i <= md.getColumnCount(); i++) {
                    columns.add(new ColumnInfo(md.getColumnLabel(i), md.getColumnTypeName(i),
                            session.plugin().standardType(md.getColumnType(i))));
                }
                List<List<Object>> rows = new ArrayList<>();
                boolean truncated = false;
                while (rs.next()) {
                    if (rows.size() >= SNAPSHOT_ROWS) {
                        truncated = true;
                        break;
                    }
                    List<Object> row = new ArrayList<>(columns.size());
                    for (int i = 0; i < columns.size(); i++) {
                        row.add(ValueFormatter.read(rs, i + 1,
                                ServerTemporal.readType(columns.get(i), session.plugin()), false, null,
                                session.plugin()));
                    }
                    rows.add(row);
                }
                Snapshot snapshot = new Snapshot(columns, rows, truncated);
                if (mark != null) {
                    try {
                        c.releaseSavepoint(mark);
                    } catch (SQLException e) {
                        LOG.debug("Rilascio del savepoint: {}", e.getMessage());
                    }
                }
                return Optional.of(snapshot);
            }
        } catch (SQLException e) {
            // Una lettura fallita non deve, sui motori che lo fanno, lasciare la transazione in errore.
            if (mark != null) {
                c.rollback(mark);
            }
            LOG.debug("Righe prima e dopo non lette: {}", e.getMessage());
            return Optional.empty();
        } finally {
            session.running(null);
        }
    }
}
