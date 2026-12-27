package deer.client.app.filerule;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * La regola delle prove dell'interfaccia: il thread JavaFX non accede ai
 * file. Raccoglie le operazioni che {@link FileRuleAgent} vede su quel thread,
 * ognuna con il suo punto, e le confronta con l'elenco dei punti noti. Il punto
 * è il metodo della prima finestra o vista che, risalendo lo stack, ha portato
 * all'accesso: non il servizio che apre il file, che tante finestre condividono. Di un file non tiene né il percorso né il
 * contenuto. Che cosa non vede: ARCHITECTURE.md.
 */
public final class FileRule {
    /** La mette il task {@code uiSmoke}: il modo della prova. Senza, la regola è spenta. */
    public static final String PROPERTY = "deerclient.filerule";
    /** La cartella dove le corse annotano le voci viste, per trovare quelle superate. */
    static final String SEEN_PROPERTY = "deerclient.filerule.seen";
    static final String KNOWN_RESOURCE = "/file-sul-thread-grafico.txt";
    /** I modi di uiSmoke che la CI lancia: solo con tutti si può dire che una voce non si vede più. */
    static final List<String> CI_MODES = List.of("query", "bottoni", "salvataggi", "cambio-workspace",
            "attesa-completamento", "griglia", "sessione-lunga", "spazi-fermi", "finestre-ferme", "export-fermi",
            "assistente-fermo", "transazione-scheda", "chiusura", "connessione-in-uso", "riapertura", "finestre-sql",
            "simulazione-interna");
    private static final String FX_THREAD = "JavaFX Application Thread";
    /**
     * Metodi dell'app che la prova chiama al suo posto, e che l'app vera fa dal
     * thread JavaFX ({@code DeerClientApp#stop}): contano anche se non sono di una finestra.
     */
    static final Set<String> APP_CALLS = Set.of("deer.client.app.AppContext#close");

    /** Le classi che l'agente modifica: tra queste, la più vicina al chiamante dà il nome all'operazione. */
    private static final Set<String> OPERATIONS = Set.of("java.nio.file.Files", "java.io.File",
            "java.io.FileInputStream", "java.io.FileOutputStream", "java.io.RandomAccessFile",
            "java.nio.channels.FileChannel", "java.nio.channels.AsynchronousFileChannel",
            "sun.nio.ch.FileChannelImpl", "sun.nio.fs.UnixPath", "sun.nio.fs.WindowsPath");

    /**
     * Chi, tra l'operazione e il codice dell'app, legge per conto proprio:
     * caricamento di classi, risorse e librerie, caratteri. logback è fuori
     * perché controlla la dimensione del file di log solo ogni tanto.
     */
    private static final List<String> OWN_READS = List.of("java.lang.ClassLoader", "java.net.URLClassLoader",
            "java.security.SecureClassLoader", "jdk.internal.loader.", "sun.font.", "com.sun.javafx.font.",
            "ch.qos.logback.");

    private static final List<String> PLATFORM = List.of("java.", "javax.", "jdk.", "sun.", "com.sun.", "javafx.");

    private static final Pattern ISSUE = Pattern.compile("#\\d+");

    /** Tipi di finestre, viste e controlli di JavaFX; {@code scene.input} no, lo usa anche chi non disegna. */
    private static final Pattern WINDOW_TYPES = Pattern.compile("javafx/(stage/|scene/(?!input/))");

