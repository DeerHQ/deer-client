package deer.client.db;

import deer.client.core.Explanation;
import java.util.List;

/**
 * Le parti di una tabella che un motore non sa rappresentare ({@link DatabasePlugin#unsupportedIn}) o rifiuta
 * ({@link DatabasePlugin#rejectedIn}). Il primo
 * valore è sempre il nome della tabella: la stessa frase sta nel commento dello script e nella domanda prima
 * di eseguirlo.
 */
public enum TableLimit implements Explanation.Code {
    PRIMARY_KEY("«{0}» resta senza la chiave primaria ({1}): il motore accetta righe con gli stessi valori."),
    FOREIGN_KEY("«{0}» resta senza la chiave esterna «{1}» ({2}) verso «{3}»: il motore accetta valori che lì "
            + "non ci sono."),
    UNIQUE("«{0}» resta senza il vincolo di unicità «{1}» ({2}): il motore accetta doppioni."),
    INDEX("«{0}» resta senza l'indice «{1}» ({2})."),
    DEFAULT("«{0}» resta senza il valore predefinito di «{1}»: {2}"),
    FOREIGN_KEY_RULE("«{0}»: il motore non accetta {1} nella chiave esterna «{2}» verso «{3}».");

    private final String italian;

    TableLimit(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "limit";
    }

    /** La chiave primaria. */
    public static Explanation primaryKey(MetaNode table, List<String> columns) {
        return Explanation.of(PRIMARY_KEY, table.name(), String.join(", ", columns));
    }

    /** Una chiave esterna; senza nome si nomina la tabella a cui punta. */
    public static Explanation foreignKey(MetaNode table, ForeignKeyDef fk) {
        return Explanation.of(FOREIGN_KEY, table.name(), fk.name().isEmpty() ? fk.refTable() : fk.name(),
                String.join(", ", fk.columns()), fk.refTable());
    }

    /** L'azione di una chiave esterna, per esempio {@code ON DELETE CASCADE}. */
    public static Explanation foreignKeyRule(MetaNode table, ForeignKeyDef fk, String rule) {
        return Explanation.of(FOREIGN_KEY_RULE, table.name(), rule, fk.name().isEmpty() ? fk.refTable() : fk.name(),
                fk.refTable());
    }

    /** Un indice, anche unico. */
    public static Explanation index(MetaNode table, IndexDef index) {
        return Explanation.of(index.unique() ? UNIQUE : INDEX, table.name(), index.name(),
                String.join(", ", index.columns()));
    }

    /** Il valore predefinito di una colonna. */
    public static Explanation defaultValue(MetaNode table, ColumnDef column) {
        return Explanation.of(DEFAULT, table.name(), column.name(), column.defaultValue().strip());
    }
}
