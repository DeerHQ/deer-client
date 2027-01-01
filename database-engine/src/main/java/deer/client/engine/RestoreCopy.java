package deer.client.engine;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * La copia locale delle righe toccate da una modifica: com'erano prima e come le ha lasciate.
 *
 * @param id identificatore della copia
 * @param connectionId la connessione
 * @param at quando, in millisecondi
 * @param sql l'istruzione
 * @param catalog catalogo della tabella, o {@code null}
 * @param schema schema della tabella, o {@code null}
 * @param table nome della tabella
 * @param columns le colonne lette
 * @param types i tipi {@link java.sql.Types} delle colonne
 * @param keys le colonne della chiave primaria
 * @param before le righe di prima
 * @param after le righe lasciate dalla modifica; le righe cancellate non ci sono
 */
public record RestoreCopy(String id, String connectionId, long at, String sql, String catalog, String schema,
        String table, List<String> columns, List<Integer> types, List<String> keys, List<List<Object>> before,
        List<List<Object>> after) {

    /** Copia le liste, che possono contenere {@code null}. */
    public RestoreCopy {
        columns = List.copyOf(columns);
        types = List.copyOf(types);
        keys = List.copyOf(keys);
        before = rows(before);
        after = rows(after);
    }

    /** Un identificatore nuovo. */
    public static String newId() {
        return UUID.randomUUID().toString();
    }

    private static List<List<Object>> rows(List<List<Object>> rows) {
        return rows.stream().map(r -> Collections.unmodifiableList(new ArrayList<>(r))).toList();
    }

    /** Vero se il valore si può scrivere in una copia e rileggere uguale. */
    static boolean supported(Object v) {
        return v == null || v instanceof String || v instanceof Integer || v instanceof Long || v instanceof Short
                || v instanceof Byte || v instanceof Double || v instanceof Float || v instanceof BigDecimal
                || v instanceof BigInteger || v instanceof Boolean || v instanceof byte[] || v instanceof LocalDate
                || v instanceof LocalDateTime || v instanceof LocalTime || v instanceof OffsetDateTime
                || v instanceof OffsetTime || v instanceof UUID;
    }

    /** La forma binaria della copia, in chiaro: su disco va solo cifrata. */
    public byte[] encode() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(1);
            for (String s : new String[] {id, connectionId, sql, catalog, schema, table}) {
                value(out, s);
            }
            out.writeLong(at);
            out.writeInt(columns.size());
            for (int i = 0; i < columns.size(); i++) {
                value(out, columns.get(i));
                out.writeInt(types.get(i));
            }
            out.writeInt(keys.size());
            for (String k : keys) {
                value(out, k);
            }
            for (List<List<Object>> set : List.of(before, after)) {
                out.writeInt(set.size());
                for (List<Object> row : set) {
                    for (Object v : row) {
                        value(out, v);
                    }
                }
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Rilegge una copia scritta con {@link #encode()}. */
    public static RestoreCopy decode(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        if (in.readInt() != 1) {
            throw new IOException("formato della copia sconosciuto");
        }
        String[] head = new String[6];
        for (int i = 0; i < head.length; i++) {
            head[i] = (String) value(in);
        }
        long at = in.readLong();
        List<String> columns = new ArrayList<>();
        List<Integer> types = new ArrayList<>();
        for (int i = in.readInt(); i > 0; i--) {
            columns.add((String) value(in));
            types.add(in.readInt());
        }
        List<String> keys = new ArrayList<>();
        for (int i = in.readInt(); i > 0; i--) {
            keys.add((String) value(in));
        }
        List<List<List<Object>>> sets = new ArrayList<>();
        for (int s = 0; s < 2; s++) {
            List<List<Object>> set = new ArrayList<>();
            for (int i = in.readInt(); i > 0; i--) {
                List<Object> row = new ArrayList<>(columns.size());
                for (int c = 0; c < columns.size(); c++) {
                    row.add(value(in));
                }
                set.add(row);
            }
            sets.add(set);
        }
        return new RestoreCopy(head[0], head[1], at, head[2], head[3], head[4], head[5], columns, types, keys,
                sets.get(0), sets.get(1));
    }

    private static void value(DataOutputStream out, Object v) throws IOException {
        char tag = switch (v) {
            case null -> 'N';
            case String s -> 'S';
            case Integer i -> 'I';
            case Long l -> 'L';
            case Short s -> 'H';
            case Byte b -> 'Y';
            case Double d -> 'D';
            case Float f -> 'F';
            case BigDecimal d -> 'M';
            case BigInteger i -> 'G';
            case Boolean b -> 'Z';
            case byte[] b -> 'B';
            case LocalDate d -> 'd';
            case LocalDateTime d -> 's';
            case LocalTime t -> 't';
            case OffsetDateTime d -> 'o';
            case OffsetTime t -> 'p';
            case UUID u -> 'U';
            default -> throw new IOException("valore non copiabile: " + v.getClass().getName());
        };
        out.writeByte(tag);
        if (v == null) {
            return;
        }
        byte[] bytes = v instanceof byte[] b ? b : v.toString().getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static Object value(DataInputStream in) throws IOException {
        char tag = (char) in.readByte();
        if (tag == 'N') {
            return null;
        }
        byte[] bytes = in.readNBytes(in.readInt());
        if (tag == 'B') {
            return bytes;
        }
        String s = new String(bytes, StandardCharsets.UTF_8);
        return switch (tag) {
            case 'S' -> s;
            case 'I' -> Integer.valueOf(s);
            case 'L' -> Long.valueOf(s);
            case 'H' -> Short.valueOf(s);
            case 'Y' -> Byte.valueOf(s);
            case 'D' -> Double.valueOf(s);
            case 'F' -> Float.valueOf(s);
            case 'M' -> new BigDecimal(s);
            case 'G' -> new BigInteger(s);
            case 'Z' -> Boolean.valueOf(s);
            case 'd' -> LocalDate.parse(s);
            case 's' -> LocalDateTime.parse(s);
            case 't' -> LocalTime.parse(s);
            case 'o' -> OffsetDateTime.parse(s);
            case 'p' -> OffsetTime.parse(s);
            case 'U' -> UUID.fromString(s);
            default -> throw new IOException("valore sconosciuto nella copia");
        };
    }
}
