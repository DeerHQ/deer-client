package deer.client.app.tools;

import deer.client.app.I18n;
import deer.client.app.privacy.Masking;
import deer.client.app.transfer.ComputedLookup;
import deer.client.app.transfer.ExportTask;
import deer.client.app.transfer.StreamedExport;
import deer.client.db.DatabaseException;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.TableCopy;
import deer.client.transfer.CsvImportPlan;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * I lavori di trasferimento senza interfaccia, usati dalle finestre e dalle
 * attività salvate: export di più tabelle in una cartella (un file per
 * tabella) e copia di più tabelle verso un altro database. Le tabelle vanno
 * una dopo l'altra; {@link #cancel()} ferma quella in corso e le successive.
 */
public final class TransferJobs {
    private final Predicate<DatabaseException> changes;
    private final Predicate<DatabaseSession> confirmImplicitCommit;
    private final AtomicLong rows = new AtomicLong();
    private final AtomicReference<Runnable> stopCurrent = new AtomicReference<>();
    private final List<Path> written = new CopyOnWriteArrayList<>();
    private volatile boolean cancelled;

    /** Un lavoro che si ferma se una copia cambierebbe un valore. */
    public TransferJobs() {
        this(problem -> false);
    }

    /** @param changes se una copia può cambiare un valore, come in {@link TableCopy#TableCopy(Predicate)} */
    public TransferJobs(Predicate<DatabaseException> changes) {
        this(changes, target -> false);
    }

    /**
     * @param changes se una copia può cambiare un valore
     * @param confirmImplicitCommit se la creazione può confermare le modifiche in sospeso sulla destinazione
     */
    public TransferJobs(Predicate<DatabaseException> changes, Predicate<DatabaseSession> confirmImplicitCommit) {
        this.changes = changes;
        this.confirmImplicitCommit = confirmImplicitCommit;
    }

    /** Righe scritte o copiate finora, in tutte le tabelle. */
    public long rows() {
        return rows.get();
    }

    /** Ferma il lavoro. */
    public void cancel() {
        cancelled = true;
        Runnable stop = stopCurrent.get();
        if (stop != null) {
            stop.run();
        }
    }

    /**
     * Il nome del file di una tabella: lo schema, se c'è, e il nome, con i
     * caratteri che i file system non accettano sostituiti da {@code _}.
     */
    public static String fileName(MetaNode table, ExportFormat format) {
        String base = (table.schema() == null || table.schema().isEmpty() ? "" : table.schema() + ".") + table.name();
        String safe = base.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        // Windows toglie punti e spazi finali e riserva CON, NUL, COM1…: un nome così
        // finirebbe su un dispositivo o su un altro file.
        safe = safe.replaceAll("[. ]+$", "_");
        if (safe.isEmpty() || RESERVED.matcher(safe).matches()) {
            safe = "_" + safe;
        }
        return format.fileName(safe);
    }

    private static final java.util.regex.Pattern RESERVED = java.util.regex.Pattern.compile(
            "(?i)(CON|PRN|AUX|NUL|COM[0-9¹²³]|LPT[0-9¹²³])(\\..*)?");

    /** Il file della tabella nella cartella, con un numero se il nome è già preso da un'altra tabella. */
    static Path uniqueFile(Path folder, String name, java.util.Set<String> used) {
        return uniqueFile(folder, name, used, file -> false);
    }

    /** Come sopra, con un numero anche se {@code taken} dice che il file non si può usare. */
    private static Path uniqueFile(Path folder, String name, java.util.Set<String> used, Predicate<Path> taken) {
        String candidate = name;
        int dot = name.lastIndexOf('.');
        for (int n = 2; !used.add(candidate.toLowerCase(java.util.Locale.ROOT))
                || taken.test(folder.resolve(candidate)); n++) {
            candidate = name.substring(0, dot) + "-" + n + name.substring(dot);
        }
        return folder.resolve(candidate);
    }

    /**
     * I file di un export, uno per tabella e nello stesso ordine.
     *
     * @param files i file con il nome della tabella
     * @param existing quelli di {@code files} che ci sono già, e che l'export sostituirebbe
     * @param free i file da usare per non sostituirne nessuno
     */
    record Targets(List<Path> files, List<Path> existing, List<Path> free) {}

    /** I file di un export nella cartella. Guarda il disco: non sul thread JavaFX. */
    static Targets targets(Path folder, List<MetaNode> tables, ExportFormat format) {
        Predicate<Path> taken = file -> Files.exists(file, LinkOption.NOFOLLOW_LINKS);
        List<Path> files = files(folder, tables, format, file -> false);
        return new Targets(files, files.stream().filter(taken).toList(), files(folder, tables, format, taken));
    }

