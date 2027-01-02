package deer.client.app.automation;

import deer.client.app.shell.ScriptFiles;
import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.dashboard.ReadOnlySql;
import deer.client.analysis.quality.QualityRuleSet;
import deer.client.analysis.quality.QualityRun;
import deer.client.analysis.quality.QualityRunner;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.sqleditor.ScriptVariables;
import deer.client.app.tools.SavedTasks;
import deer.client.app.tools.TransferJobs;
import deer.client.app.transfer.ComputedLookup;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.ColumnInfo;
import deer.client.db.RowSink;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.sql.StatementKind;
import deer.client.sqltools.Parameter;
import deer.client.sqltools.SqlParameters;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import deer.client.transfer.ReplacingWriter;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Esegue attività senza interfaccia, per il pianificatore e per la CLI:
 * le attività salvate (export e copia), gli script con le protezioni di
 * {@link WriteGuard}, l'export del risultato di una query e i passi delle
 * attività composte. Ogni metodo blocca il thread di chi chiama.
 */
public final class TaskEngine {
    private static final Logger LOG = LoggerFactory.getLogger(TaskEngine.class);

    /** Chi apre le connessioni: dall'applicazione o, nella CLI, dall'archivio delle credenziali. */
    @FunctionalInterface
    public interface SessionOpener {
        DatabaseSession open(ConnectionProfile profile) throws Exception;
    }

    private final Function<String, Optional<ConnectionProfile>> profiles;
    private final SessionOpener opener;
    private final SavedTasks savedTasks;
    private final ExecutionOptions exec;
    private final boolean accepted;

    /**
     * @param profiles le connessioni per id
     * @param accepted vero se l'utente ha accettato scritture in UAT/PROD e istruzioni distruttive
     */
    public TaskEngine(Function<String, Optional<ConnectionProfile>> profiles, SessionOpener opener,
            SavedTasks savedTasks, int fetchSize, int pageSize, boolean accepted) {
        this.profiles = profiles;
        this.opener = opener;
        this.savedTasks = savedTasks;
        this.exec = new ExecutionOptions(fetchSize, pageSize, accepted);
        this.accepted = accepted;
    }

    /** La connessione con quell'id. */
    public ConnectionProfile profile(String id) throws IOException {
        return profiles.apply(id).orElseThrow(() -> new MissingException(I18n.t("task.connectionNotFound", id)));
    }

    /** Esegue un'attività salvata. */
    public String runSaved(SavedTasks.Task task, Consumer<String> log) throws Exception {
        ConnectionProfile source = profile(task.sourceProfileId());
        DatabaseSession target = null;
        if (task.kind() == SavedTasks.Kind.BACKUP) {
            throw new RefusedException(I18n.t("tasks.backupInteractive", task.name()));
        }
        if (task.kind() == SavedTasks.Kind.COPY) {
            ConnectionProfile dest = profile(task.targetProfileId());
            if (deer.client.core.ReadOnlyMode.isOn()) {
                throw new RefusedException(I18n.t("task.copy.readOnlyMode", I18n.t("readonly.status"), dest.name()));
            }
            if (dest.readOnly()) {
                throw new RefusedException(I18n.t("task.copy.targetReadOnly", dest.name()));
            }
            if (dest.environment().isProtected() && !accepted) {
                throw new RefusedException(I18n.t("task.copy.protected", dest.name(), dest.environment()));
            }
            target = opener.open(dest);
        }
        if (task.kind() == SavedTasks.Kind.EXPORT) {
            Files.createDirectories(task.exportFolder());
        }
        deer.client.app.admin.ProtectedRead.requireHidden(source);
        DatabaseSession s = opener.open(source);
        log.accept(task.kind() == SavedTasks.Kind.EXPORT
                ? I18n.t("task.log.export", task.name(), source.name())
                : I18n.t("task.log.copy", task.name(), source.name()));
        // La destinazione è riservata all'attività: ogni modifica in sospeso è già della copia.
        TransferJobs jobs = new TransferJobs(problem -> false, session -> true);
        boolean ok = false;
        try {
            String summary = SavedTasks.run(task, s, target, jobs, exec, table -> log.accept(I18n.t("task.log.table", table)))
                    .join();
            // Con il commit manuale la copia resta in sospeso: la connessione è dell'attività e si chiude.
            if (target != null && target != s) {
                commit(target);
            }
            commit(s);
            ok = true;
            log.accept(summary);
            return summary;
        } catch (CompletionException e) {
            throw unwrap(e);
        } finally {
            if (!ok) {
                undo(s);
                if (target != null && target != s) {
                    undo(target);
                }
            }
        }
    }

