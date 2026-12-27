package deer.client.app.editor;

import deer.client.app.sqleditor.MultiEdit;
import deer.client.sql.SqlStatement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Gli a capo di un testo entrato nell'editor con dei {@code \r}.
 * RichTextFX divide le righe e le rende tutte con {@code \n}: dentro un testo
 * fra apici cambierebbe il dato, e l'istruzione toccherebbe un'altra riga del
 * database. Qui si tengono quelli di partenza, da rimettere in ciò che si salva
 * e si esegue.
 *
 * <p>Una riga non toccata tiene il suo a capo; una nuova prende quello più
 * usato nel testo. Un frammento incollato porta i suoi: chi incolla riparte dal
 * testo che {@link #replace} ne compone.
 */
final class LineEndings {
    private final List<String> lines = new ArrayList<>();
    private final List<String> ends = new ArrayList<>();
    private final String usual;

    /** @param usual l'a capo delle righe nuove; {@code null} per il più usato in {@code text} */
    private LineEndings(String text, String usual) {
        int start = 0;
        int crlf = 0;
        int cr = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\r' && c != '\n') {
                continue;
            }
            String end = c == '\n' ? "\n" : i + 1 < text.length() && text.charAt(i + 1) == '\n' ? "\r\n" : "\r";
            lines.add(text.substring(start, i));
            ends.add(end);
            crlf += end.length() == 2 ? 1 : 0;
            cr += end.equals("\r") ? 1 : 0;
            i += end.length() - 1;
            start = i + 1;
        }
        lines.add(text.substring(start));
        int lf = ends.size() - crlf - cr;
        this.usual = usual != null ? usual : crlf >= lf && crlf >= cr ? "\r\n" : cr > lf ? "\r" : "\n";
    }

    private LineEndings(List<String> lines, List<String> ends, String usual) {
        this.lines.addAll(lines);
        this.ends.addAll(ends);
        this.usual = usual;
    }

    /** Gli a capo di un testo che ha solo {@code \n}, quando servono anche le sue righe. */
    static LineEndings plain(String text) {
        return new LineEndings(text, "\n");
    }

    /** Gli stessi, presi da un testo composto con {@link #restore}. */
    LineEndings over(String written) {
        return new LineEndings(written, usual);
    }

    /** Ciò che cambia in un elenco, in un pezzo solo. */
    private record Splice(int start, List<String> removed, List<String> added) {
        static Splice between(List<String> a, List<String> b) {
            int common = Math.min(a.size(), b.size());
            int head = 0;
            while (head < common && a.get(head).equals(b.get(head))) {
                head++;
            }
            int tail = 0;
            while (tail < common - head && a.get(a.size() - 1 - tail).equals(b.get(b.size() - 1 - tail))) {
                tail++;
            }
            return new Splice(head, List.copyOf(a.subList(head, a.size() - tail)),
                    List.copyOf(b.subList(head, b.size() - tail)));
        }

        List<String> forward(List<String> a) {
            return put(a, removed, added);
        }

        List<String> back(List<String> b) {
            return put(b, added, removed);
        }

        private List<String> put(List<String> in, List<String> old, List<String> now) {
            List<String> out = new ArrayList<>(in.size() - old.size() + now.size());
            out.addAll(in.subList(0, start));
            out.addAll(now);
            out.addAll(in.subList(start + old.size(), in.size()));
            return out;
        }
    }

    /** La differenza fra gli a capo di due momenti: da uno si ricompone l'altro, esatto. */
    record Delta(Splice lines, Splice ends, String usualBefore, String usualAfter) {
        static Delta between(LineEndings before, LineEndings after) {
            return new Delta(Splice.between(before.lines, after.lines), Splice.between(before.ends, after.ends),
                    before.usual, after.usual);
        }

        LineEndings forward(LineEndings before) {
            return new LineEndings(lines.forward(before.lines), ends.forward(before.ends), usualAfter);
        }

        LineEndings back(LineEndings after) {
            return new LineEndings(lines.back(after.lines), ends.back(after.ends), usualBefore);
        }
    }

    /** @return gli a capo di {@code text}; {@code null} se sono tutti {@code \n}, che l'editor già conserva */
    static LineEndings of(String text) {
        return text.indexOf('\r') < 0 ? null : new LineEndings(text, null);
    }

    /**
     * Gli a capo dopo un incolla. Una riga scritta poi prende quello di prima, se del testo di prima resta
     * qualche riga; altrimenti il più usato fra gli incollati, ma mai il solo {@code \r}: per alcuni motori non
     * chiude un commento {@code --}, e un letterale incollato non deve deciderlo.
     *
     * @param before gli a capo di prima, {@code null} se erano tutti {@code \n}
     * @param kept ciò che resta del testo di prima, con i suoi a capo
     * @param after il testo con il frammento incollato
     * @return {@code null} se sono tutti {@code \n}
     */
    static LineEndings pasted(LineEndings before, String kept, String after) {
        if (after.indexOf('\r') < 0) {
            return null;
        }
        if (kept.indexOf('\n') >= 0 || kept.indexOf('\r') >= 0) {
            return new LineEndings(after, before == null ? "\n" : before.usual);
        }
        String most = new LineEndings(after, null).usual;
        return new LineEndings(after, most.equals("\r") ? "\n" : most);
    }

    /**
     * @param edited il testo dell'editor, con i soli {@code \n}
     * @return lo stesso testo con gli a capo di partenza
     */
    String restore(String edited) {
        String[] now = edited.split("\n", -1);
        int old = lines.size();
        int head = 0;
        while (head < Math.min(old, now.length) && lines.get(head).equals(now[head])) {
            head++;
        }
        int tail = 0;
        while (tail < Math.min(old, now.length) - head && lines.get(old - 1 - tail).equals(now[now.length - 1 - tail])) {
            tail++;
        }
        // Righe aggiunte o tolte in mezzo: quelle rimaste si ritrovano dal contenuto, in ordine.
        Map<String, List<Integer>> middle = new HashMap<>();
        if (old != now.length) {
            for (int i = head; i < old - tail; i++) {
                middle.computeIfAbsent(lines.get(i), k -> new ArrayList<>()).add(i);
            }
        }
        StringBuilder out = new StringBuilder(edited.length() + ends.size());
        int next = head;
        for (int i = 0; i < now.length; i++) {
            out.append(now[i]);
            if (i == now.length - 1) {
                break;
            }
            int from = -1;
            if (i < head || old == now.length) {
                from = i;
            } else if (i >= now.length - tail) {
                from = i - now.length + old;
            } else {
                List<Integer> same = middle.get(now[i]);
                if (same != null) {
                    // Sulla lista stessa: una copia per riga renderebbe il lavoro quadratico.
                    int at = Collections.binarySearch(same, next);
                    at = at < 0 ? -at - 1 : at;
                    if (at < same.size()) {
                        from = same.get(at);
                        next = from + 1;
                    }
                }
            }
            String end = from >= 0 && from < ends.size() ? ends.get(from) : usual;
            // Un «\r» e, dopo una riga vuota, un «\n» si leggerebbero come un a capo solo.
            boolean joins = end.equals("\n") && !out.isEmpty() && out.charAt(out.length() - 1) == '\r';
            out.append(joins ? "\r" : end);
        }
        return out.toString();
    }

    /**
     * Il pezzo di {@code written} che nell'editor va da {@code start} a {@code end}: copiato e incollato,
     * tiene i suoi a capo.
     */
    static String part(String written, int start, int end) {
        int from = writtenOffset(written, 0, start);
        return written.substring(from, writtenOffset(written, from, end - start));
    }

    /**
     * Il testo con {@code pasted} al posto di ciò che nell'editor va da {@code start} a {@code end}. Gli a
     * capo sostituiti spariscono con il loro testo, quelli incollati restano come sono.
     *
     * @param written il testo con i suoi a capo
     */
    static String replace(String written, int start, int end, String pasted) {
        return replace(written, List.of(new MultiEdit.Change(start, end, pasted)));
    }

    /**
     * Come {@link #replace(String, int, int, String)} per più sostituzioni insieme, date dalla fine all'inizio
     * e con le posizioni di prima: l'incolla con più cursori. Il testo si scorre una volta sola.
     */
    static String replace(String written, List<MultiEdit.Change> changes) {
        StringBuilder out = new StringBuilder(written.length());
        int at = 0;
        int position = 0;
        for (MultiEdit.Change c : changes.reversed()) {
            int from = writtenOffset(written, at, c.start() - position);
            append(out, written.substring(at, from));
            append(out, c.text());
            at = writtenOffset(written, from, c.end() - c.start());
            position = c.end();
        }
        append(out, written.substring(at));
        return out.toString();
    }

    /** Un «\r» seguito da un «\n» si leggerebbe come un a capo solo, e l'editor ne mostra due. */
    private static void append(StringBuilder out, String piece) {
        boolean joins = piece.startsWith("\n") && !out.isEmpty() && out.charAt(out.length() - 1) == '\r';
        out.append(joins ? "\r" + piece.substring(1) : piece);
    }

    /** La posizione in {@code written} a {@code length} caratteri dell'editor da {@code from}. */
    private static int writtenOffset(String written, int from, int length) {
        int at = from;
        for (int i = 0; i < length; i++) {
            at += written.startsWith("\r\n", at) ? 2 : 1;
        }
        return at;
    }

    /**
     * Le istruzioni con gli a capo di partenza nel testo. Le posizioni restano
     * quelle dell'editor; un'istruzione che non viene da quel testo (di un file
     * incluso) resta com'è.
     *
     * @param statements le istruzioni divise dal testo dell'editor
     * @param edited il testo dell'editor
     */
    List<SqlStatement> restore(List<SqlStatement> statements, String edited) {
        String written = restore(edited);
        // Le posizioni nell'editor degli a capo che in origine sono lunghi due.
        int[] wide = new int[written.length() - edited.length()];
        for (int i = written.indexOf("\r\n"), n = 0; i >= 0; i = written.indexOf("\r\n", i + 2), n++) {
            wide[n] = i - n;
        }
        return statements.stream().map(s -> {
            int end = Math.min(s.end(), edited.length());
            int found = s.start() > end ? -1 : edited.substring(s.start(), end).indexOf(s.text());
            if (found < 0) {
                return s;
            }
            int from = s.start() + found;
            int to = from + s.text().length();
            return new SqlStatement(written.substring(from + before(wide, from), to + before(wide, to)), s.start(),
                    s.end(), s.resultName(), s.folder());
        }).toList();
    }

    private static int before(int[] wide, int position) {
        int at = Arrays.binarySearch(wide, position);
        return at < 0 ? -at - 1 : at;
    }

    /** La posizione nell'editor di {@code offset} in un testo con gli a capo di partenza. */
    static int editorOffset(String written, int offset) {
        int out = offset;
        for (int i = written.indexOf("\r\n"); i >= 0 && i < offset; i = written.indexOf("\r\n", i + 2)) {
            out--;
        }
        return out;
    }
}
