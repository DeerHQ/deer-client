package deer.client.transfer;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Una tabella negli appunti: intestazione, NULL e testi separati, senza
 * niente da indovinare. Una griglia di Deer Client la copia accanto al
 * testo e all'HTML, che compattano gli spazi e non hanno NULL; quella di
 * un'altra applicazione si legge da lì, con ciò che se ne sa.
 *
 * @param header i nomi delle colonne; vuoto se non c'è un'intestazione certa
 * @param rows le celle; {@code null} è un NULL
 * @param text per ogni colonna, vero se all'origine è un testo; vuoto se non si sa
 * @param exact vero se le celle sono quelle dell'origine, vuoti e spazi compresi
 */
public record CopiedTable(List<String> header, List<List<String>> rows, List<Boolean> text, boolean exact) {
    /** La prima riga del formato: cambia se cambia il formato. */
    private static final String MAGIC = "deer-client-table-1\n";
    private static final int MAX_COLUMNS = 100_000;

    /** Copie immutabili; una riga può avere celle {@code null}. */
    public CopiedTable {
        header = List.copyOf(header);
        rows = List.copyOf(rows);
        text = List.copyOf(text);
    }

    /** Righe di cui non si sa altro, come quelle di un testo con tabulazioni. */
    public static CopiedTable ofRows(List<List<String>> rows) {
        return new CopiedTable(List.of(), rows, List.of(), false);
    }

    /** Vero se non c'è niente da incollare. */
    public boolean isEmpty() {
        return header.isEmpty() && rows.isEmpty();
    }

    /** Vero se la prima riga di {@link #allRows()} è di certo l'intestazione. */
    public boolean hasHeader() {
        return !header.isEmpty();
    }

    /** L'intestazione, se c'è, e le righe. */
    public List<List<String>> allRows() {
        if (header.isEmpty()) {
            return rows;
        }
        List<List<String>> out = new ArrayList<>(rows.size() + 1);
        out.add(header);
        out.addAll(rows);
        return out;
    }

    /**
     * Le celle come byte, ognuna preceduta dalla sua lunghezza: nessun
     * carattere ha un significato, quindi nessuno si perde.
     */
    public byte[] encode() {
        StringBuilder b = new StringBuilder(MAGIC);
        list(b, header);
        b.append(text.size()).append('\n');
        text.forEach(t -> b.append(t ? 'T' : 'F'));
        b.append(rows.size()).append('\n');
        rows.forEach(r -> list(b, r));
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void list(StringBuilder b, List<String> cells) {
        b.append(cells.size()).append('\n');
        for (String c : cells) {
            if (c == null) {
                b.append("-\n");
            } else {
                b.append(c.length()).append('\n').append(c);
            }
        }
    }

    /**
     * Rilegge {@link #encode()}.
     *
     * @return vuoto se i byte non sono quel formato: chi legge usa allora l'HTML o il testo
     */
    public static Optional<CopiedTable> decode(byte[] bytes) {
        String s = new String(bytes, StandardCharsets.UTF_8);
        if (!s.startsWith(MAGIC)) {
            return Optional.empty();
        }
        try {
            Cursor c = new Cursor(s);
            List<String> header = c.list();
            List<Boolean> text = new ArrayList<>();
            for (int n = c.size(MAX_COLUMNS); n > 0; n--) {
                text.add(c.take(1).equals("T"));
            }
            List<List<String>> rows = new ArrayList<>();
            for (int n = c.size(s.length()); n > 0; n--) {
                rows.add(c.list());
            }
            return Optional.of(new CopiedTable(header, rows, text, true));
        } catch (IndexOutOfBoundsException | NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static final class Cursor {
        private final String s;
        private int at = MAGIC.length();

        Cursor(String s) {
            this.s = s;
        }

        private String line() {
            int end = s.indexOf('\n', at);
            String l = s.substring(at, end);
            at = end + 1;
            return l;
        }

        int size(int max) {
            int n = Integer.parseInt(line());
            if (n < 0 || n > max) {
                throw new IndexOutOfBoundsException(n);
            }
            return n;
        }

        String take(int length) {
            String t = s.substring(at, at + length);
            at += length;
            return t;
        }

        List<String> list() {
            List<String> out = new ArrayList<>();
            for (int n = size(MAX_COLUMNS); n > 0; n--) {
                String length = line();
                out.add(length.equals("-") ? null : take(Integer.parseUnsignedInt(length)));
            }
            return out;
        }
    }
}