    /** L'attività salvata con quel nome. */
    public SavedTasks.Task saved(String name) throws IOException {
        return savedTasks.all().stream().filter(t -> t.name().equals(name)).findFirst()
                .orElseThrow(() -> new MissingException(I18n.t("task.savedNotFound", name)));
    }

    /**
     * Com'è finito uno script.
     *
     * @param failed quante istruzioni sono fallite, export compreso
     * @param changes che cosa resta delle modifiche, se qualcosa è fallito
     */
    public record ScriptResult(int failed, ScriptChanges.State changes) {
        static final ScriptResult OK = new ScriptResult(0, ScriptChanges.State.NONE);
    }

    /**
     * Esegue uno script, un'istruzione dopo l'altra: con il commit manuale lo
     * conferma se finisce bene e lo annulla al primo errore. La connessione
     * dev'essere di chi esegue lo script, perché anche ciò che ci era in
     * sospeso segue la stessa sorte.
     *
     * @param export se non è {@code null}, il risultato dell'ultima istruzione che restituisce righe va in questo
     *     file, che cambia solo se tutto lo script riesce
     */
    public ScriptResult runScript(ConnectionProfile profile, String script, Path export, Consumer<String> log)
            throws Exception {
        SqlFlavor flavor = flavorOf.apply(profile);
        List<SqlStatement> parsed = new SqlScriptSplitter(flavor).split(script);
        if (script.indexOf('@') >= 0 && ScriptVariables.items(parsed, flavor).stream()
                .anyMatch(item -> item instanceof ScriptVariables.Command command
                        && ScriptVariables.parseSet(command.text()).isPresent())) {
            throw new IOException(I18n.t("task.script.editorSet"));
        }
        List<String> statements = parsed.stream().map(SqlStatement::text).map(String::strip)
                .filter(s -> !s.isEmpty()).toList();
        Optional<String> refusal = WriteGuard.refusal(profile, statements, flavor, accepted);
        if (refusal.isPresent()) {
            throw new RefusedException(refusal.get());
        }
        if (statements.isEmpty()) {
            if (export != null) {
                // Con un «riuscito» il file di un'altra volta passerebbe per quello di adesso.
                throw new IOException(I18n.t("task.script.noRows"));
            }
            log.accept(I18n.t("task.script.empty"));
            return ScriptResult.OK;
        }
        int query = export == null ? statements.size() : lastQuery(statements);
        if (query < 0) {
            throw new IOException(I18n.t("task.script.noRows"));
        }
        if (export != null) {
            // Prima di qualunque scrittura: uno script che non si può esportare non comincia.
            requireRead(statements.get(query), flavor);
            deer.client.app.admin.ProtectedRead.requireHidden(profile);
        }
        for (String statement : statements) {
            requireNoParameters(statement, flavor);
        }
        DatabaseSession s = opener.open(profile);
        if (export != null && s.isAutoCommit()) {
            Optional<String> open = ScriptChanges.openTransaction(statements.subList(0, query), flavor);
            if (open.isPresent()) {
                // L'export legge in una transazione sua, incompatibile con quella dello script.
                throw new RefusedException(I18n.t("task.script.exportInTransaction", profile.name(), open.get()));
            }
        }
        ScriptChanges changes = new ScriptChanges(flavor, s.plugin().transactionalDdl());
        ReplacingWriter writer = null;
        boolean ok = false;
        try {
            if (!runPart(s, statements, 0, query, changes, log)) {
                return new ScriptResult(1, changes.state());
            }
            if (export != null) {
                String at = "[" + (query + 1) + "/" + statements.size() + "] ";
                long rows;
                try {
                    writer = openExport(s, statements.get(query), export);
                    rows = stream(s, statements.get(query), writer);
                    writer.seal();
                } catch (Exception e) {
                    log.accept(at + I18n.t("task.step.error", Fx.message(e)));
                    return new ScriptResult(1, changes.state());
                }
                if (!runPart(s, statements, query + 1, statements.size(), changes, log)) {
                    return new ScriptResult(1, changes.state());
                }
                commitScript(s, changes);
                ok = true;
                writer.complete();
                try {
                    writer.close();
                } catch (IOException e) {
                    log.accept(at + I18n.t("task.step.error", Fx.message(e)));
                    return new ScriptResult(1, changes.state() == ScriptChanges.State.NONE ? ScriptChanges.State.NONE
                            : ScriptChanges.State.MAYBE_SAVED);
                }
                log.accept(I18n.t("task.exported", String.valueOf(rows), export));
            } else {
                commitScript(s, changes);
                ok = true;
            }
            return ScriptResult.OK;
        } finally {
            if (writer != null) {
                // Se non è già chiuso, qualcosa è fallito: il file di prima resta com'era.
                writer.close();
            }
            if (!ok) {
                undo(s);
                if (s.isAutoCommit() && ScriptChanges.openTransaction(statements, flavor).isPresent()) {
                    // La transazione l'ha aperta lo script: il driver, in auto-commit, non la chiude.
                    s.execute("ROLLBACK", exec).exceptionally(e -> null).join();
                }
            }
        }
    }

