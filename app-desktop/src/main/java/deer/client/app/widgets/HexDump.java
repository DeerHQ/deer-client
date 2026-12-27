package deer.client.app.widgets;

/**
 * Dump esadecimale: offset, 16 byte in esadecimale e la loro resa ASCII,
 * come {@code hexdump -C}.
 *
 * <pre>
 * 00000000  48 65 6c 6c 6f 0a                                 |Hello.|
 * </pre>
 */
public final class HexDump {
    /** Byte per riga. */
    public static final int BYTES_PER_LINE = 16;

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private HexDump() {}

    /**
     * Il dump dei primi {@code maxBytes} byte. Se i dati sono di più, l'ultima
     * riga è {@code …} seguito dal numero di byte omessi.
     */
    public static String dump(byte[] data, int maxBytes) {
        int n = Math.min(data.length, Math.max(0, maxBytes));
        int lines = (n + BYTES_PER_LINE - 1) / BYTES_PER_LINE;
        StringBuilder sb = new StringBuilder(lines * 78 + 32);
        for (int line = 0; line < lines; line++) {
            int offset = line * BYTES_PER_LINE;
            appendHex(sb, offset, 8);
            sb.append("  ");
            for (int i = 0; i < BYTES_PER_LINE; i++) {
                if (i == 8) {
                    sb.append(' ');
                }
                if (offset + i < n) {
                    int b = data[offset + i] & 0xff;
                    sb.append(HEX[b >>> 4]).append(HEX[b & 0xf]).append(' ');
                } else {
                    sb.append("   ");
                }
            }
            sb.append(" |");
            for (int i = 0; i < BYTES_PER_LINE && offset + i < n; i++) {
                int b = data[offset + i] & 0xff;
                sb.append(b >= 0x20 && b < 0x7f ? (char) b : '.');
            }
            sb.append('|');
            if (line < lines - 1 || n < data.length) {
                sb.append('\n');
            }
        }
        if (n < data.length) {
            sb.append("… +").append(data.length - n);
        }
        return sb.toString();
    }

    /** I byte come esadecimale continuo, per esempio {@code 0x48656c6c6f}; troncati dopo {@code maxBytes} con «…». */
    public static String compact(byte[] data, int maxBytes) {
        int n = Math.min(data.length, Math.max(0, maxBytes));
        StringBuilder sb = new StringBuilder(2 + n * 2 + 1);
        sb.append("0x");
        for (int i = 0; i < n; i++) {
            int b = data[i] & 0xff;
            sb.append(HEX[b >>> 4]).append(HEX[b & 0xf]);
        }
        if (n < data.length) {
            sb.append('…');
        }
        return sb.toString();
    }

    private static void appendHex(StringBuilder sb, int value, int digits) {
        for (int shift = (digits - 1) * 4; shift >= 0; shift -= 4) {
            sb.append(HEX[(value >>> shift) & 0xf]);
        }
    }
}
