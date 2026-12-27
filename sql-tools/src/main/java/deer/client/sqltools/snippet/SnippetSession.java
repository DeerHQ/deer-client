package deer.client.sqltools.snippet;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Lo snippet appena inserito, mentre si riempiono i segnaposto: dove sono i
 * punti di sosta nel testo dell'editor, quale è quello corrente, e quali
 * modifiche rispecchiano negli altri intervalli ciò che si scrive nel primo.
 * Non conosce l'editor: riceve le modifiche e dice quali fare.
 */
public final class SnippetSession {
    /**
     * Una modifica da fare nel testo.
     *
     * @param start inizio
     * @param end fine (esclusa)
     * @param text il testo nuovo
     * @param range quale intervallo riempie, nell'ordine del testo: due vuoti affiancati hanno le
     *     stesse posizioni
     */
    public record Edit(int start, int end, String text, int range) {}

    private final List<List<int[]>> stops = new ArrayList<>();
    /** Gli stessi intervalli, e l'uscita, nell'ordine in cui stanno nel testo. */
    private final List<int[]> inText = new ArrayList<>();
    private final int[] exit;
    private int current = -1;
    private boolean finished;

    /**
     * Comincia una sessione per uno snippet inserito a {@code offset}.
     *
     * @param expansion lo snippet espanso
     * @param offset dove è stato inserito nel testo
     */
    public SnippetSession(SnippetText.Expansion expansion, int offset) {
        Map<Integer, int[]> ordered = new TreeMap<>();
        for (SnippetText.Stop s : expansion.stops()) {
            List<int[]> ranges = new ArrayList<>();
            for (int i = 0; i < s.ranges().size(); i++) {
                int[] r = s.ranges().get(i);
                int[] moved = {r[0] + offset, r[1] + offset};
                ranges.add(moved);
                ordered.put(s.order().get(i), moved);
            }
            stops.add(ranges);
        }
        exit = new int[] {expansion.exit() + offset, expansion.exit() + offset};
        inText.addAll(ordered.values());
        inText.add(Math.min(expansion.exitOrder(), inText.size()), exit);
        finished = stops.isEmpty();
    }

    /**
     * Vero finché ci sono punti di sosta da visitare.
     *
     * @return vero se la sessione è viva
     */
    public boolean active() {
        return !finished;
    }

    /**
     * Il numero del punto di sosta corrente, da 0; -1 prima del primo.
     *
     * @return l'indice
     */
    public int current() {
        return current;
    }

    /**
     * Quanti punti di sosta ha lo snippet.
     *
     * @return il numero
     */
    public int size() {
        return stops.size();
    }

    /**
     * Passa al punto di sosta successivo (Tab) o precedente (Shift+Tab).
     *
     * @param forward avanti o indietro
     * @return l'intervallo da selezionare; dopo l'ultimo, la posizione d'uscita
     *     ({@code {exit, exit}}) e la sessione finisce
     */
    public int[] move(boolean forward) {
        if (finished) {
            return new int[] {exit[0], exit[0]};
        }
        int next = forward ? current + 1 : Math.max(0, current - 1);
        if (next >= stops.size()) {
            finished = true;
            return new int[] {exit[0], exit[0]};
        }
        current = next;
        int[] r = stops.get(current).getFirst();
        return new int[] {r[0], r[1]};
    }

    /** Finisce la sessione, per esempio con Esc. */
    public void finish() {
        finished = true;
    }

    /**
     * Una modifica è avvenuta nel testo: sposta gli intervalli e, se è nel
     * punto di sosta corrente, dice come rispecchiarla negli altri suoi
     * intervalli. Una modifica fuori dal punto corrente finisce la sessione.
     *
     * @param start dove comincia la modifica
     * @param removed quanti caratteri ha tolto
     * @param inserted il testo inserito
     * @param editorText il testo dell'editor dopo la modifica
     * @return le modifiche da fare per rispecchiare, dalla fine all'inizio; vuote se nessuna
     */
    public List<Edit> edited(int start, int removed, String inserted, String editorText) {
        return moved(start, removed, inserted.length()) ? pending(editorText) : List.of();
    }

