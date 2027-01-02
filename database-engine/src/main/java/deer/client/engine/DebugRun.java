package deer.client.engine;

import deer.client.db.MetaNode;
import deer.client.db.debug.DebugSession;
import deer.client.db.debug.DebugSession.Frame;
import deer.client.db.debug.DebugSession.Step;
import deer.client.db.debug.DebugSession.Variable;
import deer.client.db.debug.RoutineDebugger;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Un debug in corso: la connessione di controllo, quella che esegue la
 * routine e i comandi in fila su un thread solo. La transazione del bersaglio
 * si annulla alla fine, se non si è chiesto di confermarla.
 */
public final class DebugRun implements AutoCloseable {
    /** Quanto si aspetta un comando in corso prima di chiudere le connessioni comunque. */
    private static final int CLOSE_SECONDS = 5;
    private static final int DEPTH = 3;

    /** Dove ci si è fermati; {@code finished} se la routine è terminata. */
    public record State(boolean finished, List<Frame> stack, List<Variable> variables, String source,
            boolean committed) {}

    private final RoutineDebugger debugger;
    private final ConnectionFactory.Opener controlOpener;
    private final ConnectionFactory.Opener targetOpener;
    private final ExecutorService commands = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("debug-comandi").factory());
    private final Set<RoutineDebugger.Breakpoint> breakpoints = new HashSet<>();
    private volatile Connection control;
    private volatile Connection target;
    private volatile Statement call;
    private volatile DebugSession session;
    private volatile CompletableFuture<Void> running;
    private volatile boolean closed;
    private boolean commit;
    private volatile boolean external;

    public DebugRun(RoutineDebugger debugger, ConnectionFactory.Opener control, ConnectionFactory.Opener target) {
        this.debugger = debugger;
        this.controlOpener = control;
        this.targetOpener = target;
    }

    public RoutineDebugger debugger() {
        return debugger;
    }

    private <T> CompletableFuture<T> submit(Callable<T> work) {
        CompletableFuture<T> out = new CompletableFuture<>();
        if (closed) {
            out.cancel(false);
            return out;
        }
        commands.execute(() -> {
            try {
                out.complete(work.call());
            } catch (Exception e) {
                out.completeExceptionally(e);
            }
        });
        return out;
    }

    private Connection control() throws Exception {
        if (control == null) {
            control = controlOpener.open();
        }
        return control;
    }

    public CompletableFuture<List<RoutineDebugger.Target>> targets(MetaNode routine) {
        return submit(() -> debugger.targets(control(), routine));
    }

    public CompletableFuture<RoutineDebugger.Check> check(String routineId) {
        return submit(() -> debugger.check(control(), routineId));
    }

    /**
     * Lancia la chiamata e si ferma al primo punto di interruzione, o
     * all'ingresso se non ce ne sono.
     */
    public CompletableFuture<State> start(String routineId, String sql, Set<RoutineDebugger.Breakpoint> points,
            boolean commitAtEnd) {
        return submit(() -> {
            commit = commitAtEnd;
            target = targetOpener.open();
            target.setAutoCommit(false);
            session = debugger.open(control(), target, routineId);
            Statement statement = target.createStatement();
            call = statement;
            CompletableFuture<Void> done = new CompletableFuture<>();
            running = done;
            Thread.ofVirtual().name("debug-bersaglio").start(() -> {
                try {
                    statement.execute(sql);
                    done.complete(null);
                } catch (SQLException | RuntimeException e) {
                    done.completeExceptionally(e);
                }
                // Finita la routine, il server non risponde più al comando in attesa: si annulla,
                // ripetendo perché il comando può partire un attimo dopo.
                DebugSession waiting = session;
                for (int i = 0; i < 20 && waiting != null && session == waiting && !closed; i++) {
                    waiting.cancel();
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });
            try {
                session.awaitEntry();
            } catch (SQLException e) {
                return finished(e);
            }
            for (RoutineDebugger.Breakpoint p : points) {
                session.setBreakpoint(p);
                breakpoints.add(p);
            }
            State entry = stopped();
            return points.isEmpty() || entry.finished() || atBreakpoint(entry) ? entry : advance(Step.CONTINUE);
        });
    }

    /**
     * Aspetta la sessione di un'altra applicazione che ha acconsentito con {@code debugId}. La transazione
     * resta la sua: qui non si conferma né si annulla nulla.
     */
    public CompletableFuture<State> attach(String debugId, String routineId, Set<RoutineDebugger.Breakpoint> points) {
        return submit(() -> {
            external = true;
            running = new CompletableFuture<>();
            session = debugger.attach(control(), debugId, routineId);
            try {
                session.awaitEntry();
            } catch (SQLException e) {
                release();
                throw e;
            }
            for (RoutineDebugger.Breakpoint p : points) {
                session.setBreakpoint(p);
                breakpoints.add(p);
            }
            return stopped();
        });
    }

    /** Vero se si osserva la sessione di un'altra applicazione. */
    public boolean external() {
        return external;
    }

    public CompletableFuture<List<RoutineDebugger.DebugObject>> debugObjects(String routineId) {
        return submit(() -> debugger.debugObjects(control(), routineId));
    }

    public CompletableFuture<List<RoutineDebugger.DebugObject>> compiledForDebug(String routineId) {
        return submit(() -> debugger.compiledForDebug(control(), routineId));
    }

    /** Esegue le ricompilazioni già mostrate e confermate, una alla volta. */
    public CompletableFuture<Void> compile(List<String> statements) {
        return submit(() -> {
            try (Statement s = control().createStatement()) {
                for (String sql : statements) {
                    s.execute(sql);
                }
            }
            return null;
        });
    }

    public CompletableFuture<State> step(Step step) {
        return submit(() -> advance(step));
    }

    /**
     * Continua fino alla riga indicata, con un punto di interruzione che vale solo per questa volta.
     * Se la routine finisce, dalla riga non è passata.
     */
    public CompletableFuture<State> runTo(RoutineDebugger.Breakpoint point) {
        return submit(() -> {
            boolean temporary = !breakpoints.contains(point);
            if (temporary) {
                session.setBreakpoint(point);
                breakpoints.add(point);
            }
            State state = advance(Step.CONTINUE);
            if (temporary && !state.finished()) {
                session.removeBreakpoint(point);
                breakpoints.remove(point);
            }
            return state;
        });
    }

    /** Le variabili di un livello, con campi ed elementi fino a {@link #DEPTH} livelli. */
    private List<Variable> expanded(List<Variable> variables, int depth) throws SQLException {
        List<Variable> out = new java.util.ArrayList<>();
        for (Variable v : variables) {
            List<Variable> children = depth < DEPTH && v.value() != null ? session.children(v) : List.of();
            out.add(new Variable(v.name(), v.type(), v.value(), v.argument(), expanded(children, depth + 1)));
        }
        return out;
    }

    /** Continua finché la routine corrente torna al chiamante, o incontra un punto di interruzione. */
    public CompletableFuture<State> stepOut() {
        return submit(() -> {
            int depth = session.stack().size();
            State state;
            if (depth <= 1) {
                return advance(Step.CONTINUE);
            }
            do {
                state = advance(Step.OVER);
            } while (!closed && !state.finished() && state.stack().size() >= depth && !atBreakpoint(state));
            return state;
        });
    }

    private boolean atBreakpoint(State state) {
        if (state.stack().isEmpty()) {
            return false;
        }
        Frame top = state.stack().getFirst();
        return breakpoints.contains(new RoutineDebugger.Breakpoint(top.routineId(), top.line()));
    }

    private boolean ended() {
        DebugSession s = session;
        boolean over = s != null && s.finished();
        if (over && external) {
            running.complete(null);
        }
        return over || running.isDone();
    }

    private State advance(Step step) throws Exception {
        if (ended()) {
            return finished(null);
        }
        try {
            session.resume(step);
            return stopped();
        } catch (SQLException e) {
            return finished(e);
        }
    }

    private State stopped() throws Exception {
        if (ended()) {
            return finished(null);
        }
        List<Frame> stack = session.stack();
        if (stack.isEmpty()) {
            return new State(false, stack, List.of(), "", false);
        }
        Frame top = stack.getFirst();
        return new State(false, stack, expanded(session.variables(top.level()), 0), session.source(top.routineId()), false);
    }

    /** La routine è finita, o il comando è fallito: l'errore vero è quello della routine, se c'è. */
    private State finished(SQLException controlError) throws Exception {
        CompletableFuture<Void> done = running;
        if (controlError != null) {
            try {
                done.get(CLOSE_SECONDS, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                release();
                throw controlError;
            }
        }
        try {
            done.get();
            if (commit && !closed && target != null) {
                target.commit();
            }
            return new State(true, List.of(), List.of(), "", commit && !closed && !external);
        } catch (java.util.concurrent.ExecutionException e) {
            throw (Exception) e.getCause();
        } finally {
            release();
        }
    }

    /** I valori di un livello della pila e il suo sorgente. */
    public CompletableFuture<State> frame(State at, Frame frame) {
        return submit(() -> new State(false, at.stack(), expanded(session.variables(frame.level()), 0),
                session.source(frame.routineId()), false));
    }

    public CompletableFuture<Void> toggle(RoutineDebugger.Breakpoint point, boolean on) {
        return submit(() -> {
            if (session != null && running != null && !running.isDone()) {
                if (on) {
                    session.setBreakpoint(point);
                    breakpoints.add(point);
                } else {
                    session.removeBreakpoint(point);
                    breakpoints.remove(point);
                }
            }
            return null;
        });
    }

    /** Annulla la transazione e chiude le due connessioni. */
    private void release() {
        closeQuietly(target, true);
        target = null;
        closeQuietly(control, false);
        control = null;
        session = null;
        call = null;
        breakpoints.clear();
    }

    private static void closeQuietly(Connection c, boolean rollback) {
        if (c == null) {
            return;
        }
        try (c) {
            if (rollback && !c.getAutoCommit()) {
                c.rollback();
            }
        } catch (SQLException e) {
            // Connessione persa: il server annulla da sé.
        }
    }

    /**
     * Ferma il debug senza aspettare: prima si annulla la routine in pausa,
     * perché chiudendo solo il controllo andrebbe avanti da sola. Si può
     * chiamare dal thread dell'interfaccia.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        Thread.ofPlatform().name("debug-chiusura").start(() -> {
            DebugSession s = session;
            if (s != null) {
                s.cancel();
            }
            commands.execute(() -> {
                DebugSession paused = session;
                if (paused != null && running != null && !running.isDone()) {
                    try {
                        paused.abort();
                    } catch (SQLException e) {
                        // La sessione è già finita: basta chiudere.
                    }
                }
            });
            commands.shutdown();
            try {
                Statement executing = call;
                if (!commands.awaitTermination(CLOSE_SECONDS, TimeUnit.SECONDS) && control != null) {
                    control.abort(Runnable::run);
                }
                if (executing != null && running != null && !running.isDone()) {
                    executing.cancel();
                    running.exceptionally(e -> null).get(CLOSE_SECONDS, TimeUnit.SECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                // Si chiude comunque.
            }
            release();
        });
    }
}
