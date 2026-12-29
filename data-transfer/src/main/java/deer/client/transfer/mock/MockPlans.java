package deer.client.transfer.mock;

import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** I generatori proposti per le colonne di una tabella, dal tipo e dal nome. */
public final class MockPlans {
    private MockPlans() {}

    /**
     * Un generatore per ogni colonna: le colonne generate dal database e
     * quelle calcolate da un'espressione si saltano, le chiavi esterne prendono le chiavi esistenti, la chiave
     * primaria intera è una sequenza; per le altre decide il nome
     * ({@code email}, {@code nome}, {@code citta}...) e poi il tipo.
     *
     * @param language la lingua di nomi e città: {@code it} o {@code en}
     */
    public static List<MockColumn> suggest(TableInfo table, String language) {
        Set<String> fk = new HashSet<>();
        for (ForeignKeyDef f : table.foreignKeys()) {
            f.columns().forEach(c -> fk.add(c.toLowerCase(Locale.ROOT)));
        }
        List<MockColumn> out = new ArrayList<>();
        for (ColumnDef c : table.columns()) {
            GeneratorSpec spec = suggest(c, table.primaryKey().contains(c.name()), table.primaryKey().size() == 1,
                    fk.contains(c.name().toLowerCase(Locale.ROOT))).withLanguage(language);
            out.add(new MockColumn(c.name(), c.jdbcType(), c.typeName(), c.size(), c.nullable(), spec,
                    c.generated()));
        }
        return out;
    }

    static GeneratorSpec suggest(ColumnDef c, boolean primaryKey, boolean singleKey, boolean foreignKey) {
        if (c.generated() || c.autoIncrement() || c.typeName().toLowerCase(Locale.ROOT).contains("serial")) {
            return GeneratorSpec.of(GeneratorKind.SKIP);
        }
        if (foreignKey) {
            return GeneratorSpec.of(GeneratorKind.FOREIGN_KEY).withUnique(primaryKey && singleKey);
        }
        boolean integer = switch (c.jdbcType()) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> true;
            default -> false;
        };
        if (primaryKey && singleKey && integer) {
            return GeneratorSpec.of(GeneratorKind.SEQUENCE).withRange(isYear(c) ? "1901" : "1", "");
        }
        String n = c.name().toLowerCase(Locale.ROOT);
        boolean text = switch (c.jdbcType()) {
            case Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR, Types.LONGVARCHAR, Types.LONGNVARCHAR,
                    Types.CLOB, Types.NCLOB -> true;
            default -> false;
        };
        GeneratorSpec spec;
        if (text && n.contains("mail")) {
            spec = GeneratorSpec.of(GeneratorKind.EMAIL).withUnique(primaryKey);
        } else if (text && (n.contains("cognome") || n.contains("surname") || n.contains("last"))) {
            spec = GeneratorSpec.of(GeneratorKind.LAST_NAME);
        } else if (text && (n.equals("nome") || n.contains("first") || n.contains("nome_") || n.equals("name"))) {
            spec = GeneratorSpec.of(n.equals("name") ? GeneratorKind.FULL_NAME : GeneratorKind.FIRST_NAME);
        } else if (text && (n.contains("citt") || n.contains("city") || n.contains("comune"))) {
            spec = GeneratorSpec.of(GeneratorKind.CITY);
        } else if (text && (n.contains("indirizzo") || n.contains("via") || n.contains("street")
                || n.contains("address"))) {
            spec = GeneratorSpec.of(GeneratorKind.STREET);
        } else if (text && (n.contains("tel") || n.contains("phone") || n.contains("cell"))) {
            spec = GeneratorSpec.of(GeneratorKind.PHONE);
        } else {
            spec = byType(c);
        }
        return spec.withUnique(spec.unique() || primaryKey && singleKey);
    }

    /** Un {@code YEAR} di MySQL e MariaDB: tiene solo gli anni dal 1901 al 2155. */
    private static boolean isYear(ColumnDef c) {
        return c.typeName().equalsIgnoreCase("YEAR");
    }

    private static GeneratorSpec byType(ColumnDef c) {
        if (isYear(c)) {
            return GeneratorSpec.of(GeneratorKind.INTEGER).withRange("2020", "2026");
        }
        return switch (c.jdbcType()) {
            case Types.TINYINT -> GeneratorSpec.of(GeneratorKind.INTEGER).withRange("0", "100");
            case Types.SMALLINT, Types.INTEGER, Types.BIGINT -> GeneratorSpec.of(GeneratorKind.INTEGER)
                    .withRange("0", "1000");
            case Types.DECIMAL, Types.NUMERIC, Types.FLOAT, Types.REAL, Types.DOUBLE -> GeneratorSpec
                    .of(GeneratorKind.DECIMAL).withRange("0", "1000").withStep(Math.clamp(c.scale() <= 0 ? 2
                            : c.scale(), 0, 6));
            case Types.DATE -> GeneratorSpec.of(GeneratorKind.DATE).withRange("2020-01-01", "2026-12-31");
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> GeneratorSpec.of(GeneratorKind.DATETIME)
                    .withRange("2020-01-01", "2026-12-31");
            case Types.BOOLEAN, Types.BIT -> GeneratorSpec.of(GeneratorKind.BOOLEAN);
            case Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR, Types.LONGVARCHAR, Types.LONGNVARCHAR,
                    Types.CLOB, Types.NCLOB -> GeneratorSpec.of(GeneratorKind.REGEX)
                    .withPattern(textPattern(c.size()));
            default -> c.nullable() ? GeneratorSpec.of(GeneratorKind.NULL) : GeneratorSpec.of(GeneratorKind.REGEX)
                    .withPattern("[a-z]{8}");
        };
    }

    private static String textPattern(int size) {
        if (size > 0 && size < 6) {
            return "[A-Z]{" + size + "}";
        }
        // La maiuscola iniziale conta nel limite della colonna.
        int maxLowercase = size > 0 ? Math.min(9, size - 1) : 9;
        return "[A-Z][a-z]{3," + maxLowercase + "}";
    }
}