    private static int lastQuery(List<String> statements) {
        for (int i = statements.size() - 1; i >= 0; i--) {
            if (SqlClassifier.classify(statements.get(i)) == StatementKind.QUERY) {
                return i;
            }
        }
        return -1;
    }

    /** Le istruzioni da {@code from} a {@code to}, escluso; falso se una è fallita, e le altre non partono. */
    private boolean runPart(DatabaseSession s, List<String> statements, int from, int to, ScriptChanges changes,
            Consumer<String> log) throws Exception {
        if (from == to) {
            return true;
        }
        try {
            return new ScriptRunner(s).run(statements.subList(from, to), true, exec, step -> {
                changes.after(step.sql(), step.ok(), s.transactionPending(), !step.ok() && s.leftPartialChanges());
                log.accept(stepLine(step, from + step.index(), statements.size()));
            }).join().failed() == 0;
        } catch (CompletionException e) {
            throw unwrap(e);
        }
    }

    /** La riga del registro per un'istruzione dello script. */
    private static String stepLine(ScriptRunner.Step step, int index, int total) {
        String at = "[" + index + "/" + total + "] ";
        String millis = String.valueOf(step.elapsed().toMillis());
        if (!step.ok()) {
            return at + I18n.t("task.step.error",
                    step.reason() == null ? step.error() : ExplanationTexts.text(step.reason()));
        }
        return at + (step.count() >= 0 ? I18n.t("task.step.okRows", String.valueOf(step.count()), millis)
                : I18n.t("task.step.ok", millis));
    }

    /**
     * Senza auto-commit conferma. Anche dopo le sole letture: la transazione
     * finisce, e il passo dopo ne comincia una nuova.
     */
    private static void commit(DatabaseSession s) throws Exception {
        if (!s.isAutoCommit()) {
            try {
                s.commit().join();
            } catch (CompletionException e) {
                throw unwrap(e);
            }
        }
    }

    /** La conferma alla fine di uno script: se il database la rifiuta, l'errore dice che fine fanno le modifiche. */
    private static void commitScript(DatabaseSession s, ScriptChanges changes) throws CommitFailedException {
        try {
            commit(s);
        } catch (Exception e) {
            // Caduta la connessione non si sa se il server ha confermato prima.
            boolean undone = undo(s) && !(e instanceof DatabaseException d && d.sqlState() != null
                    && d.sqlState().startsWith("08"));
            throw new CommitFailedException(e, undone || changes.state() == ScriptChanges.State.NONE ? changes.state()
                    : ScriptChanges.State.MAYBE_SAVED);
        }
    }

