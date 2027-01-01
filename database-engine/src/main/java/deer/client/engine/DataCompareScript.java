package deer.client.engine;

import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.LongBinaries;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import deer.client.engine.DataCompare.Difference;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.IntStream;

/**
 * Lo script che rende la parte destra di un {@link DataCompare} uguale alla
 * sinistra: {@code DELETE} delle righe solo a destra, {@code UPDATE} delle
 * colonne diverse, {@code INSERT} delle righe solo a sinistra, in
 * quest'ordine (così una chiave unica tolta e rimessa non dà errore). I
 * valori si scrivono con {@link DatabasePlugin#shownLiteral} del plugin di
 * destra, le stringhe con il suo {@link DatabasePlugin#stringLiteral}. Lo
 * script copre solo le differenze tenute dal confronto: se erano di più lo
 * dice in testa, come dice le colonne non confrontate. Non si esegue da solo.
 *
 * <p>Una colonna calcolata dal database non si scrive mai: l'istruzione
 * fallirebbe, e dopo i {@code DELETE} già eseguiti. Per saperlo serve
 * la struttura della tabella.
 */
public final class DataCompareScript {
    private DataCompareScript() {}

    /** Come {@link #statements(DataCompare.Result, DatabasePlugin, TableInfo)}, per una tabella senza struttura. */
    public static List<String> statements(DataCompare.Result result, DatabasePlugin target, MetaNode table) {
        return statements(result, target, withoutColumns(table));
    }

    /**
     * Le istruzioni, ciascuna senza punto e virgola finale.
     *
     * @param result l'esito del confronto
     * @param target il plugin della parte destra
     * @param info la tabella della parte destra, letta con {@link DatabasePlugin#comparableTables}
     */
    public static List<String> statements(DataCompare.Result result, DatabasePlugin target, TableInfo info) {
        return statements(result, target, info, LongBinaries.Statement::sql);
    }

    /** Le istruzioni nella forma di uno script da salvare; le {@code DELETE} vengono per prime. */
    static List<String> scriptStatements(DataCompare.Result result, DatabasePlugin target, TableInfo info) {
        return statements(result, target, info, LongBinaries.Statement::script);
    }

    /** @param form come si completa un'istruzione, dati i suoi binari */
    private static List<String> statements(DataCompare.Result result, DatabasePlugin target, TableInfo info,
            BiFunction<LongBinaries.Statement, String, String> form) {
        // Con colonne ambigue una riga uguale può non esserlo, e un valore andare nella colonna sbagliata.
        if (!result.ambiguousColumns().isEmpty()) {
            return List.of();
        }
        List<String> deletes = new ArrayList<>();
        List<String> updates = new ArrayList<>();
        List<String> inserts = new ArrayList<>();
        String name = target.qualified(info.table());
        List<String> cols = result.rightColumns();
        // Con tipi dinamici il metadato JDBC può descrivere solo la prima riga del risultato.
        List<Integer> types = target.columnTypesBind() ? result.rightTypes()
                : Collections.nCopies(cols.size(), Types.OTHER);
        List<ColumnDef> columns = cols.stream().map(c -> info.column(c).orElse(null)).toList();
        Set<Integer> computed = computed(result, info);
        List<Integer> written = IntStream.range(0, cols.size()).filter(i -> !computed.contains(i)).boxed().toList();
        String insert = "INSERT INTO " + name + " (" + String.join(", ", written.stream()
                .map(i -> target.quoteIdentifier(cols.get(i))).toList()) + ")" + target.explicitValuesClause(
                        written.stream().flatMap(i -> info.column(cols.get(i)).stream()).toList()) + " VALUES (";
        for (Difference d : fitted(result, target, columns)) {
            LongBinaries.Statement binaries = new LongBinaries.Statement(target.longBinaries(),
                    b -> target.valueLiteral(b, Types.VARBINARY));
            switch (d.kind()) {
                case ONLY_RIGHT -> deletes.add(form.apply(binaries,
                        "DELETE FROM " + name + " WHERE " + where(result, d.right(), types, target)));
                case DIFFERENT -> {
                    List<String> set = new ArrayList<>();
                    for (int i : d.changed()) {
                        if (computed.contains(i)) {
                            continue;
                        }
                        set.add(target.quoteIdentifier(cols.get(i)) + " = "
                                + literal(d.left().get(i), types.get(i), columns.get(i), target, binaries));
                    }
                    if (!set.isEmpty()) {
                        updates.add(form.apply(binaries, "UPDATE " + name + " SET " + String.join(", ", set)
                                + " WHERE " + where(result, d.right(), types, target)));
                    }
                }
                case ONLY_LEFT -> {
                    List<String> values = new ArrayList<>();
                    for (int i : written) {
                        values.add(literal(d.left().get(i), types.get(i), columns.get(i), target, binaries));
                    }
                    inserts.add(form.apply(binaries, insert + String.join(", ", values) + ")"));
                }
            }
        }
        List<String> out = new ArrayList<>(deletes);
        out.addAll(updates);
        out.addAll(inserts);
        return out;
    }

