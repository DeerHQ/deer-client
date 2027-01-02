package deer.client.driver.oracle;

import deer.client.db.BulkLoadFiles;
import deer.client.db.ColumnDef;
import deer.client.db.DdlWriter;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** File di controllo SQL*Loader e DDL di tabella esterna per un file CSV di dati. */
final class OracleBulkLoad {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT);
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSSSSS", Locale.ROOT);
    private static final DateTimeFormatter ZONED =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSSSSS xxx", Locale.ROOT);

    private OracleBulkLoad() {}

    static BulkLoadFiles files(String table, String external, List<ColumnDef> columns, String dataName,
            Function<String, String> quote) {
        List<String> control = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        List<String> ddl = new ArrayList<>();
        for (ColumnDef c : columns) {
            String name = quote.apply(c.name());
            String type = type(c);
            String mask = type.equals("DATE") ? "YYYY-MM-DD HH24:MI:SS"
                    : type.startsWith("TIMESTAMP") ? "YYYY-MM-DD HH24:MI:SS.FF9" : null;
            if (mask != null && type.contains("TIME ZONE") && !type.contains("LOCAL")) {
                control.add(name + " TIMESTAMP WITH TIME ZONE \"" + mask + " TZH:TZM\"");
                fields.add(name + " CHAR(64) DATE_FORMAT TIMESTAMP WITH TIME ZONE MASK \"" + mask + " TZH:TZM\"");
            } else if (mask != null) {
                String kind = type.equals("DATE") ? "DATE" : "TIMESTAMP";
                control.add(name + " " + kind + " \"" + mask + "\"");
                fields.add(name + " CHAR(64) DATE_FORMAT " + kind + " MASK \"" + mask + "\"");
            } else {
                int length = type.endsWith("LOB") ? 1_000_000 : 32_767;
                // Un binario arriva in esadecimale.
                control.add(name + " CHAR(" + length + ")"
                        + (type.startsWith("RAW") ? " \"HEXTORAW(:" + name.replace("\"", "\\\"") + ")\"" : ""));
                fields.add(name + " CHAR(" + Math.min(length, 32_767) + ")");
            }
            ddl.add(name + " " + DdlWriter.shownType(c));
        }
        String file = dataName.replace("'", "''");
        String ctl = "LOAD DATA\nCHARACTERSET AL32UTF8\nINFILE '" + file + "'\nAPPEND\nINTO TABLE " + table
                + "\nFIELDS CSV WITH EMBEDDED TERMINATED BY ',' OPTIONALLY ENCLOSED BY '\"'\nTRAILING NULLCOLS\n(\n  "
                + String.join(",\n  ", control) + "\n)\n";
        String sql = "-- Il file di dati va copiato sul server, nella cartella dell'oggetto DIRECTORY DATA_DIR.\n"
                + "CREATE TABLE " + external + " (\n  " + String.join(",\n  ", ddl)
                + "\n)\nORGANIZATION EXTERNAL (\n  TYPE ORACLE_LOADER\n  DEFAULT DIRECTORY DATA_DIR\n"
                + "  ACCESS PARAMETERS (\n    RECORDS DELIMITED BY NEWLINE CHARACTERSET AL32UTF8\n"
                + "    FIELDS CSV WITH EMBEDDED TERMINATED BY ',' OPTIONALLY ENCLOSED BY '\"'\n"
                + "    MISSING FIELD VALUES ARE NULL\n    (\n      " + String.join(",\n      ", fields)
                + "\n    )\n  )\n  LOCATION ('" + file + "')\n)\nREJECT LIMIT UNLIMITED;\n";
        return new BulkLoadFiles(ctl, sql, (i, v) -> text(type(columns.get(i)), v));
    }

    private static String type(ColumnDef c) {
        return c.typeName() == null ? "" : c.typeName().toUpperCase(Locale.ROOT);
    }

    static String text(String type, Object value) {
        Object v = switch (value) {
            case java.sql.Timestamp t -> t.toLocalDateTime();
            case java.sql.Date d -> d.toLocalDate();
            default -> value;
        };
        return switch (v) {
            case LocalDate d -> (type.equals("DATE") ? DATE : STAMP).format(d.atStartOfDay());
            case LocalDateTime d -> (type.equals("DATE") ? DATE : STAMP).format(d);
            case OffsetDateTime d -> type.contains("LOCAL") ? STAMP.format(d.toLocalDateTime()) : ZONED.format(d);
            case java.time.ZonedDateTime d -> ZONED.format(d);
            case byte[] b -> HexFormat.of().withUpperCase().formatHex(b);
            case java.math.BigDecimal n -> n.toPlainString();
            case Boolean b -> b ? "1" : "0";
            default -> v.toString();
        };
    }
}
