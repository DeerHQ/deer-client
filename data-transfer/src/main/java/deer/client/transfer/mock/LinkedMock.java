package deer.client.transfer.mock;

import deer.client.core.Environment;
import deer.client.db.IndexDef;
import deer.client.db.TableInfo;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * I dati di prova per più tabelle collegate: quante righe per tabella, in proporzione fra padre e figlia, e un
 * progetto da salvare. Con lo stesso seme, lo stesso progetto e le stesse tabelle di partenza le righe sono le stesse.
 *
 * @param seed il seme
 * @param language la lingua di nomi e città
 * @param entries le tabelle, con le loro quantità
 * @param generators i generatori scelti a mano, per {@link #key}
 */
public record LinkedMock(long seed, String language, List<Entry> entries, Map<String, GeneratorSpec> generators) {

    public LinkedMock(long seed, String language, List<Entry> entries) {
        this(seed, language, entries, Map.of());
    }

    public static String key(String table, String column) {
        return table + "\n" + column;
    }

    /**
     * Quante righe per una tabella.
     *
     * @param table il nome qualificato
     * @param rows le righe, se non c'è un padre
     * @param parent la tabella padre a cui è proporzionata, vuota se non c'è
     * @param ratio quante righe per ogni riga del padre
     */
    public record Entry(String table, long rows, String parent, BigDecimal ratio) {
        /** Controlla i limiti. */
        public Entry {
            parent = parent == null ? "" : parent;
            ratio = ratio == null ? BigDecimal.ONE : ratio;
            if (rows < 0 || ratio.signum() < 0) {
                throw new IllegalArgumentException(table);
            }
        }
    }

    /** Il limite di righe per tabella. */
    public static final long MAX_ROWS = 1_000_000;

    /** Copia l'elenco. */
    public LinkedMock {
        entries = List.copyOf(entries);
        generators = Map.copyOf(generators);
    }

    /** La generazione su un ambiente di produzione è sempre vietata. */
    public static boolean allowed(Environment environment) {
        return environment != Environment.PROD;
    }

    /**
     * Le righe di ogni tabella, nell'ordine del progetto.
     *
     * @throws IllegalArgumentException se un padre manca, le proporzioni si chiudono in cerchio o le righe sono troppe
     */
    public Map<String, Long> counts() {
        Map<String, Entry> byName = new LinkedHashMap<>();
        entries.forEach(e -> byName.put(e.table(), e));
        Map<String, Long> out = new LinkedHashMap<>();
        entries.forEach(e -> out.put(e.table(), count(e, byName, new HashSet<>())));
        return out;
    }

    private static long count(Entry e, Map<String, Entry> byName, Set<String> path) {
        long n = e.rows();
        if (!e.parent().isEmpty()) {
            Entry parent = byName.get(e.parent());
            if (parent == null || !path.add(e.table())) {
                throw new IllegalArgumentException(e.table() + " → " + e.parent());
            }
            n = e.ratio().multiply(BigDecimal.valueOf(count(parent, byName, path)))
                    .setScale(0, RoundingMode.HALF_UP).min(BigDecimal.valueOf(MAX_ROWS + 1)).longValue();
        }
        if (n > MAX_ROWS) {
            throw new IllegalArgumentException(e.table() + ": " + n);
        }
        return n;
    }

    /**
     * Le righe di una tabella. Le chiavi e gli indici unici di più colonne non si ripetono: le righe che li
     * ripeterebbero si scartano.
     *
     * @param plan i generatori delle colonne
     * @param parents le chiavi delle tabelle puntate
     * @param seed il seme del progetto; ogni tabella ne ricava il suo dal nome
     * @throws IllegalArgumentException se non si trovano abbastanza righe diverse
     */
    public static Rows rows(TableInfo table, List<MockColumn> plan, List<ParentKeys> parents, long seed, long count) {
        List<List<String>> uniques = new ArrayList<>();
        if (table.primaryKey().size() > 0) {
            uniques.add(table.primaryKey());
        }
        table.indexes().stream().filter(IndexDef::unique).map(IndexDef::columns).forEach(uniques::add);
        List<MockColumn> columns = new ArrayList<>(plan);
        for (int i = 0; i < columns.size(); i++) {
            MockColumn c = columns.get(i);
            if (uniques.stream().anyMatch(u -> u.size() == 1 && u.getFirst().equalsIgnoreCase(c.name()))
                    && c.spec().kind() != GeneratorKind.SKIP) {
                columns.set(i, c.withSpec(c.spec().withUnique(true)));
            }
        }
        boolean composite = uniques.stream().anyMatch(u -> u.size() > 1);
        long attempts = composite ? count * 20 + 100 : count;
        MockDataGenerator g = new MockDataGenerator(columns, parents,
                seed * 31 + table.table().name().toLowerCase(Locale.ROOT).hashCode(), attempts);
        List<String> names = g.columnNames();
        List<int[]> keys = new ArrayList<>();
        for (List<String> u : uniques) {
            int[] at = u.stream().mapToInt(n -> {
                for (int i = 0; i < names.size(); i++) {
                    if (names.get(i).equalsIgnoreCase(n)) {
                        return i;
                    }
                }
                return -1;
            }).toArray();
            if (at.length > 1 && java.util.Arrays.stream(at).allMatch(i -> i >= 0)) {
                keys.add(at);
            }
        }
        List<Set<List<Object>>> seen = keys.stream().map(k -> (Set<List<Object>>) new HashSet<List<Object>>()).toList();
        List<List<Object>> out = new ArrayList<>();
        while (out.size() < count && g.hasNext()) {
            List<Object> row = g.next();
            List<List<Object>> tuples = keys.stream()
                    .map(k -> java.util.Arrays.stream(k).mapToObj(row::get).toList()).toList();
            boolean repeated = false;
            for (int i = 0; i < tuples.size(); i++) {
                repeated |= seen.get(i).contains(tuples.get(i));
            }
            if (!repeated) {
                for (int i = 0; i < tuples.size(); i++) {
                    seen.get(i).add(tuples.get(i));
                }
                out.add(row);
            }
        }
        if (out.size() < count) {
            throw new IllegalArgumentException(table.table().qualifiedName() + ": " + out.size() + " / " + count);
        }
        return new Rows(g.columns(), out);
    }

    /**
     * Righe generate.
     *
     * @param columns le colonne scritte
     * @param values le righe
     */
    public record Rows(List<MockColumn> columns, List<List<Object>> values) {}

    /** Scrive il progetto. */
    public void save(Writer out) throws IOException {
        Properties p = new Properties();
        p.setProperty("seed", Long.toString(seed));
        p.setProperty("language", language);
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            p.setProperty("table." + i, e.table());
            p.setProperty("rows." + i, Long.toString(e.rows()));
            p.setProperty("parent." + i, e.parent());
            p.setProperty("ratio." + i, e.ratio().toPlainString());
        }
        int n = 0;
        for (var e : new java.util.TreeMap<>(generators).entrySet()) {
            GeneratorSpec g = e.getValue();
            p.setProperty("gen." + n, e.getKey());
            p.setProperty("gen." + n++ + ".spec", String.join("\u0001", g.kind().name(), g.from(), g.to(),
                    Integer.toString(g.step()), g.values(), g.pattern(), g.language(),
                    Integer.toString(g.nullPercent()), Boolean.toString(g.unique())));
        }
        p.store(out, "Deer Client");
    }

    /**
     * Rilegge un progetto salvato.
     *
     * @throws IllegalArgumentException se il file non è un progetto
     */
    public static LinkedMock load(Reader in) throws IOException {
        Properties p = new Properties();
        p.load(in);
        if (p.getProperty("seed") == null) {
            throw new IllegalArgumentException("seed");
        }
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; p.getProperty("table." + i) != null; i++) {
            entries.add(new Entry(p.getProperty("table." + i), Long.parseLong(p.getProperty("rows." + i, "0")),
                    p.getProperty("parent." + i, ""), new BigDecimal(p.getProperty("ratio." + i, "1"))));
        }
        Map<String, GeneratorSpec> generators = new java.util.HashMap<>();
        for (int i = 0; p.getProperty("gen." + i) != null; i++) {
            String[] f = p.getProperty("gen." + i + ".spec", "").split("\u0001", -1);
            if (f.length == 9) {
                generators.put(p.getProperty("gen." + i), new GeneratorSpec(GeneratorKind.valueOf(f[0]), f[1], f[2],
                        Integer.parseInt(f[3]), f[4], f[5], f[6], Integer.parseInt(f[7]),
                        Boolean.parseBoolean(f[8])));
            }
        }
        return new LinkedMock(Long.parseLong(p.getProperty("seed")), p.getProperty("language", "it"), entries,
                generators);
    }
}