    /**
     * Dopo un errore annulla ciò che è in sospeso, o chiude la transazione
     * fallita anche se era una semplice lettura: alcuni motori rifiutano tutto
     * fino al rollback.
     *
     * @return falso se il rollback non è riuscito
     */
    private static boolean undo(DatabaseSession s) {
        try {
            (s.transactionPending() ? s.rollback() : s.clearFailure()).join();
            return true;
        } catch (CompletionException e) {
            LOG.warn("Rollback su {} non riuscito: {}", s.profile().name(), Fx.message(e));
            return false;
        }
    }

    /**
     * Esporta il risultato di una query in un file, con il formato
     * dall'estensione. Se non riesce, il file di prima resta com'era.
     */
    private long exportQuery(DatabaseSession s, String sql, Path file) throws Exception {
        requireRead(sql, s.plugin().flavor());
        requireNoParameters(sql, s.plugin().flavor());
        deer.client.app.admin.ProtectedRead.requireHidden(s.profile());
        boolean ok = false;
        try (ReplacingWriter writer = openExport(s, sql, file)) {
            long rows = stream(s, sql, writer);
            writer.seal();
            commit(s);
            ok = true;
            writer.complete();
            return rows;
        } finally {
            if (!ok) {
                undo(s);
            }
        }
    }

    private static ReplacingWriter openExport(DatabaseSession s, String sql, Path file) throws IOException {
        ExportFormat format = formatOf(file);
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        ExportOptions base = ExportOptions.defaults().withQuoteIdentifier(s.plugin()::quoteIdentifier)
                .withCaseSensitiveNames(s.plugin().namesDifferByCase())
                .withColumnLiteral(s.plugin()::columnLiteral)
                .withBinaryLiteral(b -> s.plugin().valueLiteral(b, java.sql.Types.VARBINARY))
                .withLongBinaries(s.plugin().longBinaries())
                .withBooleanLiteral(b -> s.plugin().valueLiteral(b, java.sql.Types.BOOLEAN));
        ExportOptions options = ComputedLookup.exclude(base, format, s, null, sql);
        return ReplacingWriter.open(file, part -> Exporters.open(format, part, options));
    }

    /** Scrive tutte le righe della query; il file lo chiude chi l'ha aperto. */
    private long stream(DatabaseSession s, String sql, RowWriter writer) throws Exception {
        AtomicLong rows = new AtomicLong();
        try {
            s.stream(sql, exec.withWholeValues(true), new RowSink() {
                @Override
                public void start(List<ColumnInfo> columns) throws IOException {
                    writer.start(columns);
                }

                @Override
                public void row(List<Object> values) throws IOException {
                    writer.row(values);
                    rows.incrementAndGet();
                }

                @Override
                public void end() throws IOException {
                    writer.end();
                }
            }).join();
        } catch (CompletionException e) {
            throw unwrap(e);
        }
        return rows.get();
    }

    /**
     * Esegue un insieme di regole di qualità sulla sua connessione. Legge
     * soltanto, sulla connessione dei metadati: non tocca le transazioni
     * dell'editor e non ha bisogno di conferme, in nessun ambiente.
     *
     * @throws Exception se la connessione manca o non si apre; una regola che fallisce è nell'esito
     */
    public QualityRun runQuality(QualityRuleSet set, String trigger) throws Exception {
        deer.client.app.admin.ProtectedRead.requireHidden(profile(set.connectionId()));
        DatabaseSession s = opener.open(profile(set.connectionId()));
        return new QualityRunner((sql, max) -> s.metadata().query(sql, max).join(), s.plugin(),
                java.time.Clock.systemDefaultZone(), AutomationTexts.quality()).run(set, trigger);
    }

