package deer.client.analysis.anonymize;

import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.TableCopy;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Scrive il sottoinsieme nella destinazione con le colonne sensibili
 * mascherate. Usa il motore di copia tra database: il {@code CREATE TABLE}
 * nel dialetto di destinazione di {@link TableCopy} per le tabelle che
 * mancano, {@link DatabaseSession#insertBatch} per le righe, con i controlli
 * della sessione di destinazione (sola lettura, conferme negli ambienti
 * protetti). Le tabelle si scrivono con le tabelle puntate prima.
 *
 * <p>Il lavoro si fa in due tempi: {@link #prepare} guarda la destinazione e
 * dice che cosa verrà creato e scritto (da mostrare all'utente), e
 * {@link #write} scrive, solo dopo la conferma.
 */
public final class AnonymizedCopy {
    private static final int BATCH = 500;

    /**
     * Una tabella da scrivere.
     *
     * @param source la tabella d'origine
     * @param target la tabella di destinazione
     * @param create il {@code CREATE TABLE} se manca, vuoto se c'è già
     * @param columns le colonne d'origine che si scrivono
     * @param targetColumns le stesse colonne, con il nome nella destinazione
     * @param skipped le colonne d'origine che la tabella di destinazione non ha
     * @param rows le righe
     */
    public record Step(TableId source, MetaNode target, String create, List<String> columns,
            List<String> targetColumns, List<String> skipped, int rows) {}

    /**
     * Il resoconto di una tabella scritta.
     *
     * @param step che cosa si doveva scrivere
     * @param written le righe scritte
     */
    public record TableReport(Step step, long written) {}

    /** Le scelte di mascheramento sulle colonne che entrano nella copia. */
    public record ColumnDecisions(List<MaskPlan.Decision> masked, List<MaskPlan.Decision> clear) {}

    /**
     * Il resoconto della copia.
     *
     * @param tables le tabelle, nell'ordine di scrittura
     * @param masked le colonne mascherate
     * @param clear le colonne sensibili copiate in chiaro per scelta esplicita
     * @param openTransaction vero se la destinazione aspetta un commit (connessione senza auto-commit)
     */
    public record Report(List<TableReport> tables, List<MaskPlan.Decision> masked, List<MaskPlan.Decision> clear,
            boolean openTransaction) {
        /** Le righe scritte in tutto. */
        public long total() {
            return tables.stream().mapToLong(TableReport::written).sum();
        }
    }

    private final Subset subset;
    private final MaskPlan masks;
    private final AtomicLong written = new AtomicLong();
    private volatile boolean cancelled;
    private volatile DatabaseSession target;

    /**
     * @param subset le righe lette
     * @param masks le decisioni sulle colonne
     */
    public AnonymizedCopy(Subset subset, MaskPlan masks) {
        this.subset = subset;
        this.masks = masks;
    }

    /** Le righe scritte fin qui. */
    public long written() {
        return written.get();
    }

    /** Ferma la scrittura: la tabella in corso si annulla. */
    public void cancel() {
        cancelled = true;
        DatabaseSession t = target;
        if (t != null) {
            t.cancel();
        }
    }

    /**
     * Guarda la destinazione: quali tabelle ci sono già e con quali colonne.
     * Non scrive nulla. Si chiama fuori dal thread dell'interfaccia.
     *
     * @param target la sessione di destinazione
     * @param catalog il catalogo di destinazione, o {@code null}
     * @param schema lo schema di destinazione, o {@code null}
     */
    public List<Step> prepare(DatabaseSession target, String catalog, String schema) throws DatabaseException {
        List<Step> out = new ArrayList<>();
        for (var e : subset.rows().entrySet()) {
            TableId t = e.getKey();
            TableInfo info = subset.plan().tables().get(t);
            MetaNode node = TableCopy.tableNode(catalog, schema, t.name());
            TableInfo existing = existing(target, node);
            List<String> all = info.columns().stream().map(ColumnDef::name).toList();
            if (existing == null) {
                out.add(new Step(t, node, TableCopy.createTableSql(info, node, target.plugin()), all, all, List.of(),
                        e.getValue().size()));
                continue;
            }
            List<String> cols = new ArrayList<>();
            List<String> targetCols = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            for (String c : all) {
                var match = existing.columns().stream().filter(x -> x.name().equalsIgnoreCase(c)).findFirst();
                if (match.isEmpty()) {
                    skipped.add(c);
                } else if (!match.get().generated()) {
                    cols.add(c);
                    targetCols.add(match.get().name());
                }
            }
            out.add(new Step(t, existing.table(), "", cols, targetCols, skipped, e.getValue().size()));
        }
        return out;
    }

    /** Le decisioni sulle colonne da scrivere, per la conferma e il resoconto della copia. */
    public ColumnDecisions columnDecisions(List<Step> steps) {
        Set<MaskPlan.ColumnId> columns = steps.stream().filter(s -> s.rows() > 0)
                .flatMap(s -> s.columns().stream().map(c -> new MaskPlan.ColumnId(s.source(), c)))
                .collect(Collectors.toSet());
        return new ColumnDecisions(masks.masked().stream().filter(d -> columns.contains(d.column())).toList(),
                masks.explicitClear().stream().filter(d -> columns.contains(d.column())).toList());
    }

    /** La tabella di destinazione se c'è, con le sue colonne; {@code null} se manca. */
    private static TableInfo existing(DatabaseSession target, MetaNode node) {
        try {
            TableInfo info = target.metadata().tableInfo(node).join();
            return info == null || info.columns().isEmpty() ? null : info;
        } catch (DatabaseException | CompletionException e) {
            return null;
        }
    }

    /**
     * Scrive, tabella per tabella, con i valori sensibili mascherati. Blocca
     * fino alla fine: si chiama fuori dal thread dell'interfaccia.
     *
     * @param target la sessione di destinazione
     * @param steps che cosa scrivere, da {@link #prepare}
     * @param anonymizer il mascheratore, con il segreto di questa esecuzione
     * @param options le conferme della destinazione
     */
    public Report write(DatabaseSession target, List<Step> steps, Anonymizer anonymizer, ExecutionOptions options)
            throws DatabaseException {
        return write(target, steps, anonymizer, options, problem -> false);
    }

    /**
     * Come sopra.
     *
     * @param changes se troncare i decimali di secondo che la destinazione non tiene, come in
     *     {@link TableCopy#onlyDecimals}
     */
    public Report write(DatabaseSession target, List<Step> steps, Anonymizer anonymizer, ExecutionOptions options,
            Predicate<DatabaseException> changes) throws DatabaseException {
        this.target = target;
        registerOriginals(anonymizer, steps);
        List<TableReport> out = new ArrayList<>();
        for (Step step : steps) {
            if (cancelled) {
                throw new ExplainedDatabaseException(Explanation.of(AnonymizeProblem.COPY_CANCELLED));
            }
            if (!step.create().isEmpty()) {
                join(target.execute(step.create(), options));
            }
            if (step.columns().isEmpty() || step.rows() == 0) {
                out.add(new TableReport(step, 0));
                continue;
            }
            long n = join(target.insertCopiedBatch(step.target(), step.targetColumns(), rows(step, anonymizer), BATCH,
                    options, TableCopy.onlyDecimals(changes)));
            out.add(new TableReport(step, n));
        }
        ColumnDecisions decisions = columnDecisions(out.stream().filter(t -> t.written() > 0)
                .map(TableReport::step).toList());
        return new Report(out, decisions.masked(), decisions.clear(), target.transactionPending());
    }

    /** I valori d'origine delle colonne mascherate: nessun valore finto sarà uno di loro. */
    private void registerOriginals(Anonymizer anonymizer, List<Step> steps) {
        Set<MaskPlan.ColumnId> writtenColumns = steps.stream().filter(s -> s.rows() > 0)
                .flatMap(s -> s.columns().stream().map(c -> new MaskPlan.ColumnId(s.source(), c)))
                .collect(Collectors.toSet());
        for (MaskPlan.Decision d : masks.masked()) {
            TableInfo info = subset.plan().tables().get(d.column().table());
            int i = indexOf(info, d.column().column());
            int emailLimit = d.strategy() == MaskStrategy.EMAIL && writtenColumns.contains(d.column())
                    ? masks.textLimit(d.column()) : 0;
            List<Object> values = new ArrayList<>();
            for (List<Object> row : subset.rows(d.column().table())) {
                values.add(row.get(i));
                if (emailLimit > 0) {
                    anonymizer.limitEmail(subset.maskInput(row, i), emailLimit);
                }
            }
            for (MaskStrategy s : EnumSet.of(d.strategy(), MaskStrategy.TEXT, MaskStrategy.NUMBER)) {
                anonymizer.avoid(s, values);
            }
        }
    }

    /** Le righe di un passo, mascherate una alla volta mentre si scrivono. */
    private Iterator<List<Object>> rows(Step step, Anonymizer anonymizer) {
        TableInfo info = subset.plan().tables().get(step.source());
        int n = step.columns().size();
        int[] idx = new int[n];
        MaskStrategy[] strategy = new MaskStrategy[n];
        int[] maxLength = new int[n];
        for (int i = 0; i < n; i++) {
            idx[i] = indexOf(info, step.columns().get(i));
            MaskPlan.Decision d = masks.decision(step.source(), step.columns().get(i));
            strategy[i] = d == null ? MaskStrategy.CLEAR : d.strategy();
            maxLength[i] = d == null ? 0 : masks.textLimit(d.column());
        }
        Iterator<List<Object>> source = subset.rows(step.source()).iterator();
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                if (cancelled) {
                    throw new CompletionException(
                            new ExplainedDatabaseException(Explanation.of(AnonymizeProblem.COPY_CANCELLED)));
                }
                return source.hasNext();
            }

            @Override
            public List<Object> next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                List<Object> in = source.next();
                List<Object> row = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    Object value = strategy[i] == MaskStrategy.CLEAR ? in.get(idx[i]) : subset.maskInput(in, idx[i]);
                    row.add(anonymizer.mask(strategy[i], value, maxLength[i]));
                }
                written.incrementAndGet();
                return row;
            }
        };
    }

    private static int indexOf(TableInfo info, String column) {
        for (int i = 0; i < info.columns().size(); i++) {
            if (info.columns().get(i).name().equalsIgnoreCase(column)) {
                return i;
            }
        }
        throw new IllegalArgumentException("Colonna sconosciuta: " + column);
    }

    private static <T> T join(CompletableFuture<T> f) throws DatabaseException {
        try {
            return f.join();
        } catch (CompletionException e) {
            Throwable c = e.getCause() == null ? e : e.getCause();
            if (c instanceof DatabaseException d) {
                throw d;
            }
            throw new DatabaseException(c.getMessage(), c);
        }
    }

    /** Le righe per tabella del sottoinsieme, per l'anteprima. */
    public static Map<TableId, Integer> counts(Subset subset) {
        Map<TableId, Integer> out = new java.util.LinkedHashMap<>();
        subset.rows().forEach((t, r) -> out.put(t, r.size()));
        return out;
    }
}
