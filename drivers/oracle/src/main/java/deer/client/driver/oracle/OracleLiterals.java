package deer.client.driver.oracle;

import deer.client.db.DatabasePlugin;
import deer.client.db.LongBinaries;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * I valori di Oracle scritti in un'istruzione. Un testo vuoto è {@code NULL}, un letterale si ferma a 4000
 * byte e una data scritta come testo si legge con i formati della sessione: qui ogni valore dice che cos'è.
 */
final class OracleLiterals implements LongBinaries {
    static final OracleLiterals BINARIES = new OracleLiterals();

    /** Byte di un letterale di testo, e cifre esadecimali di uno binario, con {@code MAX_STRING_SIZE=STANDARD}. */
    static final int MAX_LITERAL = 4000;
    /** Byte per riga di un binario lungo: SQL*Plus non legge righe da 2500 caratteri. */
    private static final int LINE = 1000;

    /** Una data come la scrivono la griglia e le esportazioni; il driver non mette gli zeri davanti all'anno. */
    private static final Pattern DATE_TIME = Pattern.compile(
            "(\\d{1,4})(-\\d{2}-\\d{2})(?:[ T](\\d{2}:\\d{2}:\\d{2})(?:\\.(\\d{1,9}))?)?");

    private static final Pattern INSTANT = Pattern.compile(
            "(\\d{4}-\\d{2}-\\d{2})[ T](\\d{2}:\\d{2}:\\d{2}(?:\\.\\d{1,9})?) ?(Z|[+-]\\d{2}:\\d{2})");

    private OracleLiterals() {}

    /** Il letterale di un testo per una colonna di quel tipo. */
    static String text(String text, int jdbcType, UnaryOperator<String> strings) {
        return switch (jdbcType) {
            case Types.CLOB -> lob(text, "TO_CLOB", strings);
            case Types.NCLOB -> lob(text, "TO_NCLOB", strings);
            case Types.DATE, Types.TIMESTAMP -> dateTime(text, strings);
            case Types.TIMESTAMP_WITH_TIMEZONE -> {
                Matcher m = INSTANT.matcher(text);
                yield m.matches() ? "TIMESTAMP '" + m.group(1) + " " + m.group(2) + " "
                        + (m.group(3).equals("Z") ? "+00:00" : m.group(3)) + "'" : strings.apply(text);
            }
            default -> strings.apply(text);
        };
    }

    /** Un LOB vuoto non è {@code NULL}; uno lungo si unisce da pezzi che stanno in un letterale. */
    private static String lob(String text, String function, UnaryOperator<String> strings) {
        if (text.isEmpty()) {
            return "EMPTY_CLOB()";
        }
        if (text.length() <= MAX_LITERAL / 3 || text.getBytes(StandardCharsets.UTF_8).length <= MAX_LITERAL) {
            return strings.apply(text);
        }
        StringBuilder out = new StringBuilder(text.length() + text.length() / 100);
        int start = 0;
        int bytes = 0;
        for (int i = 0; i < text.length();) {
            int c = text.codePointAt(i);
            int size = c < 0x80 ? 1 : c < 0x800 ? 2 : c < 0x10000 ? 3 : 4;
            if (bytes + size > MAX_LITERAL) {
                out.append(function).append('(').append(strings.apply(text.substring(start, i))).append(")\n  || ");
                start = i;
                bytes = 0;
            }
            bytes += size;
            i += Character.charCount(c);
        }
        return out.append(function).append('(').append(strings.apply(text.substring(start))).append(')').toString();
    }

    /**
     * Una data senza decimali con {@code TO_DATE}, che va bene per {@code DATE} e per {@code TIMESTAMP} e in una
     * condizione lascia usare l'indice di tutti e due; con i decimali un letterale {@code TIMESTAMP}.
     */
    private static String dateTime(String text, UnaryOperator<String> strings) {
        Matcher m = DATE_TIME.matcher(text);
        if (!m.matches()) {
            return strings.apply(text);
        }
        String day = "0".repeat(4 - m.group(1).length()) + m.group(1) + m.group(2);
        if (m.group(3) == null) {
            return "TO_DATE('" + day + "', 'YYYY-MM-DD')";
        }
        String seconds = day + " " + m.group(3);
        return m.group(4) == null || m.group(4).chars().allMatch(c -> c == '0')
                ? "TO_DATE('" + seconds + "', 'YYYY-MM-DD HH24:MI:SS')"
                : "TIMESTAMP '" + seconds + "." + m.group(4) + "'";
    }

    @Override
    public boolean tooLong(byte[] value) {
        return value.length > MAX_LITERAL / 2;
    }

    @Override
    public String name(int index) {
        return "deer_blob_" + (index + 1);
    }

    /** In SQL non c'è un'espressione che unisca due {@code BLOB}: {@code ||} dà un altro valore, senza errori. */
    @Override
    public String block(List<byte[]> values, String statement) {
        StringBuilder out = new StringBuilder("DECLARE\n");
        for (int i = 0; i < values.size(); i++) {
            out.append("  ").append(name(i)).append(" BLOB;\n");
        }
        out.append("  PROCEDURE aggiungi(b IN OUT NOCOPY BLOB, h VARCHAR2) IS\n  BEGIN\n")
                .append("    DBMS_LOB.WRITEAPPEND(b, LENGTH(h) / 2, HEXTORAW(h));\n  END;\nBEGIN\n");
        for (int i = 0; i < values.size(); i++) {
            byte[] value = values.get(i);
            out.append("  DBMS_LOB.CREATETEMPORARY(").append(name(i)).append(", TRUE, DBMS_LOB.CALL);\n");
            for (int from = 0; from < value.length; from += LINE) {
                out.append("  aggiungi(").append(name(i)).append(", '").append(DatabasePlugin.hex(
                        java.util.Arrays.copyOfRange(value, from, Math.min(value.length, from + LINE)))).append("');\n");
            }
        }
        return out.append("  ").append(statement).append(";\nEND;").toString();
    }

    @Override
    public String terminator() {
        return "\n/";
    }
}