    /** Come {@link ReadOnlySql#require}, con il motivo nella lingua. */
    private static void requireRead(String sql, SqlFlavor flavor) {
        ReadOnlySql.problem(sql, flavor).ifPresent(p -> {
            throw new IllegalArgumentException(AutomationTexts.refusal(p));
        });
    }

    /** Le attività senza dialogo non possono chiedere i valori dei parametri. */
    private static void requireNoParameters(String sql, SqlFlavor flavor) {
        List<Parameter> parameters = SqlParameters.find(sql, flavor);
        if (!parameters.isEmpty()) {
            Parameter first = parameters.getFirst();
            throw new IllegalArgumentException(I18n.t("task.parameterMissing",
                    sql.substring(first.start(), first.end())));
        }
    }

    /** Il formato dall'estensione del file; CSV se non si riconosce. */
    public static ExportFormat formatOf(Path file) {
        return knownFormat(file).orElse(ExportFormat.CSV);
    }

    private static Optional<ExportFormat> knownFormat(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return Arrays.stream(ExportFormat.values()).filter(f -> name.endsWith("." + f.extension())).findFirst();
    }

    /** Vero se il file ha un'estensione che non è di nessun formato: un CSV lì dentro non si aprirebbe. */
    public static boolean unknownExtension(Path file) {
        Path name = file.getFileName();
        return name != null && name.toString().indexOf('.', 1) > 0 && knownFormat(name).isEmpty();
    }

    /** La destinazione di un export di query, controllata prima di aprire la connessione o toccare il file. */
    static Path queryExportPath(String written) throws IOException {
        Path file;
        try {
            file = Path.of(written);
        } catch (InvalidPathException e) {
            throw new IOException(I18n.t("exec.cmd.badPath", written), e);
        }
        Path name = file.getFileName();
        if (name == null) {
            throw new IOException(I18n.t("exec.cmd.badPath", written));
        }
        if (unknownExtension(file)) {
            throw new IOException(I18n.t("exec.cmd.badFormat", name.toString()));
        }
        return file;
    }

