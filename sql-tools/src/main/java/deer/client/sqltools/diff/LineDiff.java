package deer.client.sqltools.diff;

import java.util.ArrayList;
import java.util.List;

/**
 * Il confronto riga per riga di due testi, con l'algoritmo di Myers ("An
 * O(ND) Difference Algorithm and Its Variations", 1986): trova il percorso
 * più corto di righe tolte e aggiunte. Il risultato è già pronto per una
 * vista affiancata: le righe tolte e aggiunte vicine si appaiano come righe
 * cambiate. Scritto qui, senza librerie.
 */
public final class LineDiff {
    private LineDiff() {}

    /** Che cosa è successo a una riga. */
    public enum Kind {
        /** Uguale nei due testi. */
        EQUAL,
        /** C'è solo a sinistra. */
        DELETED,
        /** C'è solo a destra. */
        INSERTED,
        /** Cambiata: una riga a sinistra e una a destra al suo posto. */
        CHANGED
    }

    /**
     * Una riga della vista affiancata.
     *
     * @param kind che cosa è successo
     * @param leftLine il numero della riga a sinistra, da 0; -1 se non c'è
     * @param rightLine il numero della riga a destra, da 0; -1 se non c'è
     * @param left il testo a sinistra, vuoto se non c'è
     * @param right il testo a destra, vuoto se non c'è
     */
    public record Row(Kind kind, int leftLine, int rightLine, String left, String right) {}

    /**
     * Il riassunto di un confronto.
     *
     * @param rows le righe della vista affiancata
     * @param deleted quante righe tolte (comprese quelle cambiate)
     * @param inserted quante righe aggiunte (comprese quelle cambiate)
     */
    public record Result(List<Row> rows, int deleted, int inserted) {
        public Result {
            rows = List.copyOf(rows);
        }

        /**
         * Vero se i testi sono uguali riga per riga.
         *
         * @return vero senza differenze
         */
        public boolean same() {
            return deleted == 0 && inserted == 0;
        }
    }

    /**
     * Confronta due testi.
     *
     * @param left il testo di sinistra
     * @param right il testo di destra
     * @return le righe affiancate
     */
    public static Result compare(String left, String right) {
        return compare(lines(left), lines(right));
    }

    /** Le righe di un testo: un testo vuoto non ha righe; il ritorno a capo finale non ne apre una. */
    static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                out.add(stripCr(text.substring(start, i)));
                start = i + 1;
            }
        }
        if (start < text.length()) {
            out.add(stripCr(text.substring(start)));
        }
        return out;
    }

    private static String stripCr(String s) {
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    /**
     * Confronta due elenchi di righe.
     *
     * @param a le righe di sinistra
     * @param b le righe di destra
     * @return le righe affiancate
     */
    public static Result compare(List<String> a, List<String> b) {
        List<int[]> script = editScript(a, b);
        List<Row> rows = new ArrayList<>();
        List<Integer> deletes = new ArrayList<>();
        List<Integer> inserts = new ArrayList<>();
        int deleted = 0;
        int inserted = 0;
        for (int[] op : script) {
            // op: {tipo, riga a sinistra, riga a destra}; tipo 0 uguale, 1 tolta, 2 aggiunta
            if (op[0] == 0) {
                flush(a, b, deletes, inserts, rows);
                rows.add(new Row(Kind.EQUAL, op[1], op[2], a.get(op[1]), b.get(op[2])));
            } else if (op[0] == 1) {
                deletes.add(op[1]);
                deleted++;
            } else {
                inserts.add(op[2]);
                inserted++;
            }
        }
        flush(a, b, deletes, inserts, rows);
        return new Result(rows, deleted, inserted);
    }

    /** Appaia le righe tolte e aggiunte di un blocco: prima le cambiate, poi quelle in più. */
    private static void flush(List<String> a, List<String> b, List<Integer> deletes, List<Integer> inserts,
            List<Row> rows) {
        int pairs = Math.min(deletes.size(), inserts.size());
        for (int i = 0; i < pairs; i++) {
            rows.add(new Row(Kind.CHANGED, deletes.get(i), inserts.get(i), a.get(deletes.get(i)),
                    b.get(inserts.get(i))));
        }
        for (int i = pairs; i < deletes.size(); i++) {
            rows.add(new Row(Kind.DELETED, deletes.get(i), -1, a.get(deletes.get(i)), ""));
        }
        for (int i = pairs; i < inserts.size(); i++) {
            rows.add(new Row(Kind.INSERTED, -1, inserts.get(i), "", b.get(inserts.get(i))));
        }
        deletes.clear();
        inserts.clear();
    }

    /** Il percorso più corto di Myers, come elenco di operazioni nell'ordine dei testi. */
    private static List<int[]> editScript(List<String> a, List<String> b) {
        int n = a.size();
        int m = b.size();
        int max = n + m;
        int offset = max + 1;
        int[] v = new int[2 * max + 3];
        List<int[]> trace = new ArrayList<>();
        int found = -1;
        for (int d = 0; d <= max && found < 0; d++) {
            trace.add(v.clone());
            for (int k = -d; k <= d; k += 2) {
                int x;
                if (k == -d || k != d && v[offset + k - 1] < v[offset + k + 1]) {
                    x = v[offset + k + 1];
                } else {
                    x = v[offset + k - 1] + 1;
                }
                int y = x - k;
                while (x < n && y < m && a.get(x).equals(b.get(y))) {
                    x++;
                    y++;
                }
                v[offset + k] = x;
                if (x >= n && y >= m) {
                    found = d;
                    break;
                }
            }
        }
        // Si torna indietro dalla fine, passo per passo.
        List<int[]> ops = new ArrayList<>();
        int x = n;
        int y = m;
        for (int d = found; d > 0; d--) {
            int[] prev = trace.get(d);
            int k = x - y;
            int prevK;
            if (k == -d || k != d && prev[offset + k - 1] < prev[offset + k + 1]) {
                prevK = k + 1;
            } else {
                prevK = k - 1;
            }
            int prevX = prev[offset + prevK];
            int prevY = prevX - prevK;
            while (x > prevX && y > prevY) {
                ops.add(new int[] {0, x - 1, y - 1});
                x--;
                y--;
            }
            if (x == prevX) {
                ops.add(new int[] {2, -1, y - 1});
            } else {
                ops.add(new int[] {1, x - 1, -1});
            }
            x = prevX;
            y = prevY;
        }
        while (x > 0 && y > 0) {
            ops.add(new int[] {0, x - 1, y - 1});
            x--;
            y--;
        }
        java.util.Collections.reverse(ops);
        return ops;
    }
}
