package deer.client.engine;

import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.lock.DdlStatement;
import deer.client.db.lock.LockRule;
import deer.client.db.lock.TableState;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Che cosa bloccherà un DDL: la regola del motore e lo stato della tabella, letto su una connessione a parte.
 * Passato il tempo dato, l'avviso esce con ciò che c'è.
 */
public final class LockAdvisor {
    /** Entro quando l'avviso deve comparire. */
    public static final Duration TIMEOUT = Duration.ofMillis(1800);
    /** L'attesa massima del blocco proposta. */
    public static final int WAIT_SECONDS = 5;

    private static final Logger LOG = LoggerFactory.getLogger(LockAdvisor.class);
    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private LockAdvisor() {}

    /**
     * L'avviso per un DDL.
     *
     * @param statement l'istruzione riconosciuta
     * @param rule la regola; vuota vuol dire «effetto non noto»
     * @param state dimensione, righe e sessioni, per quanto note
     * @param variant l'istruzione che blocca meno, se c'è
     * @param timeout l'istruzione che limita l'attesa, se il motore ne ha una
     */
    public record Advice(DdlStatement statement, Optional<LockRule> rule, TableState state,
            Optional<String> variant, Optional<String> timeout) {

        /** Il testo da accettare: attesa massima e variante, o l'istruzione com'è. Vuoto se non cambia nulla. */
        public Optional<String> proposal() {
            if (variant.isEmpty() && timeout.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(timeout.map(t -> t + ";\n").orElse("") + variant.orElse(statement.sql()) + ";\n");
        }
    }

    /** L'avviso, vuoto se l'istruzione non è un DDL che può bloccare. */
    public static CompletableFuture<Optional<Advice>> advise(DatabaseSession session, String sql) {
        Optional<DdlStatement> parsed = DdlStatement.parse(sql);
        if (parsed.isEmpty()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        DdlStatement statement = parsed.get();
        DatabasePlugin plugin = session.plugin();
        AtomicReference<Integer> version = new AtomicReference<>();
        AtomicReference<TableState> state = new AtomicReference<>(TableState.UNKNOWN);
        CompletableFuture<Void> read = CompletableFuture.runAsync(() -> {
            try {
                session.withSideConnection(c -> {
                    version.set(plugin.majorVersion(c));
                    if (statement.object() != null) {
                        state.set(plugin.tableState(c, statement.object(), statement.index()));
                    }
                    return null;
                });
            } catch (SQLException | DatabaseException | RuntimeException e) {
                LOG.debug("Stato della tabella non disponibile: {}", e.getMessage());
            }
        }, EXECUTOR);
        return read.orTimeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).handle((v, e) -> {
            Integer major = version.get();
            Optional<LockRule> rule = major == null ? Optional.empty()
                    : LockRule.find(plugin.lockRules(), statement.operation(), major);
            Optional<String> variant = rule.filter(r -> r.rewrite() != null)
                    .map(r -> r.rewrite().apply(statement.sql()));
            return Optional.of(new Advice(statement, rule, state.get(), variant,
                    plugin.lockTimeoutStatement(WAIT_SECONDS)));
        });
    }
}