    /** Vero per le classi che, con quella che le contiene, nominano un tipo di finestra. */
    private static final ClassValue<Boolean> WINDOW = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            for (Class<?> c = type; c != null; c = c.getEnclosingClass()) {
                if (namesWindow(c)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean namesWindow(Class<?> type) {
            try (InputStream in = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
                if (in == null) {
                    return false;
                }
                for (PoolEntry entry : ClassFile.of().parse(in.readAllBytes()).constantPool()) {
                    if (entry instanceof Utf8Entry text && WINDOW_TYPES.matcher(text.stringValue()).find()) {
                        return true;
                    }
                }
                return false;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    };

    /** Un'operazione (per esempio {@code Files.exists}) e il punto ({@code classe#metodo}). */
    record Access(String operation, String point) {
        @Override
        public String toString() {
            return operation + " " + point;
        }
    }

    /** Un accesso e, per chi lo deve correggere, il metodo dell'app che lo fa. */
    private record Hit(Access access, String from) {}

    private static FileRule active;

    private final String thread;
    private final Predicate<Class<?>> production;
    private final Predicate<Class<?>> relay;
    private final Predicate<Class<?>> driver;
    private final Set<String> appCalls;
    private final List<String> own;
    private final Set<Access> seen = new LinkedHashSet<>();
    private final Set<Access> known;
    private final StackWalker walker = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    /** Ciò che la raccolta legge a sua volta (classi da caricare) non si conta. */
    private boolean busy;

    /**
     * @param thread il nome del thread sorvegliato
     * @param production quali classi sono dell'app
     * @param relay quali classi eseguono callback scritte altrove, come {@code Fx}
     * @param driver quali classi pilotano la prova: ciò che chiamano da sé, fuori dalle finestre, è loro
     * @param appCalls i punti che contano anche se li chiama la prova
     */
    FileRule(String thread, Predicate<Class<?>> production, Predicate<Class<?>> relay,
            Predicate<Class<?>> driver, Set<String> appCalls) {
        this.thread = thread;
        this.production = production;
        this.relay = relay;
        this.driver = driver;
        this.appCalls = appCalls;
        this.known = known().keySet();
        // Il JDK e il class path: classi, jar, risorse, dati dei fusi e certificati.
        this.own = Stream.concat(Stream.of(System.getProperty("java.home")),
                        Stream.of(System.getProperty("java.class.path").split(File.pathSeparator)))
                .filter(s -> !s.isBlank()).map(s -> new File(s).getAbsolutePath()).toList();
    }

    /**
     * Comincia a sorvegliare il thread JavaFX, se il task lo chiede. Si chiama
     * quando la prova ha finito di preparare ciò che l'app vera fa altrove.
     */
    public static void start() {
        if (System.getProperty(PROPERTY) == null || active != null) {
            return;
        }
        active = new FileRule(FX_THREAD, FileRule::isProduction,
                type -> type.getName().equals("deer.client.app.Fx"), type -> !isProduction(type), APP_CALLS);
        active.install();
    }

    /**
     * Stampa il conto. Le righe {@code SMOKE-FILE nuovo|noto <operazione> <punto>}
     * escono già quando il punto si vede, così restano anche se la prova si
     * interrompe.
     *
     * @return quanti punti non sono nell'elenco: se non è zero, la prova fallisce
     */
    public static int report() {
        if (active == null) {
            return 0;
        }
        FileHook.sink = null;
        List<Access> found = active.found();
        List<Access> added = unknown(found, active.known);
        System.out.println("SMOKE file_dal_thread_grafico nuovi=" + added.size() + " noti="
                + (found.size() - added.size()));
        if (!added.isEmpty()) {
            System.out.println("SMOKE-FILE il thread JavaFX accede a file in punti non in elenco: vedi "
                    + "CONTRIBUTING.md, «Se la prova dice che il thread JavaFX accede a un file»");
        }
        String dir = System.getProperty(SEEN_PROPERTY);
        if (dir != null) {
            reportStale(Path.of(dir), System.getProperty(PROPERTY), found, active.known);
        }
        return added.size();
    }

    void install() {
        if (!FileHook.installed) {
            throw new IllegalStateException("Regola dei file accesa senza il suo agente Java");
        }
        FileHook.sink = this::accept;
    }

    void remove() {
        FileHook.sink = null;
    }

    List<Access> found() {
        return List.copyOf(seen);
    }

    static List<Access> unknown(List<Access> found, Set<Access> known) {
        return found.stream().filter(a -> !known.contains(a)).toList();
    }

    static boolean isProduction(Class<?> type) {
        // Le classi delle prove stanno tutte nella cartella di questa.
        return !Objects.equals(location(type), location(FileRule.class));
    }

    private static String location(Class<?> type) {
        CodeSource source = type.getProtectionDomain().getCodeSource();
        URL url = source == null ? null : source.getLocation();
        return url == null ? null : url.toExternalForm();
    }

    private void accept(Object target) {
        if (!Thread.currentThread().getName().equals(thread) || busy) {
            return;
        }
        busy = true;
        try {
            Hit hit = walker.walk(frames -> caller(frames.iterator()));
            if (hit != null && !ownFile(target) && seen.add(hit.access())) {
                System.out.println("SMOKE-FILE " + (known.contains(hit.access()) ? "noto " : "nuovo ") + hit.access());
                if (!hit.from().equals(hit.access().point())) {
                    System.out.println("SMOKE-FILE   l'accesso è in " + hit.from());
                }
            }
        } finally {
            busy = false;
        }
    }

    /**
     * L'accesso, se il codice più vicino che non è del JDK né di una libreria è
     * dell'app. Da lì si risale fino alla prima finestra; senza, resta il metodo
     * dell'app più in alto. Ciò che sta sopra una classe delle prove non conta.
     *
     * <p>Se la prova chiama da sé un metodo che non è di una finestra (salva una
     * connessione per prepararsi, rilegge un file per controllarlo), l'accesso è
     * suo e non dell'app. Vale solo per la chiamata diretta: con di mezzo una
     * finestra, il JDK o JavaFX (un pulsante premuto, una callback) conta.
     * Contano anche i metodi in {@link #APP_CALLS}.
     */
    private Hit caller(Iterator<StackWalker.StackFrame> frames) {
        String operation = null;
        StackWalker.StackFrame nearest = null;
        StackWalker.StackFrame highest = null;
        // Vero finché il chiamante del metodo più in alto è il frame che si sta per leggere.
        boolean direct = false;
        while (frames.hasNext()) {
            StackWalker.StackFrame frame = frames.next();
            Class<?> type = frame.getDeclaringClass();
            if (type == FileRule.class || type == FileHook.class) {
                continue;
            }
            String name = frame.getClassName();
            if (name.startsWith("deer.client.")) {
                if (!production.test(type)) {
                    if (direct && driver.test(type)
                            && !appCalls.contains(point(highest.getDeclaringClass(), highest.getMethodName()))) {
                        // Una finestra avrebbe già fermato la risalita.
                        return null;
                    }
                    break;
                }
                if (nearest != null && relay.test(type)) {
                    // Porta solo la callback di un altro: il punto è chi l'ha scritta.
                    direct = false;
                    continue;
                }
                nearest = nearest == null ? frame : nearest;
                highest = frame;
                direct = true;
                if (WINDOW.get(type)) {
                    break;
                }
            } else if (nearest != null) {
                direct = false;
            } else {
                if (OPERATIONS.contains(name)) {
                    operation = operation(name, frame.getMethodName());
                } else if (OWN_READS.stream().anyMatch(name::startsWith)
                        // L'inizializzazione di una classe del JDK o di JavaFX, una volta per JVM.
                        || frame.getMethodName().equals("<clinit>") && PLATFORM.stream().anyMatch(name::startsWith)) {
                    return null;
                }
            }
        }
        if (operation == null || highest == null) {
            return null;
        }
        return new Hit(new Access(operation, point(highest.getDeclaringClass(), highest.getMethodName())),
                point(nearest.getDeclaringClass(), nearest.getMethodName()));
    }

    private static String operation(String type, String method) {
        String simple = type.substring(type.lastIndexOf('.') + 1);
        if (simple.equals("FileChannelImpl")) {
            simple = "FileChannel";
        } else if (simple.equals("UnixPath") || simple.equals("WindowsPath")) {
            simple = "Path";
        }
        return simple + "." + (method.equals("<init>") ? "new" : method);
    }

    /**
     * Senza numeri di riga, di lambda e di classi anonime: cambiano a ogni
     * modifica. Una classe anonima o locale vale il metodo che la contiene.
     */
    static String point(Class<?> type, String method) {
        Class<?> owner = type;
        String name = method;
        while (owner.isAnonymousClass() || owner.isLocalClass()) {
            Method enclosing = owner.getEnclosingMethod();
            // Fuori da un metodo: un costruttore o l'inizializzazione di un campo.
            name = enclosing == null ? "<init>" : enclosing.getName();
            owner = owner.getEnclosingClass();
        }
        if (name.startsWith("lambda$")) {
            name = name.split("\\$")[1];
            name = name.equals("new") ? "<init>" : name.equals("static") ? "<clinit>" : name;
        }
        return owner.getName() + "#" + name;
    }

    private boolean ownFile(Object target) {
        if (!(target instanceof Path || target instanceof File || target instanceof String)) {
            return false;
        }
        String name = target.toString();
        // L'URL di una risorsa dentro un jar, preso per nome di file: JavaFX lo fa
        // con le immagini dei fogli di stile, per esempio le icone delle finestre di dialogo.
        if (name.startsWith("jar:")) {
            return true;
        }
        String path = new File(name).getAbsolutePath();
        return own.stream().anyMatch(root -> path.equals(root) || path.startsWith(root + File.separator));
    }

    /**
     * L'elenco dei punti noti: {@code <operazioni> <classe#metodo> #<issue>}, con
     * le operazioni separate da virgole e la issue come valore.
     */
    static Map<Access, String> parse(List<String> lines) {
        Map<Access, String> out = new LinkedHashMap<>();
        for (String raw : lines) {
            String line = raw.strip();
            if (line.isEmpty() || line.equals("#") || line.startsWith("# ")) {
                continue;
            }
            String[] parts = line.split("\\s+");
            if (parts.length != 3 || !parts[1].contains("#") || !ISSUE.matcher(parts[2]).matches()) {
                throw new IllegalArgumentException("Riga non valida nell'elenco dei punti noti: " + line);
            }
            for (String operation : parts[0].split(",", -1)) {
                if (operation.isEmpty()) {
                    throw new IllegalArgumentException("Riga non valida nell'elenco dei punti noti: " + line);
                }
                if (out.put(new Access(operation, parts[1]), parts[2]) != null) {
                    throw new IllegalArgumentException("Riga doppia nell'elenco dei punti noti: " + line);
                }
            }
        }
        return out;
    }

    static Map<Access, String> known() {
        try (InputStream in = Objects.requireNonNull(FileRule.class.getResourceAsStream(KNOWN_RESOURCE),
                KNOWN_RESOURCE)) {
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Ogni corsa annota in {@code dir/<modo>.txt} le voci note che ha visto.
     * Quando ci sono tutti i modi della CI, le voci mai viste sono da togliere.
     * È un avviso e non un errore: un punto può dipendere dai tempi.
     *
     * @return le voci mai viste, vuoto finché manca un modo
     */
    static List<Access> reportStale(Path dir, String mode, List<Access> found, Set<Access> known) {
        try {
            Files.createDirectories(dir);
            Files.write(dir.resolve(mode + ".txt"),
                    found.stream().filter(known::contains).map(Access::toString).toList(),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (!CI_MODES.stream().allMatch(m -> Files.exists(dir.resolve(m + ".txt")))) {
                return List.of();
            }
            Set<String> visited = new LinkedHashSet<>();
            for (String m : CI_MODES) {
                visited.addAll(Files.readAllLines(dir.resolve(m + ".txt")));
            }
            List<Access> stale = new ArrayList<>(known);
            stale.removeIf(a -> visited.contains(a.toString()));
            if (!stale.isEmpty()) {
                String list = stale.stream().map(Access::toString).collect(Collectors.joining("; "));
                stale.forEach(a -> System.out.println("SMOKE-FILE superata " + a));
                System.out.println("::warning title=Regola dei file::Voci dell'elenco mai viste: " + list);
            }
            return stale;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
