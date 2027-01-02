package deer.client.engine.script;

import deer.client.core.Explanation;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.db.ScriptDialect;
import deer.client.db.ServerMessage;
import deer.client.engine.DatabaseSession;
import deer.client.engine.EngineProblem;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Esegue uno {@link ScriptProgram} su una sessione, nel thread di chi chiama. Le istruzioni passano da
 * {@link DatabaseSession#execute}: sola lettura, transazioni e conferme restano quelle della connessione, anche dopo
 * un {@code CONNECT}.
 */
public final class ScriptInterpreter {

    /** Chi ospita l'esecuzione: la finestra o la riga di comando. */
    public interface Host {
        /** La sessione di una connessione salvata. */
        DatabaseSession connect(String name) throws Exception;

        /** Rifiuta con un'eccezione un'istruzione che non si deve eseguire. */
        default void check(DatabaseSession session, String sql) throws Exception {}

        /** L'esito di un'istruzione. */
        void step(ScriptRunner.Step step);

        /** Un testo dello script o dell'interprete. */
        void message(String text);

        /** Un motivo dell'interprete, da tradurre. */
        void message(Explanation reason);
    }

    /**
     * Com'è finito lo script.
     *
     * @param executed istruzioni riuscite
     * @param failed errori
     * @param total istruzioni dello script
     * @param cancelled vero se l'utente l'ha fermato
     * @param stopped vero se si è fermato a un errore
     * @param session la sessione su cui è finito
     */
    public record Outcome(int executed, int failed, int total, boolean cancelled, boolean stopped,
            DatabaseSession session) {}

    private static final Pattern CREATED = Pattern.compile("(?is)^\\s*create\\s+(?:or\\s+replace\\s+)?"
            + "(?:(?:editionable|noneditionable|force)\\s+)*(procedure|function|package\\s+body|package|trigger"
            + "|type\\s+body|type|view)\\s+([\\w$#.\"]+)");

    private final ScriptProgram program;
    private final Host host;
    private final boolean stopOnError;
    private final ExecutionOptions options;
    private final Map<String, String> variables = new HashMap<>();
    private volatile boolean cancelled;
    private volatile DatabaseSession session;
    private boolean restoreAutoCommit;
    private final ScriptVariables binds = new ScriptVariables();
    private final ScriptLayout layout = new ScriptLayout();
    private boolean define = true;
    private boolean echo;
    private boolean feedback = true;
    private boolean serverOutput;
    private Boolean exitOnError;
    private String errorAction = "NONE";
    private String[] lastCreated;
    private Writer spool;
    private int index;
    private int executed;
    private int failed;
    private int total;

    public ScriptInterpreter(ScriptProgram program, DatabaseSession session, Map<String, String> values,
            boolean stopOnError, ExecutionOptions options, Host host) {
        this.program = program;
        this.session = session;
        this.stopOnError = stopOnError;
        this.options = options;
        this.host = host;
        values.forEach((k, v) -> variables.put(k.toUpperCase(Locale.ROOT), v));
    }

    /** Ferma lo script: l'istruzione in corso si annulla e le altre non partono. */
    public void cancel() {
        cancelled = true;
        session.cancel();
    }

    public Outcome run() throws Exception {
        total = (int) program.nodes().stream().filter(n -> n.kind() == ScriptProgram.Kind.SQL).count();
        boolean stopped = false;
        boolean completed = false;
        try {
            begin();
            for (ScriptProgram.Node node : program.nodes()) {
                if (cancelled) {
                    break;
                }
                if (node.kind() == ScriptProgram.Kind.EXIT) {
                    end(node.value());
                    break;
                }
                if (!perform(node)) {
                    stopped = true;
                    break;
                }
            }
            if (!cancelled && !stopped) {
                end("COMMIT");
            }
            completed = true;
        } finally {
            closeSpool();
            // Dopo un errore o un annullamento ciò che non è confermato resta in sospeso, e decide chi ospita.
            if (restoreAutoCommit && (!completed || !session.hasOpenTransaction())) {
                session.setAutoCommit(true).join();
            }
        }
        return new Outcome(executed, failed, total, cancelled, stopped, session);
    }

    /** Come SQL*Plus, che non conferma da sé, quando lo script chiede di annullare o confermare. */
    private void begin() {
        boolean transactional = program.nodes().stream().anyMatch(n -> (n.kind() == ScriptProgram.Kind.WHENEVER
                || n.kind() == ScriptProgram.Kind.EXIT) && n.value().equals("ROLLBACK"));
        restoreAutoCommit = transactional && session.isAutoCommit();
        if (restoreAutoCommit) {
            session.setAutoCommit(false).join();
        }
    }

    /** Conferma o annulla come chiesto; nella transazione aperta dall'utente decide lui, salvo richiesta. */
    private void end(String action) {
        if (action.equals("ROLLBACK") && !session.isAutoCommit()) {
            session.rollback().join();
        } else if (action.equals("COMMIT") && restoreAutoCommit && !session.isAutoCommit()) {
            session.commit().join();
        }
    }

    private boolean perform(ScriptProgram.Node node) throws Exception {
        switch (node.kind()) {
            case SQL -> {
                index++;
                String sql;
                try {
                    sql = substitute(node.text());
                } catch (IllegalStateException e) {
                    return failure(node.text(), Explanation.of(EngineProblem.SCRIPT_UNDEFINED, e.getMessage()), "",
                            0);
                }
                return execute(sql);
            }
            case DEFINE -> variables.put(node.text(), node.value());
            case UNDEFINE -> variables.remove(node.text());
            case ACCEPT -> { }
            case PROMPT -> {
                String text = node.text();
                try {
                    text = substitute(text);
                } catch (IllegalStateException e) {
                    // Un messaggio con una variabile tolta resta com'è scritto.
                }
                write(text, true);
            }
            case SET -> {
                boolean on = !node.value().startsWith("OFF");
                switch (node.text()) {
                    case "DEFINE" -> define = on;
                    case "ECHO" -> echo = on;
                    case "FEEDBACK" -> feedback = on;
                    default -> serverOutput = on;
                }
            }
            case SPOOL -> spool(node.text(), node.value().equals("APPEND"));
            case WHENEVER -> {
                exitOnError = node.text().equals("EXIT");
                errorAction = node.value();
            }
            case CONNECT -> connect(node.text());
            case DESCRIBE -> {
                return query(session.plugin().describeQuery(substitute(node.text())).orElse(null), "DESC");
            }
            case SHOW_ERRORS -> {
                return showErrors(substitute(node.text()));
            }
            case VARIABLE -> {
                String[] parts = node.text().split(" ", 2);
                binds.declare(parts[0], parts[1], node.value());
            }
            case PRINT -> {
                return printVariables(node.text());
            }
            case LAYOUT -> layout.command(node.text(), node.value());
            case EXIT -> { }
        }
        return true;
    }

    private boolean printVariables(String names) throws IOException {
        List<ScriptVariables.Variable> wanted = new ArrayList<>();
        if (names.isBlank()) {
            wanted.addAll(binds.all());
        } else {
            for (String name : names.split("[\\s,]+")) {
                var found = binds.get(name.startsWith(":") ? name.substring(1) : name);
                if (found.isEmpty()) {
                    return failure("PRINT " + name, Explanation.of(EngineProblem.SCRIPT_UNDEFINED, name), "", 0);
                }
                wanted.add(found.get());
            }
        }
        for (ScriptVariables.Variable v : wanted) {
            if (v.value instanceof ScriptVariables.Cursor cursor) {
                var printer = layout.new Printer(cursor.columns());
                writeAll(printer.header());
                for (List<Object> row : cursor.rows()) {
                    writeAll(printer.row(row));
                }
                writeAll(printer.footer());
            } else {
                write(v.name, true);
                write(v.value == null ? "" : v.value.toString(), true);
            }
        }
        return true;
    }

    private void writeAll(List<String> lines) throws IOException {
        for (String line : lines) {
            write(line, true);
        }
    }

    private void connect(String name) throws Exception {
        end("COMMIT");
        if (restoreAutoCommit && !session.hasOpenTransaction()) {
            session.setAutoCommit(true).join();
        }
        session = host.connect(name);
        begin();
        write("CONNECT " + name, true);
    }

    private boolean showErrors(String written) throws IOException {
        String[] object = lastCreated;
        if (!written.isBlank()) {
            String[] parts = written.split("\\s+");
            object = parts.length < 2 ? null : new String[] {
                String.join(" ", java.util.Arrays.copyOf(parts, parts.length - 1)).toUpperCase(Locale.ROOT),
                parts[parts.length - 1]};
        }
        if (object == null) {
            host.message(Explanation.of(EngineProblem.SCRIPT_NO_ERRORS));
            return true;
        }
        return query(session.plugin().compileErrorsQuery(object[0], object[1]).orElse(null), "SHOW ERRORS");
    }

    private boolean query(String sql, String command) throws IOException {
        if (sql == null) {
            return failure(command, Explanation.of(EngineProblem.SCRIPT_UNSUPPORTED, command), "", 0);
        }
        try {
            print(session.execute(sql, options).join());
        } catch (RuntimeException e) {
            return failure(command, null, message(e), 0);
        }
        return true;
    }

    private boolean execute(String sql) throws Exception {
        if (echo) {
            write(sql, true);
        }
        long start = System.nanoTime();
        List<ServerMessage> output = new ArrayList<>();
        try {
            host.check(session, sql);
            ExecutionOptions o = serverOutput ? options.withServerOutput(output::addAll) : options;
            var bound = binds.binds(sql);
            ExecutionResult result = (bound.isPresent() ? session.executeBound(sql, o, bound.get())
                    : session.execute(sql, o)).join();
            for (ServerMessage m : output) {
                write(m.text(), true);
            }
            long count = print(result);
            executed++;
            host.step(new ScriptRunner.Step(index, total, sql, "", Duration.ofNanos(System.nanoTime() - start),
                    count));
        } catch (java.util.concurrent.CompletionException | java.util.concurrent.CancellationException e) {
            for (ServerMessage m : output) {
                write(m.text(), true);
            }
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return failure(sql, Explanation.find(cause).orElse(null), message(e), System.nanoTime() - start);
        }
        Matcher created = CREATED.matcher(sql);
        if (session.plugin().scriptDialect().style() == ScriptDialect.Style.SQLPLUS && created.find()) {
            lastCreated = new String[] {created.group(1).toUpperCase(Locale.ROOT).replaceAll("\\s+", " "),
                created.group(2)};
        }
        return true;
    }

    private static String message(Throwable e) {
        Throwable cause = e.getCause() == null ? e : e.getCause();
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    /** Dice l'errore e fa ciò che lo script chiede; falso se ci si deve fermare. */
    private boolean failure(String sql, Explanation reason, String error, long nanos) throws IOException {
        failed++;
        String text = error.isEmpty() && reason != null
                ? new deer.client.core.ExplainedArgumentException(reason).getMessage() : error;
        host.step(new ScriptRunner.Step(index, total, sql, text, Duration.ofNanos(nanos), -1, reason));
        writeSpool("ERROR: " + text);
        boolean stop = exitOnError == null ? stopOnError : exitOnError;
        end(errorAction);
        return !stop && !cancelled;
    }

    private String substitute(String text) {
        ScriptDialect.Style style = program.style();
        if (style == ScriptDialect.Style.NONE || style == ScriptDialect.Style.SQLPLUS && !define) {
            return text;
        }
        Matcher m = (style == ScriptDialect.Style.SQLPLUS ? ScriptProgram.AMPERSAND : ScriptProgram.DOLLAR)
                .matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value = variables.get(m.group(1).toUpperCase(Locale.ROOT));
            if (value == null) {
                throw new IllegalStateException(m.group(1));
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        return m.appendTail(out).toString();
    }

    /** Scrive il risultato nel file di uscita, con tutte le righe; dà le righe lette o toccate. */
    private long print(ExecutionResult result) throws IOException {
        if (result instanceof ExecutionResult.Update update) {
            if (feedback && update.count() >= 0) {
                writeSpool("(" + update.count() + ")");
            }
            return update.count();
        }
        ExecutionResult.Rows rows = (ExecutionResult.Rows) result;
        var printer = layout.new Printer(rows.columns().stream().map(ColumnInfo::label).toList());
        for (String line : printer.header()) {
            write(line, false);
        }
        long count = 0;
        while (true) {
            for (List<Object> row : rows.rows()) {
                for (String line : printer.row(row)) {
                    write(line, false);
                }
                count++;
            }
            if (!rows.hasMore() || spool == null || cancelled) {
                break;
            }
            rows = session.fetchMore(options.pageSize()).join();
        }
        for (String line : printer.footer()) {
            write(line, false);
        }
        if (feedback) {
            writeSpool("(" + count + ")");
        }
        return count;
    }

    private void write(String line, boolean shown) throws IOException {
        if (shown) {
            host.message(line);
        }
        writeSpool(line);
    }

    private void writeSpool(String line) throws IOException {
        if (spool != null) {
            spool.write(line);
            spool.write(System.lineSeparator());
            spool.flush();
        }
    }

    private void spool(String file, boolean append) throws IOException {
        closeSpool();
        if (file.isEmpty()) {
            return;
        }
        Path target = Path.of(file);
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        spool = Files.newBufferedWriter(target, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                append ? StandardOpenOption.APPEND : StandardOpenOption.TRUNCATE_EXISTING);
    }

    private void closeSpool() throws IOException {
        if (spool != null) {
            spool.close();
            spool = null;
        }
    }
}