    /** Esegue un passo di un'attività composta; le attese le fa il {@code CompositeRunner}. */
    public void execute(CompositeTask.Step step, Consumer<String> log) throws Exception {
        switch (step.kind()) {
            case SCRIPT -> {
                String script = ScriptFiles.read(Path.of(step.file()));
                List<String> failures = new java.util.ArrayList<>();
                for (ConnectionProfile p : targets(step.connectionId())) {
                    try {
                        log.accept(p.name() + " (" + p.environment() + ")");
                        int failed = runScript(p, script, null, log).failed();
                        if (failed > 0) {
                            throw new IOException(I18n.t("task.statementsFailed", String.valueOf(failed)));
                        }
                    } catch (InterruptedException e) {
                        throw e;
                    } catch (Exception e) {
                        if (!step.connectionId().startsWith(GROUP)) {
                            throw e;
                        }
                        // Su un gruppo le altre connessioni si provano lo stesso.
                        log.accept(p.name() + ": " + Fx.message(e));
                        failures.add(p.name());
                    }
                }
                if (!failures.isEmpty()) {
                    throw new IOException(I18n.t("task.group.failed", String.join(", ", failures)));
                }
            }
            case EXPORT, TRANSFER -> {
                SavedTasks.Task t = saved(step.taskName());
                SavedTasks.Kind wanted = step.kind() == CompositeTask.Kind.EXPORT ? SavedTasks.Kind.EXPORT
                        : SavedTasks.Kind.COPY;
                if (t.kind() != wanted) {
                    throw new IOException(wanted == SavedTasks.Kind.EXPORT ? I18n.t("task.notExport", t.name())
                            : I18n.t("task.notCopy", t.name()));
                }
                runSaved(t, log);
            }
            case QUERY_EXPORT -> {
                for (ConnectionProfile p : targets(step.connectionId())) {
                    String written = step.file();
                    if (step.connectionId().startsWith(GROUP)) {
                        // Un file per connessione: lo stesso si sovrascriverebbe.
                        int dot = written.lastIndexOf('.');
                        String part = "-" + p.name().replaceAll("[^\\p{L}\\p{N}_-]", "_");
                        written = dot > 0 ? written.substring(0, dot) + part + written.substring(dot) : written + part;
                    }
                    long rows = exportQuery(opener.open(p), step.sql(), queryExportPath(written));
                    log.accept(I18n.t("task.exported", String.valueOf(rows), written));
                }
            }
            case SET -> throw new IllegalStateException("SET");
            case REPORT -> {
                Map<String, String> values = new java.util.LinkedHashMap<>();
                for (String line : step.sql().split("\n")) {
                    int at = line.indexOf('=');
                    if (at > 0) {
                        values.put(line.substring(0, at).strip(), line.substring(at + 1));
                    }
                }
                ConnectionProfile p = profile(step.connectionId());
                deer.client.app.admin.ProtectedRead.requireHidden(p);
                long rows = deer.client.app.report.ReportCommand.run(opener.open(p), p, flavorOf.apply(p),
                        Path.of(step.file()), values, Path.of(step.taskName()));
                log.accept(I18n.t("task.exported", String.valueOf(rows), step.taskName()));
            }
            case IMPORT -> importFile(step, log);
            case PROGRAM -> runProgram(step, log);
            case ZIP -> zip(Path.of(step.file()), Path.of(step.taskName()), log);
            case SEND -> {
                if (sender == null) {
                    throw new IOException(I18n.t("send.forbidden"));
                }
                sender.send(step.taskName(), step.sql(), Arrays.stream(step.file().split(";")).map(String::strip)
                        .filter(f -> !f.isEmpty()).map(Path::of).toList(), log);
            }
            case WAIT -> Thread.sleep(step.seconds() * 1000L);
            case SCHEMA_COMPARE -> TaskSteps.compareSchemas(step, opener.open(profile(step.connectionId())),
                    opener.open(profile(step.taskName())), log);
            case DATA_COMPARE -> {
                deer.client.app.admin.ProtectedRead.requireHidden(profile(step.connectionId()), profile(step.taskName()));
                TaskSteps.compareData(step, opener.open(profile(step.connectionId())),
                        opener.open(profile(step.taskName())), log);
            }
            case DOCUMENT -> TaskSteps.document(step, profile(step.connectionId()).name(),
                    opener.open(profile(step.connectionId())), log);
            case HEALTH -> TaskSteps.health(step, profile(step.connectionId()).name(),
                    opener.open(profile(step.connectionId())), log);
            case ANALYZE -> TaskSteps.analyze(step, opener.open(profile(step.connectionId())), log);
        }
    }

    private static final String GROUP = "group:";
    private Function<String, List<String>> groups = name -> List.of();
    private TaskSender sender;

    /** Chi dà le connessioni di un gruppo e chi invia i file. */
    public TaskEngine withExtras(Function<String, List<String>> groupMembers, TaskSender files) {
        this.groups = groupMembers;
        this.sender = files;
        return this;
    }

