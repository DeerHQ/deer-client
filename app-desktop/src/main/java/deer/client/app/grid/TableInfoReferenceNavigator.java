package deer.client.app.grid;

import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;

/**
 * Un {@link ReferenceNavigator} costruito dal catalogo: i riferimenti in
 * uscita sono le chiavi esterne della tabella, quelli in entrata le chiavi
 * esterne delle tabelle dello schema che puntano a lei (compresa lei stessa,
 * per i riferimenti ricorsivi). Quando l'utente sceglie un riferimento,
 * {@link #open} costruisce la condizione {@code WHERE} sulla tabella d'arrivo
 * e la passa a chi apre davvero le righe.
 */
public final class TableInfoReferenceNavigator implements ReferenceNavigator {
    private final TableInfo table;
    private final List<TableInfo> schemaTables;
    private final UnaryOperator<String> quoter;
    private final SqlLiterals.Dialect dialect;
    private final BiConsumer<Reference, String> onOpen;
    private final List<Reference> outgoing;
    private final List<Reference> incoming;

    /**
     * @param table la tabella delle righe mostrate
     * @param schemaTables le tabelle dello schema, per i riferimenti in entrata e i tipi delle colonne d'arrivo
     * @param quoter quota un identificatore
     * @param onOpen riceve il riferimento scelto e la condizione {@code WHERE} sulla tabella d'arrivo
     */
    public TableInfoReferenceNavigator(TableInfo table, List<TableInfo> schemaTables, UnaryOperator<String> quoter,
            BiConsumer<Reference, String> onOpen) {
        this(table, schemaTables, quoter, SqlLiterals.Dialect.STANDARD, onOpen);
    }

    /**
     * Come l'altro costruttore, con i valori della condizione scritti
     * come vuole il motore ({@link SqlLiterals.Dialect#of}).
     */
    public TableInfoReferenceNavigator(TableInfo table, List<TableInfo> schemaTables, UnaryOperator<String> quoter,
            SqlLiterals.Dialect dialect, BiConsumer<Reference, String> onOpen) {
        this.dialect = dialect;
        this.table = table;
        this.schemaTables = List.copyOf(schemaTables);
        this.quoter = quoter;
        this.onOpen = onOpen;
        this.outgoing = buildOutgoing(table);
        this.incoming = buildIncoming(table, this.schemaTables);
    }

    private static List<Reference> buildOutgoing(TableInfo table) {
        List<Reference> out = new ArrayList<>();
        for (ForeignKeyDef fk : table.foreignKeys()) {
            if (fk.columns().size() == fk.refColumns().size() && !fk.columns().isEmpty()) {
                out.add(new Reference(fk.name(), Reference.Direction.OUTGOING, fk.columns(), fk.refSchema(),
                        fk.refTable(), fk.refColumns()));
            }
        }
        return Collections.unmodifiableList(out);
    }

    private static List<Reference> buildIncoming(TableInfo table, List<TableInfo> tables) {
        List<Reference> out = new ArrayList<>();
        for (TableInfo other : tables) {
            for (ForeignKeyDef fk : other.foreignKeys()) {
                boolean sameTable = fk.refTable() != null && fk.refTable().equalsIgnoreCase(table.table().name());
                if (sameTable && fk.target(other.table()).samePlace(table.table())
                        && fk.columns().size() == fk.refColumns().size()
                        && !fk.columns().isEmpty()) {
                    out.add(new Reference(fk.name(), Reference.Direction.INCOMING, fk.refColumns(),
                            other.table().schema(), other.table().name(), fk.columns()));
                }
            }
        }
        return Collections.unmodifiableList(out);
    }

    /** La tabella delle righe mostrate. */
    public TableInfo table() {
        return table;
    }

    @Override
    public List<Reference> outgoing() {
        return outgoing;
    }

    @Override
    public List<Reference> incoming() {
        return incoming;
    }

    @Override
    public void open(Reference reference, List<Object> values) {
        onOpen.accept(reference, where(reference, values));
    }

    /**
     * La condizione sulla tabella d'arrivo: ogni colonna d'arrivo uguale al
     * valore corrispondente della riga. Se un valore è {@code NULL}, la
     * condizione è sempre falsa perché la chiave non collega alcuna riga.
     *
     * @throws IllegalArgumentException se i valori non sono quanti le colonne o non si scrivono come letterale
     */
    public String where(Reference reference, List<Object> values) {
        if (values.size() != reference.targetColumns().size()) {
            throw new IllegalArgumentException("servono " + reference.targetColumns().size() + " valori");
        }
        if (values.stream().anyMatch(v -> v == null)) {
            return "1 = 0";
        }
        Optional<TableInfo> target = find(reference.targetSchema(), reference.targetTable());
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            String column = reference.targetColumns().get(i);
            int type = target.flatMap(t -> column(t, column)).map(ColumnDef::jdbcType).orElse(Types.OTHER);
            parts.add(new CellFilter(column, i, type, CellFilter.Operator.EQUAL,
                    Collections.singletonList(values.get(i))).toSql(quoter, dialect));
        }
        return String.join(" AND ", parts);
    }

    private Optional<TableInfo> find(String schema, String name) {
        List<TableInfo> all = new ArrayList<>(schemaTables);
        all.add(table);
        return all.stream().filter(t -> t.table().name().equalsIgnoreCase(name)
                && (schema == null || schema.isEmpty() || t.table().schema() == null
                        || t.table().schema().equalsIgnoreCase(schema))).findFirst();
    }

    private static Optional<ColumnDef> column(TableInfo t, String name) {
        Optional<ColumnDef> exact = t.column(name);
        return exact.isPresent() ? exact
                : t.columns().stream().filter(c -> c.name().equalsIgnoreCase(name)).findFirst();
    }
}
