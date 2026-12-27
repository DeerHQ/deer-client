package deer.client.transfer;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Quale colonna del CSV riempie ogni colonna della tabella di destinazione. È immutabile: le
 * modifiche danno un piano nuovo.
 */
public final class CsvImportPlan {

    private final List<String> header;
    private final List<String> targets;
    private final int[] sources;

    private CsvImportPlan(List<String> header, List<String> targets, int[] sources) {
        this.header = header;
        this.targets = targets;
        this.sources = sources;
    }

    /**
     * Propone il mapping per nome: prima il nome identico, poi quello uguale a meno di
     * maiuscole, accenti, spazi e segni ({@link #normalize}). Ogni colonna del CSV si usa al
     * massimo una volta.
     *
     * @param header l'intestazione del CSV
     * @param targetColumns le colonne della tabella di destinazione
     * @return il piano proposto
     */
    public static CsvImportPlan propose(List<String> header, List<String> targetColumns) {
        // Excel restituisce null per le celle mancanti. Una colonna senza nome resta al suo posto.
        List<String> h = header.stream().map(name -> Objects.requireNonNullElse(name, "")).toList();
        List<String> t = List.copyOf(targetColumns);
        int[] sources = new int[t.size()];
        Arrays.fill(sources, -1);
        boolean[] used = new boolean[h.size()];
        for (int i = 0; i < t.size(); i++) {
            int s = h.indexOf(t.get(i));
            if (s >= 0 && !used[s]) {
                sources[i] = s;
                used[s] = true;
            }
        }
        Map<String, Integer> normalized = new HashMap<>();
        for (int s = h.size() - 1; s >= 0; s--) {
            normalized.put(normalize(h.get(s)), s);
        }
        for (int i = 0; i < t.size(); i++) {
            if (sources[i] >= 0) {
                continue;
            }
            String key = normalize(t.get(i));
            for (int s = 0; s < h.size(); s++) {
                if (!used[s] && !key.isEmpty() && normalize(h.get(s)).equals(key)) {
                    sources[i] = s;
                    used[s] = true;
                    break;
                }
            }
        }
        return new CsvImportPlan(h, t, sources);
    }

    /**
     * Il piano per una tabella nuova con le stesse colonne del CSV, nello stesso ordine.
     *
     * @param header l'intestazione del CSV, che dà anche i nomi delle colonne
     * @return il piano
     */
    public static CsvImportPlan identity(List<String> header) {
        List<String> h = List.copyOf(header);
        int[] sources = new int[h.size()];
        Arrays.setAll(sources, i -> i);
        return new CsvImportPlan(h, h, sources);
    }

    /**
     * Un nome ridotto alla forma confrontabile: minuscolo, senza accenti e senza ciò che non è
     * lettera o cifra. {@code "Data Nascita"}, {@code "data_nascita"} e {@code "DataNascità"}
     * diventano tutti {@code "datanascita"}.
     *
     * @param name il nome
     * @return la forma normalizzata
     */
    public static String normalize(String name) {
        String decomposed = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD);
        StringBuilder b = new StringBuilder(decomposed.length());
        decomposed.codePoints()
                .filter(Character::isLetterOrDigit)
                .map(Character::toLowerCase)
                .forEach(b::appendCodePoint);
        return b.toString().toLowerCase(Locale.ROOT);
    }

    /**
     * L'intestazione del CSV.
     *
     * @return i nomi delle colonne del CSV
     */
    public List<String> header() {
        return header;
    }

    /**
     * Le colonne della tabella di destinazione.
     *
     * @return tutte le colonne, anche quelle senza sorgente
     */
    public List<String> targetColumns() {
        return targets;
    }

    /**
     * La colonna del CSV che riempie una colonna di destinazione.
     *
     * @param targetIndex indice in {@link #targetColumns()}
     * @return indice in {@link #header()}, o -1 se la colonna non riceve nulla
     */
    public int sourceOf(int targetIndex) {
        return sources[targetIndex];
    }

    /**
     * Copia del piano con un'altra sorgente per una colonna di destinazione. Se la colonna del
     * CSV era già usata da un'altra destinazione, quella resta senza sorgente.
     *
     * @param targetIndex indice in {@link #targetColumns()}
     * @param sourceIndex indice in {@link #header()}, o -1 per nessuna sorgente
     * @return il piano cambiato
     */
    public CsvImportPlan withSource(int targetIndex, int sourceIndex) {
        Objects.checkIndex(targetIndex, targets.size());
        if (sourceIndex < -1 || sourceIndex >= header.size()) {
            throw new IndexOutOfBoundsException("colonna del CSV inesistente: " + sourceIndex);
        }
        int[] copy = sources.clone();
        if (sourceIndex >= 0) {
            for (int i = 0; i < copy.length; i++) {
                if (copy[i] == sourceIndex) {
                    copy[i] = -1;
                }
            }
        }
        copy[targetIndex] = sourceIndex;
        return new CsvImportPlan(header, targets, copy);
    }

    /**
     * Le colonne di destinazione che ricevono un valore: sono le colonne dell'{@code INSERT}, e
     * l'ordine dei valori di ogni riga convertita.
     *
     * @return le colonne con una sorgente, nell'ordine di {@link #targetColumns()}
     */
    public List<String> mappedTargets() {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < targets.size(); i++) {
            if (sources[i] >= 0) {
                out.add(targets.get(i));
            }
        }
        return out;
    }

    /**
     * Le colonne del CSV che non vanno da nessuna parte.
     *
     * @return i loro nomi, nell'ordine del CSV
     */
    public List<String> unusedSources() {
        boolean[] used = new boolean[header.size()];
        for (int s : sources) {
            if (s >= 0) {
                used[s] = true;
            }
        }
        List<String> out = new ArrayList<>();
        for (int s = 0; s < header.size(); s++) {
            if (!used[s]) {
                out.add(header.get(s));
            }
        }
        return out;
    }

    /**
     * Converte le righe del file (CSV, Excel, JSON), dopo l'intestazione, nei valori da inserire.
     *
     * @param reader il lettore, già oltre l'intestazione; il chiamante lo chiude
     * @param types un tipo per ogni colonna di {@link #targetColumns()}; quelli delle colonne
     *     senza sorgente non contano
     * @param options le opzioni
     * @return le righe convertite, con i valori nell'ordine di {@link #mappedTargets()}
     * @throws IllegalArgumentException se i tipi non sono tanti quante le colonne di
     *     destinazione
     */
    public ConvertedRows convert(RecordReader reader, List<ImportType> types, ImportOptions options) {
        if (types.size() != targets.size()) {
            throw new IllegalArgumentException(
                    "servono " + targets.size() + " tipi, uno per colonna di destinazione: " + types.size());
        }
        List<Integer> sourceList = new ArrayList<>();
        List<ImportType> typeList = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < targets.size(); i++) {
            if (sources[i] >= 0) {
                sourceList.add(sources[i]);
                typeList.add(Objects.requireNonNull(types.get(i), "tipo"));
                names.add(targets.get(i));
            }
        }
        return new ConvertedRows(reader, sourceList, typeList, names, options);
    }
}
