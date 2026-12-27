package deer.client.driver.live;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Dati sintetici deterministici per i banchi di prova: righe di
 * tipi misti, tabelle larghe e schemi con molte tabelle. Ogni valore dipende
 * solo da seme, riga e colonna (non dall'ordine in cui si generano), così lo
 * stesso seme dà sempre gli stessi dati e la stessa impronta, su ogni motore.
 * Nessun dato reale: parole inventate, numeri e byte pseudo-casuali.
 */
final class SyntheticData {
    /** Il seme di norma, scritto come una data. */
    static final long DEFAULT_SEED = 20_261_217L;

    /** Un valore su venti è NULL, tranne nella chiave. */
    private static final int NULL_ONE_IN = 20;

    private static final Instant EPOCH = Instant.parse("2020-01-01T00:00:00Z");
    private static final long SPAN_SECONDS = 6L * 365 * 24 * 3600;
    private static final String[] SYLLABLES = {"ba", "ce", "di", "fo", "gu", "la", "me", "ni", "po", "ru", "sa",
            "te", "vi", "zo", "an", "er", "is", "ol", "ur", "ta"};

    /** I tipi logici, che ogni motore scrive con i suoi nomi ({@link SyntheticTypes}). */
    enum Logical {
        /** La chiave: 1, 2, 3… */
        ID,
        /** Testo breve, fino a 80 caratteri. */
        TEXT,
        /** Decimale con due cifre dopo la virgola. */
        DECIMAL,
        /** Intero a 32 bit. */
        INTEGER,
        /** Istante con fuso (al secondo, in UTC). */
        TIMESTAMPTZ,
        /** Un documento JSON piccolo. */
        JSON,
        /** Da 16 a 256 byte. */
        BLOB,
        /** Testo lungo, da 200 a 2.000 caratteri. */
        CLOB
    }

    /** Una colonna generata. */
    record Column(String name, Logical type) {}

    private SyntheticData() {}

    /** Le colonne della tabella a tipi misti. */
    static List<Column> mixedColumns() {
        return List.of(new Column("id", Logical.ID), new Column("testo", Logical.TEXT),
                new Column("numero", Logical.DECIMAL), new Column("intero", Logical.INTEGER),
                new Column("quando", Logical.TIMESTAMPTZ), new Column("documento", Logical.JSON),
                new Column("contenuto", Logical.BLOB), new Column("nota", Logical.CLOB));
    }

    /** Una tabella larga: la chiave e {@code width - 1} colonne di testo, interi, decimali e istanti. */
    static List<Column> wideColumns(int width) {
        Logical[] cycle = {Logical.TEXT, Logical.INTEGER, Logical.DECIMAL, Logical.TIMESTAMPTZ};
        List<Column> out = new ArrayList<>(width);
        out.add(new Column("id", Logical.ID));
        for (int i = 1; i < width; i++) {
            out.add(new Column(String.format(Locale.ROOT, "c%03d", i), cycle[(i - 1) % cycle.length]));
        }
        return out;
    }

    /** Le colonne di ognuna delle tabelle di uno schema grande. */
    static List<Column> schemaColumns() {
        return List.of(new Column("id", Logical.ID), new Column("nome", Logical.TEXT),
                new Column("creato", Logical.TIMESTAMPTZ));
    }

    /**
     * Il numero di righe scritto come {@code 10k}, {@code 100k}, {@code 1m},
     * {@code 10m} o come numero.
     */
    static long size(String text) {
        String t = text.strip().toLowerCase(Locale.ROOT).replace("_", "").replace(".", "");
        long unit = 1;
        if (t.endsWith("k")) {
            unit = 1_000;
            t = t.substring(0, t.length() - 1);
        } else if (t.endsWith("m")) {
            unit = 1_000_000;
            t = t.substring(0, t.length() - 1);
        }
        long n = Long.parseLong(t) * unit;
        if (n <= 0) {
            throw new IllegalArgumentException("Dimensione non valida: " + text);
        }
        return n;
    }

    // ------------------------------------------------------------ valori

    /** Un numero pseudo-casuale da seme, riga e colonna (SplitMix64). */
    static long mix(long seed, long row, int column) {
        long z = seed + row * 0x9E3779B97F4A7C15L + (column + 1L) * 0xC2B2AE3D27D4EB4FL;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /**
     * Il valore della colonna {@code column} nella riga {@code row} (da 1),
     * come oggetto Java: {@link Long}, {@link String}, {@link BigDecimal},
     * {@link Integer}, {@link OffsetDateTime} o {@code byte[]}; {@code null}
     * per un valore mancante.
     */
    static Object value(long seed, long row, int column, Logical type) {
        if (type == Logical.ID) {
            return row;
        }
        long r = mix(seed, row, column);
        if (Long.remainderUnsigned(r, NULL_ONE_IN) == 0) {
            return null;
        }
        long v = r >>> 5;
        return switch (type) {
            case ID -> row;
            case TEXT -> words(v, 2 + (int) (v % 6), 80);
            case DECIMAL -> BigDecimal.valueOf((v % 2_000_000_000L) - 1_000_000_000L, 2);
            case INTEGER -> (int) (v % 2_000_000) - 1_000_000;
            case TIMESTAMPTZ -> OffsetDateTime.ofInstant(EPOCH.plusSeconds(v % SPAN_SECONDS), ZoneOffset.UTC);
            case JSON -> "{\"riga\":" + row + ",\"codice\":\"" + words(v, 1, 20) + "\",\"punti\":" + (v % 1000)
                    + ",\"attivo\":" + ((v & 1) == 0) + "}";
            case BLOB -> bytes(v, 16 + (int) (v % 241));
            case CLOB -> words(v, 40 + (int) (v % 300), 2_000);
        };
    }

    /** La riga {@code row}, un valore per colonna. */
    static List<Object> row(long seed, long row, List<Column> columns) {
        List<Object> out = new ArrayList<>(columns.size());
        for (int i = 0; i < columns.size(); i++) {
            out.add(value(seed, row, i, columns.get(i).type()));
        }
        return out;
    }

    private static String words(long v, int count, int max) {
        StringBuilder out = new StringBuilder();
        long x = v;
        for (int w = 0; w < count; w++) {
            if (w > 0) {
                out.append(' ');
            }
            int syllables = 1 + (int) Long.remainderUnsigned(x, 3);
            for (int s = 0; s < syllables; s++) {
                x = x * 6364136223846793005L + 1442695040888963407L;
                out.append(SYLLABLES[(int) Long.remainderUnsigned(x >>> 33, SYLLABLES.length)]);
            }
            if (out.length() >= max) {
                break;
            }
        }
        return out.length() > max ? out.substring(0, max).strip() : out.toString();
    }

    private static byte[] bytes(long v, int length) {
        byte[] out = new byte[length];
        long x = v;
        for (int i = 0; i < length; i++) {
            x = x * 6364136223846793005L + 1442695040888963407L;
            out[i] = (byte) (x >>> 56);
        }
        return out;
    }

    // ------------------------------------------------------------ impronta

    /** Il valore in una forma che non dipende dal motore, per l'impronta. */
    static String canonical(Object value) {
        return switch (value) {
            case null -> "∅";
            case BigDecimal d -> d.setScale(2).toPlainString();
            case OffsetDateTime t -> t.toInstant().toString();
            case byte[] b -> HexFormat.of().formatHex(b);
            default -> value.toString();
        };
    }

    /** L'impronta SHA-256 delle righe da 1 a {@code rows}: uguale a ogni generazione con lo stesso seme. */
    static String checksum(long seed, List<Column> columns, long rows) {
        MessageDigest digest = sha256();
        for (long r = 1; r <= rows; r++) {
            for (int c = 0; c < columns.size(); c++) {
                digest.update(canonical(value(seed, r, c, columns.get(c).type())).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0x1f);
            }
            digest.update((byte) 0x1e);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** Che cosa il database deve restituire per le righe da 1 a {@code rows}. */
    record Expected(long rows, long sumInteger, BigDecimal sumDecimal, long nonNullText, long nonNullBlob) {}

    /** I conteggi e le somme attesi della tabella a tipi misti. */
    static Expected expected(long seed, long rows) {
        List<Column> columns = mixedColumns();
        long sumInteger = 0;
        BigDecimal sumDecimal = BigDecimal.ZERO.setScale(2);
        long text = 0;
        long blob = 0;
        for (long r = 1; r <= rows; r++) {
            List<Object> row = row(seed, r, columns);
            if (row.get(3) instanceof Integer i) {
                sumInteger += i;
            }
            if (row.get(2) instanceof BigDecimal d) {
                sumDecimal = sumDecimal.add(d);
            }
            if (row.get(1) != null) {
                text++;
            }
            if (row.get(6) != null) {
                blob++;
            }
        }
        return new Expected(rows, sumInteger, sumDecimal, text, blob);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