    /**
     * Le differenze con date e ore nella forma delle colonne di destra: uno scostamento dal fuso in una colonna che
     * non lo tiene sarebbe un errore, o un'altra ora.
     */
    private static List<Difference> fitted(DataCompare.Result result, DatabasePlugin target, List<ColumnDef> columns) {
        return result.differences().stream().map(d -> new Difference(d.kind(), d.key(),
                fitted(d.left(), columns, target), fitted(d.right(), columns, target), d.changed())).toList();
    }

    private static List<Object> fitted(List<Object> row, List<ColumnDef> columns, DatabasePlugin target) {
        if (row == null) {
            return null;
        }
        List<Object> out = new ArrayList<>(row);
        for (int i = 0; i < columns.size(); i++) {
            if (out.get(i) instanceof Temporal t && columns.get(i) != null) {
                out.set(i, ServerTemporal.fit(t, columns.get(i)));
            } else if (finer(out.get(i), columns.get(i), target)) {
                out.set(i, ServerTemporal.fitted((String) out.get(i), columns.get(i),
                        ServerTemporal.digits(columns.get(i), target)));
            }
        }
        return out;
    }

    /** Vero per il testo di un'ora o di un istante oltre i nanosecondi, in una colonna che non è di testo. */
    private static boolean finer(Object v, ColumnDef column, DatabasePlugin target) {
        return column != null && v instanceof String s && !target.storesTemporalAsText()
                && !DataEditor.isText(column.jdbcType()) && ServerTemporal.beyondNanos(s)
                && (ServerTemporal.isTemporal(column.jdbcType()) || ServerTemporal.zoned(column.typeName()));
    }

    /** Quanti valori lo script scrive con meno decimali: il server li arrotonderebbe, anche al giorno dopo. */
    private static int cut(DataCompare.Result result, DatabasePlugin target, TableInfo info) {
        Set<Integer> computed = computed(result, info);
        int n = 0;
        for (Difference d : result.differences()) {
            for (int i = 0; d.left() != null && i < result.rightColumns().size(); i++) {
                ColumnDef column = info.column(result.rightColumns().get(i)).orElse(null);
                if (!computed.contains(i) && (d.kind() == DataCompare.Kind.ONLY_LEFT || d.changed().contains(i))
                        && finer(d.left().get(i), column, target)
                        && !ServerTemporal.truncated((String) d.left().get(i), ServerTemporal.digits(column, target))
                                .equals(d.left().get(i))) {
                    n++;
                }
            }
        }
        return n;
    }

    /** Le colonne del confronto che il database calcola da sé, per posizione. */
    private static Set<Integer> computed(DataCompare.Result result, TableInfo info) {
        Set<Integer> out = new LinkedHashSet<>();
        for (int i = 0; i < result.rightColumns().size(); i++) {
            if (info.column(result.rightColumns().get(i)).filter(ColumnDef::generated).isPresent()) {
                out.add(i);
            }
        }
        return out;
    }

    /** I nomi delle colonne confrontate che lo script non scrive, perché le calcola il database. */
    public static List<String> computedColumns(DataCompare.Result result, TableInfo info) {
        return computed(result, info).stream().map(result.rightColumns()::get).toList();
    }

    /** Quante righe differiscono solo in colonne calcolate: nessuna istruzione le può rendere uguali. */
    public static int onlyComputed(DataCompare.Result result, TableInfo info) {
        Set<Integer> computed = computed(result, info);
        return (int) result.differences().stream().filter(d -> d.kind() == DataCompare.Kind.DIFFERENT
                && computed.containsAll(d.changed())).count();
    }

