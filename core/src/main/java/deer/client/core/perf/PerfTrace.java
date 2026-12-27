package deer.client.core.perf;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Il registro delle fasi di un'esecuzione, dall'input al primo frame.
 *
 * <p>Ogni esecuzione ha un identificativo ({@link #begin}) che passa
 * dall'interfaccia alla sessione e ritorno; ogni fase è un istante
 * {@link System#nanoTime()} scritto con {@link #mark} in un buffer ad anello
 * preallocato. Spento ({@code deerclient.perf=off}, il valore di norma),
 * {@link #begin} restituisce 0 e {@link #mark} non fa nulla. Acceso, scrivere
 * una fase non alloca e non prende lock: si può chiamare dal thread JavaFX.
 *
 * <p>Il registro non conserva testo SQL, valori né URL: di un'istruzione
 * tiene solo l'impronta e la prima parola chiave ({@link #describe}).
 */
public final class PerfTrace {
    /** Come è acceso il registro. */
    public enum Mode {
        /** Spento: nessun evento. */
        OFF,
        /** Fasi nel buffer ad anello. */
        ON,
        /** Fasi nel buffer e come eventi JFR ({@code deer.client.ExecutionPhase}). */
        JFR;

        /** Il modo scritto in {@code deerclient.perf}; spento se manca o non si riconosce. */
        public static Mode parse(String value) {
            if (value == null) {
                return OFF;
            }
            return switch (value.strip().toLowerCase(Locale.ROOT)) {
                case "on", "true", "1" -> ON;
                case "jfr" -> JFR;
                default -> OFF;
            };
        }
    }

    /** Da dove parte un'esecuzione. */
    public enum Source {
        /** L'editor SQL. */
        EDITOR("editor"),
        /** La scheda Dati di una tabella («Applica», «Aggiorna», ordinamento). */
        DATA("dati"),
        /** Una pagina successiva di un risultato. */
        FETCH("pagina");

        private final String label;

        Source(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** La proprietà di sistema che accende il registro. */
    public static final String PROPERTY = "deerclient.perf";

    /** Quanti eventi tiene il buffer: con ~20 fasi per esecuzione, le ultime ~3.000 esecuzioni. */
    static final int CAPACITY = 1 << 16;

    /** Quante descrizioni di esecuzione tiene la memoria. */
    private static final int MAX_DESCRIPTIONS = 4096;

    private static final PhaseRing RING = new PhaseRing(CAPACITY);
    private static final AtomicLong NEXT = new AtomicLong();
    private static final Map<Long, Info> INFO = new ConcurrentHashMap<>();
    private static volatile Mode mode = Mode.parse(System.getProperty(PROPERTY));

    /** Che cosa si sa di un'esecuzione oltre alle fasi. */
    private record Info(Source source, long wallMillis, String sqlHash, String firstWord) {
        Info withSql(String hash, String word) {
            return new Info(source, wallMillis, hash, word);
        }
    }

    private PerfTrace() {}

    /** Il modo corrente. */
    public static Mode mode() {
        return mode;
    }

    /** Vero se il registro è acceso. */
    public static boolean enabled() {
        return mode != Mode.OFF;
    }

    /** Cambia il modo: per i test e per chi accende il registro mentre l'app gira. */
    public static void setMode(Mode newMode) {
        mode = newMode == null ? Mode.OFF : newMode;
    }

    /**
     * Comincia un'esecuzione: le dà un identificativo e scrive la fase
     * {@link Phase#INPUT}, con l'ora di parete per confrontarla con il server.
     *
     * @return l'identificativo, o 0 se il registro è spento
     */
    public static long begin(Source source) {
        if (mode == Mode.OFF) {
            return 0;
        }
        long id = NEXT.incrementAndGet();
        long wall = System.currentTimeMillis();
        if (INFO.size() >= MAX_DESCRIPTIONS) {
            INFO.keySet().removeIf(k -> k < id - MAX_DESCRIPTIONS / 2);
        }
        INFO.put(id, new Info(source, wall, null, null));
        mark(id, Phase.INPUT, wall);
        return id;
    }

    /** Scrive una fase dell'esecuzione {@code id}. Con id 0 o registro spento non fa nulla. */
    public static void mark(long id, Phase phase) {
        mark(id, phase, 0);
    }

    /** Scrive una fase con un valore (per {@link Phase#CONVERSION} i ns spesi). */
    public static void mark(long id, Phase phase, long value) {
        if (id == 0) {
            return;
        }
        Mode m = mode;
        if (m == Mode.OFF) {
            return;
        }
        RING.add(id, phase, System.nanoTime(), value);
        if (m == Mode.JFR) {
            PhaseEvent.emit(id, phase, value);
        }
    }

    /**
     * Annota l'istruzione di un'esecuzione senza conservarne il testo:
     * l'impronta SHA-256 (12 cifre) e la prima parola chiave.
     */
    public static void describe(long id, String sql) {
        if (id == 0 || mode == Mode.OFF || sql == null) {
            return;
        }
        INFO.computeIfPresent(id, (k, info) -> info.withSql(hash(sql), firstWord(sql)));
    }

    /** Svuota il registro. */
    public static void reset() {
        RING.clear();
        INFO.clear();
    }

    // ------------------------------------------------------------ lettura

    /**
     * Un'esecuzione letta dal registro: le fasi in ordine di tempo.
     *
     * @param originNanos il {@link System#nanoTime()} del primo evento, per
     *     confrontarlo con un istante preso fuori dal registro (per esempio
     *     l'evento di tastiera che ha chiesto l'esecuzione)
     */
    public record Execution(long id, String source, Instant wallStart, String sqlHash, String firstWord,
            List<Step> steps, long originNanos) {
        /** L'istante di una fase, in ns dal primo evento dell'esecuzione. */
        public record Step(Phase phase, long offsetNanos, long value) {}

        /** Un'esecuzione senza l'istante assoluto del primo evento. */
        public Execution(long id, String source, Instant wallStart, String sqlHash, String firstWord,
                List<Step> steps) {
            this(id, source, wallStart, sqlHash, firstWord, steps, 0);
        }

        /** L'istante di una fase in ns dal primo evento, o -1 se l'esecuzione non ce l'ha. */
        public long offset(Phase phase) {
            for (Step s : steps) {
                if (s.phase() == phase) {
                    return s.offsetNanos();
                }
            }
            return -1;
        }

        /** Vero se l'esecuzione ha la fase. */
        public boolean has(Phase phase) {
            return steps.stream().anyMatch(s -> s.phase() == phase);
        }

        /** Le fasi in ordine. */
        public List<Phase> phases() {
            return steps.stream().map(Step::phase).toList();
        }
    }

    /** Le esecuzioni con almeno un evento negli ultimi {@code window}, dalla più vecchia. */
    public static List<Execution> recent(Duration window) {
        long since = System.nanoTime() - window.toNanos();
        Map<Long, List<PhaseRing.Entry>> byId = new LinkedHashMap<>();
        for (PhaseRing.Entry e : RING.snapshot()) {
            byId.computeIfAbsent(e.execution(), k -> new ArrayList<>()).add(e);
        }
        List<Execution> out = new ArrayList<>();
        for (var group : byId.entrySet()) {
            List<PhaseRing.Entry> events = group.getValue();
            events.sort((a, b) -> a.nanos() != b.nanos() ? Long.compare(a.nanos(), b.nanos())
                    : Long.compare(a.sequence(), b.sequence()));
            if (events.getLast().nanos() < since) {
                continue;
            }
            long origin = events.getFirst().nanos();
            List<Execution.Step> steps = new ArrayList<>(events.size());
            for (PhaseRing.Entry e : events) {
                steps.add(new Execution.Step(e.phase(), e.nanos() - origin, e.value()));
            }
            Info info = INFO.get(group.getKey());
            out.add(new Execution(group.getKey(), info == null ? null : info.source().label(),
                    info == null ? null : Instant.ofEpochMilli(info.wallMillis()),
                    info == null ? null : info.sqlHash(), info == null ? null : info.firstWord(),
                    List.copyOf(steps), origin));
        }
        return out;
    }

    /** Le statistiche di una fase, in millisecondi. */
    public record Stats(String phase, int n, double p50, double p95, double p99, double min, double max) {}

    /**
     * Il riepilogo per fase: per ogni fase la durata dall'evento precedente
     * della stessa esecuzione (per la conversione il tempo speso), più il
     * totale dall'input all'ultimo evento.
     */
    public static List<Stats> summary(List<Execution> executions) {
        Map<String, List<Long>> samples = new LinkedHashMap<>();
        for (Phase p : Phase.values()) {
            samples.put(p.label(), new ArrayList<>());
        }
        List<Long> totals = new ArrayList<>();
        for (Execution e : executions) {
            long previous = 0;
            for (Execution.Step s : e.steps()) {
                if (s.phase() == Phase.INPUT) {
                    previous = s.offsetNanos();
                    continue;
                }
                if (s.phase().isDuration()) {
                    samples.get(s.phase().label()).add(s.value());
                    continue;
                }
                samples.get(s.phase().label()).add(s.offsetNanos() - previous);
                previous = s.offsetNanos();
            }
            if (e.has(Phase.INPUT) && e.steps().size() > 1) {
                totals.add(e.steps().getLast().offsetNanos());
            }
        }
        List<Stats> out = new ArrayList<>();
        for (var entry : samples.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                out.add(stats(entry.getKey(), entry.getValue()));
            }
        }
        if (!totals.isEmpty()) {
            out.add(stats("totale", totals));
        }
        return out;
    }

    private static Stats stats(String phase, List<Long> nanos) {
        long[] v = nanos.stream().mapToLong(Long::longValue).sorted().toArray();
        return new Stats(phase, v.length, ms(percentile(v, 50)), ms(percentile(v, 95)), ms(percentile(v, 99)),
                ms(v[0]), ms(v[v.length - 1]));
    }

    /** Il percentile con il metodo del rango più vicino. */
    static long percentile(long[] sorted, int p) {
        int rank = (int) Math.ceil(p / 100.0 * sorted.length);
        return sorted[Math.max(0, Math.min(sorted.length - 1, rank - 1))];
    }

    private static double ms(long nanos) {
        return Math.round(nanos / 1_000.0) / 1_000.0;
    }

    /**
     * Le esecuzioni dell'ultimo {@code window} e il loro riepilogo, in JSON.
     * Contiene solo identificativi, fasi, tempi, impronte e prime parole:
     * mai testo SQL, valori o URL di connessione.
     */
    public static String exportJson(Duration window) {
        List<Execution> executions = recent(window);
        ObjectMapper json = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        ObjectNode root = json.createObjectNode();
        root.put("created", Instant.now().toString());
        root.put("mode", mode.name().toLowerCase(Locale.ROOT));
        root.put("windowSeconds", window.toSeconds());
        ArrayNode list = root.putArray("executions");
        for (Execution e : executions) {
            ObjectNode node = list.addObject();
            node.put("id", e.id());
            node.put("source", e.source());
            node.put("wallStart", e.wallStart() == null ? null : e.wallStart().toString());
            node.put("sqlHash", e.sqlHash());
            node.put("firstWord", e.firstWord());
            ArrayNode steps = node.putArray("phases");
            for (Execution.Step s : e.steps()) {
                ObjectNode step = steps.addObject();
                step.put("phase", s.phase().label());
                step.put("ms", ms(s.offsetNanos()));
                if (s.phase().isDuration()) {
                    step.put("spentMs", ms(s.value()));
                }
            }
        }
        ArrayNode summary = root.putArray("summary");
        for (Stats s : summary(executions)) {
            ObjectNode node = summary.addObject();
            node.put("phase", s.phase());
            node.put("n", s.n());
            node.put("p50", s.p50());
            node.put("p95", s.p95());
            node.put("p99", s.p99());
            node.put("min", s.min());
            node.put("max", s.max());
        }
        try {
            return json.writeValueAsString(root);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Il riepilogo come tabella di testo, per i log e i rapporti. */
    public static String summaryText(List<Execution> executions) {
        StringBuilder out = new StringBuilder(String.format(Locale.ROOT, "%-16s %6s %9s %9s %9s %9s %9s%n",
                "fase", "n", "p50 ms", "p95 ms", "p99 ms", "min ms", "max ms"));
        for (Stats s : summary(executions)) {
            out.append(String.format(Locale.ROOT, "%-16s %6d %9.3f %9.3f %9.3f %9.3f %9.3f%n", s.phase(), s.n(),
                    s.p50(), s.p95(), s.p99(), s.min(), s.max()));
        }
        return out.toString();
    }

    // ------------------------------------------------------------ istruzioni

    static String hash(String sql) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sql.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 6);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * La prima parola dell'istruzione, dopo spazi e commenti, in maiuscolo, se
     * è fatta solo di lettere (una parola chiave); altrimenti {@code "?"}.
     */
    static String firstWord(String sql) {
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c) || c == '(') {
                i++;
            } else if (sql.startsWith("--", i)) {
                int end = sql.indexOf('\n', i);
                i = end < 0 ? n : end + 1;
            } else if (sql.startsWith("/*", i)) {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else {
                break;
            }
        }
        int start = i;
        while (i < n && i - start < 16 && isAsciiLetter(sql.charAt(i))) {
            i++;
        }
        boolean word = i > start && (i == n || !Character.isLetterOrDigit(sql.charAt(i)) && sql.charAt(i) != '_');
        return word ? sql.substring(start, i).toUpperCase(Locale.ROOT) : "?";
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }
}
