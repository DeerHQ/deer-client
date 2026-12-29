package deer.client.app.editor;

import deer.client.app.sqleditor.MultiEdit;
import deer.client.sql.SqlStatement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import org.fxmisc.richtext.model.PlainTextChange;

/**
 * Gli a capo di un testo entrato nell'editor con dei {@code \r}.
 * RichTextFX divide le righe e le rende tutte con {@code \n}: dentro un testo
 * fra apici cambierebbe il dato, e l'istruzione toccherebbe un'altra riga del
 * database. Qui si tengono quelli di partenza, da rimettere in ciò che si salva
 * e si esegue.
 *
 * <p>Una riga non toccata tiene il suo a capo; una nuova prende quello più
 * usato nel testo. Le modifiche dell'area dicono quali righe sono rimaste ({@link #changed}): dal solo
 * contenuto due righe uguali non si distinguono. Un frammento incollato porta i suoi: chi incolla riparte dal
 * testo che {@link #replace} ne compone.
 */
final class LineEndings {
    private final List<String> lines;
    private final List<String> ends;
    private final String usual;
    /** Quali a capo di adesso sono quelli di partenza. */
    private final Kept kept;

    /** Una serie di a capo rimasti: da {@code now} nell'editor, da {@code old} in quelli di partenza. */
    private record Run(int now, int old, int length) {}

    /**
     * Gli a capo rimasti dopo le modifiche, in ordine; gli altri si cercano dal contenuto delle righe.
     *
     * @param count quanti a capo ha ora il testo dell'editor
     */
    record Kept(List<Run> runs, int count) {
        static Kept all(int count) {
            return new Kept(count == 0 ? List.of() : List.of(new Run(0, 0, count)), count);
        }

        /** Gli a capo da {@code from} in poi: ne spariscono {@code removed} e ne arrivano {@code added}. */
        Kept changed(int from, int removed, int added) {
            List<Run> out = new ArrayList<>(runs.size() + 1);
            for (Run r : runs) {
                int before = Math.min(r.length(), from - r.now());
                if (before > 0) {
                    out.add(new Run(r.now(), r.old(), before));
                }
                int skip = Math.max(0, from + removed - r.now());
                if (skip < r.length()) {
                    out.add(new Run(r.now() + skip - removed + added, r.old() + skip, r.length() - skip));
                }
            }
            return new Kept(List.copyOf(out), count - removed + added);
        }
    }

    /** @param usual l'a capo delle righe nuove; {@code null} per il più usato in {@code text} */
    private LineEndings(String text, String usual) {
        lines = new ArrayList<>();
        ends = new ArrayList<>();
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
        this.kept = Kept.all(ends.size());
    }

    private LineEndings(List<String> lines, List<String> ends, String usual, Kept kept) {
        this.lines = lines;
        this.ends = ends;
        this.usual = usual;
        this.kept = kept;
    }

    /** @return gli a capo rimasti, da ridare con {@link #with} */
    Kept kept() {
        return kept;
    }

    /** Gli stessi, con gli a capo rimasti di un altro momento. */
    LineEndings with(Kept then) {
        return new LineEndings(lines, ends, usual, then);
    }

    /**
     * Gli stessi dopo una modifica dell'area.
     *
     * @param changes le sostituzioni, nell'ordine in cui sono avvenute: ognuna sposta le successive
     * @param lineAt la riga, da zero, di una posizione nel testo di adesso
     */
    LineEndings changed(List<PlainTextChange> changes, IntUnaryOperator lineAt) {
        if (changes.stream().allMatch(c -> newlines(c.getRemoved()) == 0 && newlines(c.getInserted()) == 0)) {
            return this;
        }
        boolean up = true;
        boolean down = true;
        for (int i = 1; i < changes.size(); i++) {
            up &= changes.get(i).getRemovalEnd() <= changes.get(i - 1).getPosition();
            down &= changes.get(i).getPosition() >= changes.get(i - 1).getPosition();
        }
        if (!up && !down) {
            // Un ordine che l'editor non usa: non si sa più che cosa è rimasto, vale il contenuto.
            int count = kept.count();
            for (PlainTextChange c : changes) {
                count += newlines(c.getInserted()) - newlines(c.getRemoved());
            }
            return with(new Kept(List.of(), count));
        }
        // La riga di ogni modifica nel testo di quel momento: quelle dopo contano solo se stanno più in alto.
        int[] at = new int[changes.size()];
        int shift = 0;
        int shiftedLines = 0;
        for (int i = changes.size() - 1; i >= 0; i--) {
            PlainTextChange c = changes.get(i);
            at[i] = lineAt.applyAsInt(c.getPosition() + shift) - shiftedLines;
            if (!down) {
                shift += c.getInserted().length() - c.getRemoved().length();
                shiftedLines += newlines(c.getInserted()) - newlines(c.getRemoved());
            }
        }
        Kept now = kept;
        for (int i = 0; i < at.length; i++) {
            PlainTextChange c = changes.get(i);
            now = now.changed(at[i], newlines(c.getRemoved()), newlines(c.getInserted()));
        }
        return with(now);
    }