    /** I membri di un gruppo, letti dal file dei gruppi. */
    public static Function<String, List<String>> groupsIn(Path configDir) {
        return name -> {
            try {
                return new deer.client.connections.ConnectionGroups(configDir).all().stream()
                        .filter(g -> g.name().equals(name)).findFirst().map(g -> g.members()).orElse(List.of());
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };
    }

    private List<ConnectionProfile> targets(String id) throws IOException {
        if (!id.startsWith(GROUP)) {
            return List.of(profile(id));
        }
        List<ConnectionProfile> out = new java.util.ArrayList<>();
        for (String member : groups.apply(id.substring(GROUP.length()))) {
            out.add(profile(member));
        }
        if (out.isEmpty()) {
            throw new MissingException(I18n.t("task.group.empty", id.substring(GROUP.length())));
        }
        return out;
    }

    /** Gli elementi di una ripetizione: {@code values a,b}, {@code files modello}, {@code rows SELECT…}, {@code group nome}. */
    public List<String> items(CompositeTask.Step step) throws Exception {
        String over = step.forEach().strip();
        int space = over.indexOf(' ');
        String kind = space < 0 ? over : over.substring(0, space);
        String rest = space < 0 ? "" : over.substring(space + 1).strip();
        switch (kind) {
            case "values" -> {
                return Arrays.stream(rest.split(",")).map(String::strip).toList();
            }
            case "files" -> {
                Path pattern = Path.of(rest);
                Path folder = pattern.toAbsolutePath().getParent();
                try (var found = Files.newDirectoryStream(folder, pattern.getFileName().toString())) {
                    List<String> out = new java.util.ArrayList<>();
                    found.forEach(f -> out.add(f.toString()));
                    out.sort(null);
                    return out;
                }
            }
            case "rows" -> {
                return firstColumn(step.connectionId(), rest);
            }
            case "group" -> {
                return groups.apply(rest);
            }
            default -> throw new IOException(I18n.t("task.loop.unknown", over));
        }
    }

    /** Il valore di una variabile: il testo, o con una connessione la prima cella della query. */
    public String value(CompositeTask.Step step) throws Exception {
        if (step.connectionId().isEmpty()) {
            return step.sql();
        }
        List<String> column = firstColumn(step.connectionId(), step.sql());
        return column.isEmpty() ? "" : column.getFirst();
    }

    private List<String> firstColumn(String connectionId, String sql) throws Exception {
        ConnectionProfile p = profile(connectionId);
        requireRead(sql, flavorOf.apply(p));
        deer.client.app.admin.ProtectedRead.requireHidden(p);
        List<String> out = new java.util.ArrayList<>();
        stream(opener.open(p), sql, new RowWriter() {
            @Override
            public void start(List<ColumnInfo> columns) {
                // Serve solo la prima colonna.
            }

            @Override
            public void row(List<Object> values) throws IOException {
                if (out.size() >= 10_000) {
                    throw new IOException(I18n.t("task.loop.tooMany"));
                }
                out.add(values.getFirst() == null ? "" : String.valueOf(values.getFirst()));
            }

            @Override
            public void end() {
                // Niente da chiudere.
            }

            @Override
            public void close() {
                // Niente da chiudere.
            }
        });
        return out;
    }

    private void importFile(CompositeTask.Step step, Consumer<String> log) throws Exception {
        ConnectionProfile p = profile(step.connectionId());
        if (deer.client.core.ReadOnlyMode.isOn() || p.readOnly() || p.environment().isProtected() && !accepted) {
            throw new RefusedException(I18n.t("task.copy.protected", p.name(), p.environment()));
        }
        Path file = Path.of(step.file());
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        int dot = step.taskName().lastIndexOf('.');
        var table = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, step.taskName().substring(dot + 1),
                null, dot < 0 ? null : step.taskName().substring(0, dot), null, null, "", false);
        DatabaseSession s = opener.open(p);
        var info = s.metadata().tableInfo(table).join();
        try (var reader = name.endsWith(".xlsx") ? deer.client.transfer.XlsxReader.open(file)
                : name.endsWith(".json") ? deer.client.transfer.JsonRecordReader.open(file)
                : name.endsWith(".xml") ? deer.client.transfer.XmlRecordReader.open(file)
                : deer.client.transfer.CsvReader.open(file, java.nio.charset.StandardCharsets.UTF_8, null)) {
            List<String> header = reader.next();
            if (header == null) {
                throw new IOException(I18n.t("import.empty"));
            }
            var plan = deer.client.transfer.CsvImportPlan.propose(header,
                    info.columns().stream().map(c -> c.name()).toList());
            if (plan.mappedTargets().isEmpty()) {
                throw new IOException(I18n.t("import.noMapping"));
            }
            var rows = plan.convert(reader,
                    info.columns().stream().map(c -> deer.client.app.transfer.ImportCsvDialog.typeOf(c, s.plugin()))
                            .toList(), deer.client.transfer.ImportOptions.proposedFor(reader));
            var inserted = s.insertRows(table, rows.columns(), rows, 500, exec, null).join();
            commit(s);
            log.accept(I18n.t("import.done", inserted.inserted(), table.qualifiedName()));
            if (rows.rejectedRows() > 0) {
                throw new IOException(I18n.t("import.rejected", rows.rejectedRows()));
            }
        } catch (CompletionException e) {
            throw unwrap(e);
        }
    }