    private static List<Path> files(Path folder, List<MetaNode> tables, ExportFormat format, Predicate<Path> taken) {
        java.util.Set<String> used = new java.util.HashSet<>();
        // Due tabelle come «a/b» e «a_b» darebbero lo stesso file: la seconda non copre la prima.
        return tables.stream().map(t -> uniqueFile(folder, fileName(t, format), used, taken)).toList();
    }

    /** I file già completi, anche se poi il lavoro si è fermato. */
    public List<Path> written() {
        return List.copyOf(written);
    }

    /**
     * Esporta ogni tabella in un file suo nella cartella. Un file con lo stesso nome si sostituisce senza chiedere,
     * come vuole un'attività salvata che si ripete.
     *
     * @param progress riceve il nome della tabella che comincia
     * @return i file scritti
     */
    public CompletableFuture<List<Path>> exportTables(DatabaseSession session, List<MetaNode> tables,
            ExportFormat format, Path folder, ExportOptions base, ExecutionOptions exec, Consumer<String> progress) {
        return exportTables(session, tables, format, files(folder, tables, format, file -> false), base, exec,
                progress);
    }

    /** Come sopra, con i file già scelti: uno per tabella, nello stesso ordine. */
    CompletableFuture<List<Path>> exportTables(DatabaseSession session, List<MetaNode> tables, ExportFormat format,
            List<Path> files, ExportOptions base, ExecutionOptions exec, Consumer<String> progress) {
        // La policy dell'amministratore vale anche per gli export salvati e pianificati.
        if (AdminGuard.exportForbidden()) {
            return CompletableFuture.failedFuture(new IOException(AdminGuard.exportForbiddenMessage()));
        }
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (int i = 0; i < tables.size(); i++) {
            MetaNode table = tables.get(i);
            Path file = files.get(i);
            chain = chain.thenCompose(before -> {
                if (cancelled) {
                    return CompletableFuture.failedFuture(
                            new DatabaseException(I18n.t("transfer.job.exportCancelled")));
                }
                progress.accept(table.qualifiedName());
                return exportOne(session, table, format, file, base, exec).thenAccept(n -> written.add(file));
            });
        }
        return chain.thenApply(done -> written());
    }

    private CompletableFuture<Long> exportOne(DatabaseSession session, MetaNode table, ExportFormat format, Path file,
            ExportOptions base, ExecutionOptions exec) {
        var plugin = session.plugin();
        ExportOptions options = ExportTask.tableOptions(base, plugin, table, format);
        // Le colonne sensibili della connessione escono mascherate, come nell'export di un risultato.
        StreamedExport export = new StreamedExport(file, part -> Exporters.open(format, part,
                ComputedLookup.exclude(options, format, session, table, null)), columns -> {
            boolean[] mask = Masking.mask(session.profile(), table.qualifiedName(), columns);
            return values -> Masking.masked(mask, values);
        }, rows, false);
        stopCurrent.set(export::cancel);
        if (cancelled) {
            export.cancel();
        }
        return export.run(CompletableFuture.completedFuture(session), plugin.dataQuery(table, "", "", 0), exec)
                .handle((n, e) -> {
                    stopCurrent.set(null);
                    if (e == null) {
                        return n;
                    }
                    Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
                    throw new CompletionException(cause instanceof CancellationException
                            ? new DatabaseException(I18n.t("transfer.job.exportCancelled")) : cause);
                });
    }

    /**
     * L'esito della copia di una tabella.
     *
     * @param source tabella d'origine
     * @param target tabella di destinazione
     * @param created vero se la tabella di destinazione è stata creata
     * @param rows righe copiate
     */
    public record Copied(MetaNode source, MetaNode target, boolean created, long rows) {}

    /**
     * Copia ogni tabella nello schema di destinazione, con lo stesso nome.
     * Le colonne di destinazione scrivibili si abbinano per nome ({@link CsvImportPlan#propose}).
     * Una tabella che manca si crea se {@code create} è vero, altrimenti è un errore.
     *
     * @param progress riceve il nome della tabella che comincia
     */
    public CompletableFuture<List<Copied>> copyTables(DatabaseSession source, DatabaseSession target,
            List<MetaNode> tables, String targetCatalog, String targetSchema, boolean create, int batchSize,
            ExecutionOptions exec, Consumer<String> progress) {
        CompletableFuture<List<Copied>> chain = CompletableFuture.completedFuture(new ArrayList<>());
        for (MetaNode table : tables) {
            MetaNode dest = TableCopy.tableNode(blankToNull(targetCatalog), blankToNull(targetSchema), table.name());
            chain = chain.thenCompose(done -> {
                if (cancelled) {
                    return CompletableFuture.failedFuture(new DatabaseException(I18n.t("transfer.job.copyCancelled")));
                }
                progress.accept(table.qualifiedName());
                return copyOne(source, target, table, dest, create, batchSize, exec).thenApply(c -> {
                    done.add(c);
                    return done;
                });
            });
        }
        return chain.thenApply(List::copyOf);
    }