    private static int newlines(String text) {
        int count = 0;
        for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) {
            count++;
        }
        return count;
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
            return of(lines.forward(before.lines), ends.forward(before.ends), usualAfter);
        }

        LineEndings back(LineEndings after) {
            return of(lines.back(after.lines), ends.back(after.ends), usualBefore);
        }

        private static LineEndings of(List<String> lines, List<String> ends, String usual) {
            return new LineEndings(lines, ends, usual, Kept.all(ends.size()));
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
        int[] from = new int[now.length - 1];
        Arrays.fill(from, -1);
        int atNow = 0;
        int atOld = 0;
        // Se i conti non tornano il testo non è quello seguito fin qui: tutto si cerca dal contenuto.
        for (Run r : kept.count() == from.length ? kept.runs() : List.<Run>of()) {
            match(now, atNow, r.now(), atOld, r.old(), from);
            for (int i = 0; i < r.length(); i++) {
                from[r.now() + i] = r.old() + i;
            }
            atNow = r.now() + r.length();
            atOld = r.old() + r.length();
        }
        match(now, atNow, now.length, atOld, lines.size(), from);
        StringBuilder out = new StringBuilder(edited.length() + ends.size());
        for (int i = 0; i < now.length; i++) {
            out.append(now[i]);
            if (i == now.length - 1) {
                break;
            }
            String end = from[i] >= 0 && from[i] < ends.size() ? ends.get(from[i]) : usual;
            // Un «\r» e, dopo una riga vuota, un «\n» si leggerebbero come un a capo solo.
            boolean joins = end.equals("\n") && !out.isEmpty() && out.charAt(out.length() - 1) == '\r';
            out.append(joins ? "\r" : end);
        }
        return out.toString();
    }

    /**
     * Cerca dal contenuto da quali righe di partenza, fra {@code oldStart} e {@code oldEnd}, vengono quelle
     * di adesso fra {@code start} e {@code end}, e lo scrive in {@code from}.
     */
    private void match(String[] now, int start, int end, int oldStart, int oldEnd, int[] from) {
        int count = end - start;
        int old = oldEnd - oldStart;
        int head = 0;
        while (head < Math.min(old, count) && lines.get(oldStart + head).equals(now[start + head])) {
            head++;
        }
        int tail = 0;
        while (tail < Math.min(old, count) - head
                && lines.get(oldEnd - 1 - tail).equals(now[end - 1 - tail])) {
            tail++;
        }
        // Righe aggiunte o tolte in mezzo: quelle rimaste si ritrovano dal contenuto, in ordine.
        Map<String, List<Integer>> middle = new HashMap<>();
        if (old != count) {
            for (int i = oldStart + head; i < oldEnd - tail; i++) {
                middle.computeIfAbsent(lines.get(i), k -> new ArrayList<>()).add(i);
            }
        }
        int next = oldStart + head;
        for (int i = start; i < Math.min(end, from.length); i++) {
            if (i < start + head || old == count) {
                from[i] = i - start + oldStart;
            } else if (i >= end - tail) {
                from[i] = i - end + oldEnd;
            } else {
                List<Integer> same = middle.get(now[i]);
                if (same != null) {
                    // Sulla lista stessa: una copia per riga renderebbe il lavoro quadratico.
                    int at = Collections.binarySearch(same, next);
                    at = at < 0 ? -at - 1 : at;
                    if (at < same.size()) {
                        from[i] = same.get(at);
                        next = from[i] + 1;
                    }
                }
            }
        }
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
