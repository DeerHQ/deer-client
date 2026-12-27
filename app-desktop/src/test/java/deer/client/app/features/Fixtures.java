package deer.client.app.features;

import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.List;

/** Tabelle di prova per i test del package. */
final class Fixtures {
    private Fixtures() {}

    static MetaNode table(String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, null, schema, null, null, "", false);
    }

    static ColumnDef integer(String name, boolean nullable, int ordinal) {
        return new ColumnDef(name, "INTEGER", Types.INTEGER, 10, 0, nullable, null, false, "", ordinal);
    }

    static ColumnDef varchar(String name, int size, boolean nullable, int ordinal) {
        return new ColumnDef(name, "VARCHAR", Types.VARCHAR, size, 0, nullable, null, false, "", ordinal);
    }

    /** clienti(id PK, nome VARCHAR(100) NOT NULL, citta VARCHAR(50)), indice su citta. */
    static TableInfo clienti(String schema) {
        return new TableInfo(table(schema, "clienti"),
                List.of(integer("id", false, 1), varchar("nome", 100, false, 2), varchar("citta", 50, true, 3)),
                List.of("id"), List.of(),
                List.of(new IndexDef("pk_clienti", true, List.of("id")),
                        new IndexDef("idx_citta", false, List.of("citta"))),
                "");
    }

    /** ordini(id PK, cliente_id → clienti.id, importo DECIMAL(10,2)). */
    static TableInfo ordini(String schema) {
        return new TableInfo(table(schema, "ordini"),
                List.of(integer("id", false, 1), integer("cliente_id", true, 2),
                        new ColumnDef("importo", "DECIMAL", Types.DECIMAL, 10, 2, true, null, false, "", 3)),
                List.of("id"),
                List.of(new ForeignKeyDef("fk_ordini_clienti", List.of("cliente_id"), schema, "clienti",
                        List.of("id"), null, "CASCADE")),
                List.of(), "");
    }
}
