package deer.client.transfer;

import deer.client.db.ColumnInfo;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/** Un piccolo risultato con i valori difficili, uguale per tutti i formati. */
final class Samples {

    private Samples() {}

    static final List<ColumnInfo> COLUMNS = List.of(
            new ColumnInfo("id", "INTEGER", Types.INTEGER),
            new ColumnInfo("nome", "VARCHAR", Types.VARCHAR),
            new ColumnInfo("prezzo", "DECIMAL", Types.DECIMAL),
            new ColumnInfo("attivo", "BOOLEAN", Types.BOOLEAN),
            new ColumnInfo("nato", "DATE", Types.DATE),
            new ColumnInfo("creato", "TIMESTAMP", Types.TIMESTAMP),
            new ColumnInfo("dati", "BLOB", Types.BLOB),
            new ColumnInfo("note", "TEXT", Types.VARCHAR));

    /** Virgole, virgolette, apici, a capo, unicode fuori dal piano base, null, numeri e date. */
    static final List<Object> ROW1 = Arrays.asList(
            1,
            "Rossi, \"Mario\"\nsecondo",
            new BigDecimal("12.50"),
            true,
            java.sql.Date.valueOf("2024-02-29"),
            Timestamp.valueOf("2024-03-01 10:15:30.5"),
            new byte[] {0x0A, (byte) 0xFF},
            "àè ✓ 😀 | <b>&</b> l'apice");

    static final List<Object> ROW2 = Arrays.asList(
            9_007_199_254_740_993L,
            null,
            1.5d,
            false,
            LocalDate.of(1999, 12, 31),
            Double.NaN,
            null,
            "tab\tqui\u0001controllo");

    /** I formati XML e HTML rifiutano i caratteri di controllo. */
    private static List<Object> withoutControl(List<Object> row) {
        List<Object> out = new java.util.ArrayList<>(row);
        out.replaceAll(v -> v instanceof String s ? s.replace("\u0001", "") : v);
        return out;
    }

    static String export(ExportFormat format, ExportOptions options) throws IOException {
        return new String(exportBytes(format, options), options.charset());
    }

    static byte[] exportBytes(ExportFormat format, ExportOptions options) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (RowWriter w = Exporters.open(format, bytes, options)) {
            w.start(COLUMNS);
            w.row(ROW1);
            w.row(format == ExportFormat.XML || format == ExportFormat.HTML || format == ExportFormat.DBUNIT
                    ? withoutControl(ROW2) : ROW2);
            w.end();
        }
        return bytes.toByteArray();
    }

    static String utf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