    /**
     * Come {@link #edited}, senza guardare il testo: per più modifiche fatte in un colpo solo, quando il
     * testo dell'editor le ha già tutte. Le ripetizioni si chiedono alla fine con {@link #pending}.
     *
     * @param start dove comincia la modifica
     * @param removed quanti caratteri ha tolto
     * @param inserted quanti ne ha messi
     * @return vero se la modifica è nel punto di sosta corrente
     */
    public boolean moved(int start, int removed, int inserted) {
        if (finished) {
            return false;
        }
        int end = start + removed;
        int delta = inserted - removed;
        List<int[]> group = current >= 0 ? stops.get(current) : null;
        int[] primary = group == null ? null : group.getFirst();
        if (!inside(start, end)) {
            // Fuori dal punto corrente: si spostano gli intervalli dopo, e se tocca un intervallo si smette.
            for (List<int[]> g : stops) {
                for (int[] r : g) {
                    if (end <= r[0]) {
                        r[0] += delta;
                        r[1] += delta;
                    } else if (start < r[1]) {
                        finished = true;
                    }
                }
            }
            if (end <= exit[0]) {
                exit[0] += delta;
                exit[1] += delta;
            }
            return false;
        }
        resize(indexOf(primary), delta);
        return true;
    }

    /**
     * Se un intervallo del testo sta nel punto di sosta corrente, dove si scrive e non in una sua ripetizione.
     *
     * @param start inizio
     * @param end fine (esclusa)
     * @return vero se sta tutto lì; falso se la sessione è finita
     */
    public boolean inside(int start, int end) {
        if (finished || current < 0) {
            return false;
        }
        int[] primary = stops.get(current).getFirst();
        return start >= primary[0] && end <= primary[1];
    }

    /**
     * Le modifiche che mancano adesso perché gli altri intervalli del punto di
     * sosta corrente dicano ciò che dice il primo. Valgono per questo testo:
     * se il testo cambia prima di farle, si chiedono di nuovo.
     *
     * @param editorText il testo dell'editor di adesso
     * @return le modifiche da fare, dalla fine all'inizio; vuote se non manca nulla o la sessione è finita
     */
    public List<Edit> pending(String editorText) {
        if (finished || current < 0) {
            return List.of();
        }
        int[] primary = stops.get(current).getFirst();
        String text = editorText.substring(primary[0], primary[1]);
        return repeats(text).stream().filter(e -> !editorText.substring(e.start(), e.end()).equals(text)).toList();
    }

    /**
     * Le modifiche che mettono un valore in tutte le ripetizioni del punto di sosta corrente, anche in quelle
     * che nel testo dell'editor lo dicono già: gli a capo con cui è scritto lì non si vedono.
     *
     * @param value il valore
     * @return le modifiche, dalla fine all'inizio; vuote se non ci sono ripetizioni o la sessione è finita
     */
    public List<Edit> repeats(String value) {
        if (finished || current < 0) {
            return List.of();
        }
        List<int[]> group = stops.get(current);
        List<Edit> out = new ArrayList<>();
        for (int[] r : group.subList(1, group.size())) {
            out.add(new Edit(r[0], r[1], value, indexOf(r)));
        }
        // Dalla fine all'inizio nell'ordine del testo, così le posizioni di quelle prima restano valide.
        out.sort((a, b) -> Integer.compare(b.range(), a.range()));
        return out;
    }

    /**
     * Una modifica che la sessione stessa ha chiesto per rispecchiare: sposta
     * gli intervalli senza chiederne altre.
     *
     * @param edit la modifica fatta
     */
    public void mirrored(Edit edit) {
        resize(edit.range(), edit.text().length() - (edit.end() - edit.start()));
    }

    /**
     * L'intervallo al posto {@code index} cambia lunghezza: si spostano quelli che nel testo vengono
     * dopo. Conta l'ordine e non la posizione, che per due intervalli vuoti affiancati è la stessa.
     */
    private void resize(int index, int delta) {
        inText.get(index)[1] += delta;
        for (int[] r : inText.subList(index + 1, inText.size())) {
            r[0] += delta;
            r[1] += delta;
        }
    }

    private int indexOf(int[] range) {
        return inText.indexOf(range);
    }

    /**
     * Gli intervalli di un punto di sosta, per evidenziarli.
     *
     * @param index il punto
     * @return gli intervalli, vuoti se non c'è
     */
    public Optional<List<int[]>> ranges(int index) {
        return index < 0 || index >= stops.size() ? Optional.empty() : Optional.of(List.copyOf(stops.get(index)));
    }
}