    private static TableInfo withoutColumns(MetaNode table) {
        return new TableInfo(table, List.of(), List.of(), List.of(), List.of(), "");
    }

    /** Come {@link #script(DataCompare.Result, DatabasePlugin, TableInfo)}, per una tabella senza struttura. */
    public static String script(DataCompare.Result result, DatabasePlugin target, MetaNode table) {
        return script(result, target, withoutColumns(table));
    }

    /** Lo script intero, con un'intestazione di commento e un punto e virgola dopo ogni istruzione. */
    public static String script(DataCompare.Result result, DatabasePlugin target, TableInfo info) {
        int stuck = onlyComputed(result, info);
        StringBuilder sb = new StringBuilder(SqlComment.of(ScriptNote.DATA_SYNC, target.displayName(),
                info.table().qualifiedName(), result.onlyRight(), result.different() - stuck, result.onlyLeft()))
                .append('\n');
        List<String> computed = computedColumns(result, info);
        if (!computed.isEmpty()) {
            sb.append(SqlComment.of(ScriptNote.COMPUTED, computed.size(), String.join(", ", computed))).append('\n');
        }
        if (stuck > 0) {
            sb.append(SqlComment.of(ScriptNote.COMPUTED_ONLY, stuck)).append('\n');
        }
        int cut = cut(result, target, info);
        if (cut > 0) {
            sb.append(SqlComment.of(ScriptNote.DECIMALS_CUT, cut)).append('\n');
        }
        if (!result.leftOnlyColumns().isEmpty()) {
            sb.append(SqlComment.of(ScriptNote.NOT_COMPARED_LEFT, result.leftOnlyColumns().size(),
                    String.join(", ", result.leftOnlyColumns()))).append('\n');
        }
        if (!result.rightOnlyColumns().isEmpty()) {
            sb.append(SqlComment.of(ScriptNote.NOT_COMPARED_RIGHT, result.rightOnlyColumns().size(),
                    String.join(", ", result.rightOnlyColumns()))).append('\n');
        }
        if (!result.ambiguousColumns().isEmpty()) {
            return sb.append(SqlComment.of(ScriptNote.AMBIGUOUS_COLUMNS,
                    String.join(", ", result.ambiguousColumns()))).append('\n').toString();
        }
        if (result.keyOnly()) {
            sb.append(SqlComment.of(ScriptNote.KEY_ONLY)).append('\n');
        }
        if (result.truncated()) {
            sb.append(SqlComment.of(ScriptNote.PARTIAL, result.differences().size())).append('\n');
        }
        if (result.same()) {
            ScriptNote same = result.skippedColumns() ? ScriptNote.SAME_COMPARED : ScriptNote.SAME_DATA;
            return sb.append(SqlComment.of(same)).append('\n').toString();
        }
        for (String st : statements(result, target, info, LongBinaries.Statement::script)) {
            sb.append(st).append('\n');
        }
        return sb.toString();
    }

    private static String literal(Object value, int jdbcType, ColumnDef column, DatabasePlugin target,
            LongBinaries.Statement binaries) {
        // Il tipo JDBC BIT può indicare sia un booleano sia una stringa di bit.
        boolean logical = jdbcType == Types.BOOLEAN || jdbcType == Types.BIT && column != null
                && ("bool".equalsIgnoreCase(column.typeName()) || "boolean".equalsIgnoreCase(column.typeName()));
        if (logical && value instanceof Number && !target.typesValues() && !target.booleanIsInteger()) {
            BigDecimal number = DataCompare.number(value);
            if (number != null && (number.signum() == 0 || number.compareTo(BigDecimal.ONE) == 0)) {
                value = number.signum() != 0;
            }
        }
        return value instanceof byte[] b && target.longBinaries().tooLong(b) ? binaries.literal(b)
                : target.shownLiteral(value, jdbcType);
    }

    private static String where(DataCompare.Result result, List<Object> row, List<Integer> types,
            DatabasePlugin target) {
        List<String> parts = new ArrayList<>();
        for (int k : result.keyColumns()) {
            Object v = row.get(k);
            String col = target.quoteIdentifier(result.rightColumns().get(k));
            parts.add(v == null ? col + " IS NULL" : col + " = " + target.shownLiteral(v, types.get(k)));
        }
        return String.join(" AND ", parts);
    }
}