    /** Il programma scelto dall'utente, con i suoi argomenti: nessuna shell li interpreta. */
    private static void runProgram(CompositeTask.Step step, Consumer<String> log) throws Exception {
        Path program = Path.of(step.file());
        String name = String.valueOf(program.getFileName()).toLowerCase(Locale.ROOT);
        // Su Windows un .bat passa comunque da cmd, che interpreta gli argomenti.
        if (!program.isAbsolute() || !Files.isRegularFile(program) || name.endsWith(".bat")
                || name.endsWith(".cmd")) {
            throw new IOException(I18n.t("task.program.invalid", step.file()));
        }
        List<String> command = new java.util.ArrayList<>(List.of(program.toString()));
        step.sql().lines().filter(l -> !l.isBlank()).forEach(command::add);
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try (var out = process.inputReader()) {
            process.getOutputStream().close();
            String line;
            int kept = 0;
            while ((line = out.readLine()) != null) {
                if (kept++ < 200) {
                    log.accept(line);
                }
            }
            int exit = process.waitFor();
            if (exit != 0) {
                throw new IOException(I18n.t("task.program.failed", String.valueOf(exit)));
            }
        } finally {
            process.destroy();
        }
    }

    private static void zip(Path folder, Path target, Consumer<String> log) throws IOException {
        Path destination = target.toAbsolutePath().normalize();
        if (!Files.isDirectory(folder)) {
            throw new IOException(I18n.t("send.noFile", folder));
        }
        Path part = destination.resolveSibling(destination.getFileName() + ".part");
        int count = 0;
        try (var files = Files.walk(folder);
                var out = new java.util.zip.ZipOutputStream(Files.newOutputStream(part))) {
            for (Path file : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                Path real = file.toAbsolutePath().normalize();
                if (real.equals(part) || real.equals(destination)) {
                    continue;
                }
                out.putNextEntry(new java.util.zip.ZipEntry(folder.relativize(file).toString().replace('\\', '/')));
                Files.copy(file, out);
                count++;
            }
        }
        Files.move(part, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        log.accept(I18n.t("task.zipped", String.valueOf(count), destination));
    }

    private Function<ConnectionProfile, SqlFlavor> flavorOf = p -> SqlFlavor.STANDARD;

    /** Chi dà il dialetto di una connessione, per dividere gli script prima di aprirla. */
    public TaskEngine withFlavors(Function<ConnectionProfile, SqlFlavor> flavors) {
        this.flavorOf = flavors;
        return this;
    }

    private static Exception unwrap(CompletionException e) {
        Throwable c = e.getCause() == null ? e : e.getCause();
        return c instanceof Exception ex ? ex : new IOException(c);
    }

    /** Le istruzioni dello script sono riuscite, ma non la conferma finale. */
    public static final class CommitFailedException extends Exception {
        private static final long serialVersionUID = 1L;
        private final ScriptChanges.State changes;

        CommitFailedException(Exception cause, ScriptChanges.State changes) {
            super(Fx.message(cause), cause);
            this.changes = changes;
        }

        /** Che cosa resta delle modifiche dello script. */
        public ScriptChanges.State changes() {
            return changes;
        }
    }

    /** Un passo dell'attività fa riferimento a una risorsa che non esiste più. */
    public static final class MissingException extends IOException {
        private static final long serialVersionUID = 1L;

        MissingException(String message) {
            super(message);
        }
    }

    /** Lo script è stato rifiutato dalle protezioni. */
    public static final class RefusedException extends Exception {
        private static final long serialVersionUID = 1L;

        public RefusedException(String message) {
            super(message);
        }
    }
}
