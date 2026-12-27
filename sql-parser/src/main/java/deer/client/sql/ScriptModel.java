package deer.client.sql;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Le istruzioni di un testo: il modello che colorazione delle parentesi,
 * righe sopra le istruzioni, schema, esecuzione e analisi dell'editor
 * condividono, invece di dividere lo script ognuno per conto suo.
 *
 * <p>Un modello non cambia. {@link #update(String)} ne dà uno nuovo per un
 * testo modificato e rilegge solo le istruzioni attorno alla modifica: le
 * altre restano quelle di prima, spostate. Il risultato è sempre uguale a
 * {@link SqlScriptSplitter#split(String)} sul testo nuovo.
 *
 * <p>Perché basta rileggere un tratto: lo splitter torna allo stato
 * dell'inizio ogni volta che un'istruzione comincia, e il lexer non ha
 * memoria tra un token e l'altro, se non «sono a inizio riga». Quindi si può
 * ripartire dall'inizio di un'istruzione che la modifica non ha toccato, e
 * ci si può fermare alla prima istruzione che, dopo il tratto cambiato,
 * comincia dove ne cominciava una di prima: da lì in avanti il testo è lo
 * stesso e la lettura darebbe le stesse istruzioni. Una modifica può
 * cambiare l'istruzione che la contiene e quella prima (una riga vuota tolta
 * le unisce, un {@code BEGIN} guarda la parola che segue, una riga con il
 * solo {@code /} guarda il resto della riga): per questo si riparte
 * {@link #BACK} istruzioni più indietro.
 *
 * <p>Con i lotti di SQL Server ({@link SqlFlavor#batches()}) questo non vale: una variabile usata
 * in fondo allo script allunga l'istruzione che la dichiara, ovunque sia. Lì si rilegge tutto.
 */
public final class ScriptModel {
    /** Quante istruzioni prima di quella toccata si rileggono comunque. */
    static final int BACK = 2;

    private final SqlFlavor flavor;
    private final String text;
    private final List<SqlStatement> statements;
    private final int reread;

    private ScriptModel(SqlFlavor flavor, String text, List<SqlStatement> statements, int reread) {
        this.flavor = flavor;
        this.text = text;
        this.statements = Collections.unmodifiableList(statements);
        this.reread = reread;
    }

    /**
     * Il modello di un testo, letto da capo.
     *
     * @param text il testo
     * @param flavor il dialetto
     * @return il modello
     */
    public static ScriptModel of(String text, SqlFlavor flavor) {
        List<SqlStatement> statements = new SqlScriptSplitter(flavor).split(text);
        return new ScriptModel(flavor, text, statements, statements.size());
    }

    /**
     * Il modello di un testo, a partire da uno di prima se c'è e se il dialetto è lo stesso.
     *
     * @param previous il modello di prima, o {@code null}
     * @param text il testo di adesso
     * @param flavor il dialetto di adesso
     * @return il modello del testo
     */
    public static ScriptModel next(ScriptModel previous, String text, SqlFlavor flavor) {
        return previous != null && previous.flavor.equals(flavor) ? previous.update(text) : of(text, flavor);
    }

    /**
     * Come {@link #next(ScriptModel, String, SqlFlavor)}, per chi sa già dove il testo è cambiato.
     *
     * @param previous il modello di prima, o {@code null}
     * @param text il testo di adesso
     * @param flavor il dialetto di adesso
     * @param samePrefix quanti caratteri all'inizio sono rimasti quelli del modello di prima
     * @param sameSuffix quanti caratteri alla fine sono rimasti quelli del modello di prima
     * @return il modello del testo
     */
    public static ScriptModel next(ScriptModel previous, String text, SqlFlavor flavor, int samePrefix,
            int sameSuffix) {
        return previous != null && previous.flavor.equals(flavor) ? previous.update(text, samePrefix, sameSuffix)
                : of(text, flavor);
    }

    /** @return il dialetto */
    public SqlFlavor flavor() {
        return flavor;
    }

    /** @return il testo */
    public String text() {
        return text;
    }

    /** @return le istruzioni, le stesse di {@link SqlScriptSplitter#split(String)}; la lista non si modifica */
    public List<SqlStatement> statements() {
        return statements;
    }

    /** @return quante istruzioni ha letto lo splitter per costruire questo modello: tutte, se è nato da capo */
    public int reread() {
        return reread;
    }

    /**
     * L'istruzione che contiene il cursore, o quella appena prima: come
     * {@link SqlScriptSplitter#statementAt(String, int)}, senza scorrerle tutte.
     *
     * @param caret la posizione del cursore
     * @return l'istruzione, vuota se prima del cursore non ce ne sono
     */
    public Optional<SqlStatement> statementAt(int caret) {
        // La prima istruzione che finisce al cursore o dopo: le fini sono in ordine.
        int first = firstEndingFrom(statements, caret - 1);
        if (first < statements.size() && statements.get(first).start() <= caret) {
            return Optional.of(statements.get(first));
        }
        return first > 0 ? Optional.of(statements.get(first - 1)) : Optional.empty();
    }

    /**
     * L'istruzione che copre un carattere.
     *
     * @param position la posizione del carattere
     * @return l'istruzione con {@code start <= position < end}, vuota se il carattere sta tra due istruzioni
     */
    public Optional<SqlStatement> covering(int position) {
        int first = firstEndingFrom(statements, position + 1);
        if (first < statements.size() && statements.get(first).start() <= position) {
            return Optional.of(statements.get(first));
        }
        return Optional.empty();
    }

    /**
     * Il modello del testo modificato.
     *
     * @param newText il testo di adesso
     * @return il modello nuovo, o questo se il testo è lo stesso
     */
    public ScriptModel update(String newText) {
        if (newText == text || newText.equals(text)) {
            return this;
        }
        String oldText = text;
        int limit = Math.min(oldText.length(), newText.length());
        int prefix = 0;
        while (prefix < limit && oldText.charAt(prefix) == newText.charAt(prefix)) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < limit - prefix
                && oldText.charAt(oldText.length() - 1 - suffix) == newText.charAt(newText.length() - 1 - suffix)) {
            suffix++;
        }
        return update(newText, prefix, suffix);
    }

    /**
     * Il modello del testo modificato, per chi sa già dove è cambiato: i due
     * testi non si confrontano, e il costo non dipende dalla loro lunghezza
     * ma dalle istruzioni rilette. Dire meno caratteri uguali di quelli veri
     * fa solo rileggere di più; dirne di più dà istruzioni sbagliate.
     *
     * @param newText il testo di adesso
     * @param samePrefix quanti caratteri all'inizio sono rimasti quelli di questo modello
     * @param sameSuffix quanti caratteri alla fine sono rimasti quelli di questo modello
     * @return il modello nuovo, o questo se il testo è lo stesso oggetto
     */
    public ScriptModel update(String newText, int samePrefix, int sameSuffix) {
        if (newText == text) {
            return this;
        }
        if (flavor.batches()) {
            return of(newText, flavor);
        }
        String oldText = text;
        int limit = Math.min(oldText.length(), newText.length());
        int prefix = Math.max(0, Math.min(samePrefix, limit));
        int suffix = Math.max(0, Math.min(sameSuffix, limit - prefix));
        // Il tratto cambiato finisce in changedEnd nel testo nuovo; ciò che segue stava delta caratteri prima.
        int changedEnd = newText.length() - suffix;
        int delta = newText.length() - oldText.length();
        List<SqlStatement> old = statements;
        int touched = firstEndingFrom(old, prefix);
        int keep = Math.max(0, touched - BACK);
        int from = keep == 0 ? 0 : old.get(keep).start();
        List<SqlStatement> next = new ArrayList<>(old.size() + 4);
        next.addAll(old.subList(0, keep));
        int[] resume = {-1};
        new SqlScriptSplitter(flavor).scan(newText, from, new SqlScriptSplitter.Sink() {
            @Override
            public boolean begins(int start) {
                if (start <= changedEnd) {
                    return true;
                }
                int same = startingAt(old, start - delta);
                if (same < 0) {
                    return true;
                }
                resume[0] = same;
                return false;
            }

            @Override
            public void statement(int start, int end) {
                SqlStatement s = SqlScriptSplitter.statement(newText, start, end);
                if (s != null) {
                    next.add(s);
                }
            }
        });
        int read = next.size() - keep;
        if (resume[0] >= 0) {
            if (delta == 0) {
                next.addAll(old.subList(resume[0], old.size()));
            } else {
                for (int i = resume[0]; i < old.size(); i++) {
                    SqlStatement s = old.get(i);
                    next.add(new SqlStatement(s.text(), s.start() + delta, s.end() + delta));
                }
            }
        }
        return new ScriptModel(flavor, newText, next, read);
    }

    /** L'indice della prima istruzione con {@code end >= position}; la lunghezza della lista se non c'è. */
    private static int firstEndingFrom(List<SqlStatement> list, int position) {
        int low = 0;
        int high = list.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (list.get(mid).end() < position) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    /** L'indice dell'istruzione che comincia a {@code position}, o -1. */
    private static int startingAt(List<SqlStatement> list, int position) {
        int low = 0;
        int high = list.size() - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            int start = list.get(mid).start();
            if (start < position) {
                low = mid + 1;
            } else if (start > position) {
                high = mid - 1;
            } else {
                return mid;
            }
        }
        return -1;
    }
}