    private CompletableFuture<Copied> copyOne(DatabaseSession source, DatabaseSession target, MetaNode table,
            MetaNode dest, boolean create, int batchSize, ExecutionOptions exec) {
        try {
            var srcMeta = source.metadata();
            var dstMeta = target.metadata();
            // Alcuni plugin rispondono con un errore per una tabella che non c'è: vale come mancante.
            CompletableFuture<TableInfo> existing = dstMeta.tableInfo(dest).handle((d, e) -> e == null ? d : null);
            return srcMeta.tableInfo(table).thenCombine(existing, (TableInfo s, TableInfo d) ->
                    new TableInfo[] {s, d}).thenCompose(pair -> {
                        TableInfo s = pair[0];
                        TableInfo d = pair[1];
                        List<String> sourceCols = s.columns().stream().map(c -> c.name()).toList();
                        boolean missing = d == null || d.columns().isEmpty();
                        if (missing && !create) {
                            return CompletableFuture.failedFuture(new DatabaseException(
                                    I18n.t("transfer.job.targetMissing", dest.qualifiedName())));
                        }
                        List<String> from;
                        List<String> to;
                        if (missing) {
                            from = sourceCols;
                            to = sourceCols;
                        } else {
                            var plan = planForExistingTable(sourceCols, d);
                            List<String> targetCols = plan.targetColumns();
                            from = new ArrayList<>();
                            to = new ArrayList<>();
                            for (int t = 0; t < targetCols.size(); t++) {
                                if (plan.sourceOf(t) >= 0) {
                                    from.add(sourceCols.get(plan.sourceOf(t)));
                                    to.add(targetCols.get(t));
                                }
                            }
                            if (to.isEmpty()) {
                                return CompletableFuture.failedFuture(new DatabaseException(I18n.t(
                                        "transfer.job.noColumns", table.qualifiedName(), dest.qualifiedName())));
                            }
                        }
                        // Le colonne sensibili non si copiano in un altro database: restano vuote.
                        var sensitive = Masking.sensitiveColumns(source.profile(), table.qualifiedName(), from);
                        if (!sensitive.isEmpty()) {
                            List<String> keptFrom = new ArrayList<>();
                            List<String> keptTo = new ArrayList<>();
                            for (int i = 0; i < from.size(); i++) {
                                if (!sensitive.contains(from.get(i))) {
                                    keptFrom.add(from.get(i));
                                    keptTo.add(to.get(i));
                                }
                            }
                            from = keptFrom;
                            to = keptTo;
                            if (to.isEmpty()) {
                                return CompletableFuture.failedFuture(new DatabaseException(
                                        I18n.t("transfer.job.allMasked", table.qualifiedName())));
                            }
                        }
                        TableCopy copy = new TableCopy(changes, confirmImplicitCommit);
                        stopCurrent.set(copy::cancel);
                        long before = rows.get();
                        var watch = Thread.ofVirtual().start(() -> {
                            while (!Thread.currentThread().isInterrupted()) {
                                rows.set(before + copy.copied());
                                try {
                                    Thread.sleep(200);
                                } catch (InterruptedException e) {
                                    return;
                                }
                            }
                        });
                        return copy.run(source, target, new TableCopy.Mapping(table, dest, from, to),
                                missing ? s : null, batchSize, exec).whenComplete((n, e) -> {
                                    watch.interrupt();
                                    stopCurrent.set(null);
                                    if (n != null) {
                                        rows.set(before + n);
                                    }
                                }).thenApply(n -> new Copied(table, dest, missing, n));
                    });
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(new CompletionException(e));
        }
    }

    static CsvImportPlan planForExistingTable(List<String> sourceColumns, TableInfo target) {
        List<String> writableColumns = target.columns().stream().filter(c -> !c.generated())
                .map(c -> c.name()).toList();
        return CsvImportPlan.propose(sourceColumns, writableColumns);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
