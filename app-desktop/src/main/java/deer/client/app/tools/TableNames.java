package deer.client.app.tools;

import deer.client.db.MetaNode;
import java.util.List;
import java.util.Objects;
import javafx.scene.control.ComboBox;
import javafx.util.StringConverter;

/**
 * I nomi delle tabelle in un elenco da cui se ne sceglie una. Il catalogo si dice solo se nell'elenco ce n'è più di
 * uno: in MySQL lo stesso nome può esserci in ogni database, e le voci sarebbero uguali.
 */
final class TableNames {
    private TableNames() {}

    /** Il nome di una tabella dell'elenco; vuoto senza tabella. */
    static String label(List<MetaNode> tables, MetaNode table) {
        if (table == null) {
            return "";
        }
        String catalog = table.catalog();
        boolean many = catalog != null && !catalog.isEmpty()
                && tables.stream().anyMatch(t -> t != null && !Objects.equals(t.catalog(), catalog));
        return many ? catalog + "." + table.qualifiedName() : table.qualifiedName();
    }

    /** Le voci di una tendina di tabelle. */
    static StringConverter<MetaNode> converter(ComboBox<MetaNode> box) {
        return new StringConverter<>() {
            @Override
            public String toString(MetaNode n) {
                return label(box.getItems(), n);
            }

            @Override
            public MetaNode fromString(String s) {
                return null;
            }
        };
    }
}
