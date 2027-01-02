package deer.client.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * La policy dell'amministratore: restrizioni lette da un file
 * {@value #FILE} accanto all'applicazione installata o nella cartella di
 * configurazione. Senza file non c'è nessuna restrizione; con due file
 * valgono tutte le restrizioni di entrambi; un file che non si legge o non
 * rispetta il formato accende tutte le restrizioni (fail closed).
 *
 * <p>Il formato del file:
 *
 * <pre>{@code
 * {
 *   "format": 1,
 *   "readOnly": ["PROD", "UAT"],        // oppure true: tutte le connessioni
 *   "forbidExport": true,
 *   "forbidAiAssistant": true,
 *   "forbidPlugins": true,
 *   "forbidCatalogIndex": true,
 *   "forceConfirmations": true,
 *   "maxStatementSeconds": 300,         // durata massima di un'istruzione
 *   "allowProductionDebug": true,
 *   "forbidLicensedDiagnostics": true,
 *   "forbidAdminActions": true,
 *   "forbidExternalTools": true,
 *   "forbidUpdateCheck": true
 * }
 * }</pre>
 *
 * <p>Ogni campo è facoltativo. Un campo sconosciuto, un tipo sbagliato o un
 * ambiente che non esiste rendono il file non valido: un errore di battitura
 * non deve spegnere in silenzio una restrizione.
 *
 * @param readOnlyAll tutte le connessioni si aprono in sola lettura
 * @param readOnlyEnvironments gli ambienti le cui connessioni si aprono in sola lettura
 * @param forbidExport niente export dei dati su file né backup
 * @param forbidAiAssistant niente assistente AI
 * @param forbidPlugins niente plugin esterni: non si caricano e non si installano
 * @param forbidCatalogIndex niente copia locale del catalogo
 * @param forceConfirmations le conferme UAT/PROD non si possono spegnere
 * @param maxStatementSeconds la durata massima di un'istruzione, in secondi; 0 se la policy non la impone
 * @param allowProductionDebug il debug delle routine è permesso in PROD; senza, è spento
 * @param forbidLicensedDiagnostics niente statistiche del server che chiedono una licenza aggiuntiva
 * @param forbidAdminActions niente azioni amministrative sull'istanza (redo, database collegabili, repliche)
 * @param forbidSending niente invio di file per posta o SFTP
 * @param forbidExternalTools niente programmi esterni avviati dall'app
 * @param forbidUpdateCheck nessuna connessione di rete per cercare aggiornamenti
 * @param sources i file da cui viene la policy
 * @param errors i problemi trovati nei file, con il file davanti: non vuoto vuol dire tutte le
 *     restrizioni accese
 */
public record AdminPolicy(
        boolean readOnlyAll,
        Set<Environment> readOnlyEnvironments,
        boolean forbidExport,
        boolean forbidAiAssistant,
        boolean forbidPlugins,
        boolean forceConfirmations,
        int maxStatementSeconds,
        boolean forbidRestoreCopies,
        boolean allowProductionDebug,
        boolean forbidLicensedDiagnostics,
        boolean forbidAdminActions,
        List<String> sources,
        List<Explanation> errors,
        boolean forbidCatalogIndex,
        boolean forbidSending,
        boolean forbidExternalTools,
        boolean forbidUpdateCheck) {

    /** Senza il divieto di cercare aggiornamenti. */
    public AdminPolicy(boolean readOnlyAll, Set<Environment> readOnlyEnvironments, boolean forbidExport,
            boolean forbidAiAssistant, boolean forbidPlugins, boolean forceConfirmations, int maxStatementSeconds,
            boolean forbidRestoreCopies, boolean allowProductionDebug, boolean forbidLicensedDiagnostics,
            boolean forbidAdminActions, List<String> sources, List<Explanation> errors, boolean forbidCatalogIndex,
            boolean forbidSending, boolean forbidExternalTools) {
        this(readOnlyAll, readOnlyEnvironments, forbidExport, forbidAiAssistant, forbidPlugins, forceConfirmations,
                maxStatementSeconds, forbidRestoreCopies, allowProductionDebug, forbidLicensedDiagnostics,
                forbidAdminActions, sources, errors, forbidCatalogIndex, forbidSending, forbidExternalTools, false);
    }

    /** Senza il divieto degli strumenti esterni. */
    public AdminPolicy(boolean readOnlyAll, Set<Environment> readOnlyEnvironments, boolean forbidExport,
            boolean forbidAiAssistant, boolean forbidPlugins, boolean forceConfirmations, int maxStatementSeconds,
            boolean forbidRestoreCopies, boolean allowProductionDebug, boolean forbidLicensedDiagnostics,
            boolean forbidAdminActions, List<String> sources, List<Explanation> errors, boolean forbidCatalogIndex,
            boolean forbidSending) {
        this(readOnlyAll, readOnlyEnvironments, forbidExport, forbidAiAssistant, forbidPlugins, forceConfirmations,
                maxStatementSeconds, forbidRestoreCopies, allowProductionDebug, forbidLicensedDiagnostics,
                forbidAdminActions, sources, errors, forbidCatalogIndex, forbidSending, false);
    }

    /** Senza il divieto di invio. */
    public AdminPolicy(boolean readOnlyAll, Set<Environment> readOnlyEnvironments, boolean forbidExport,
            boolean forbidAiAssistant, boolean forbidPlugins, boolean forceConfirmations, int maxStatementSeconds,
            boolean forbidRestoreCopies, boolean allowProductionDebug, boolean forbidLicensedDiagnostics,
            boolean forbidAdminActions, List<String> sources, List<Explanation> errors, boolean forbidCatalogIndex) {
        this(readOnlyAll, readOnlyEnvironments, forbidExport, forbidAiAssistant, forbidPlugins, forceConfirmations,
                maxStatementSeconds, forbidRestoreCopies, allowProductionDebug, forbidLicensedDiagnostics,
                forbidAdminActions, sources, errors, forbidCatalogIndex, false);
    }

    /** Il nome del file della policy. */
    public static final String FILE = "policy.json";

    /** La versione più recente del formato che questa versione capisce. */
    public static final int FORMAT = 1;

    /** Nessuna restrizione: nessun file trovato. */
    public static final AdminPolicy NONE = new AdminPolicy(false, Set.of(), false, false, false, false, 0, false, false,
            false, false, List.of(), List.of(), false);

    /** La durata massima imposta quando il file della policy non si legge, in secondi. */
    public static final int LOCKED_STATEMENT_SECONDS = 300;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> FIELDS = Set.of("format", "readOnly", "forbidExport", "forbidAiAssistant",
            "forbidPlugins", "forceConfirmations", "maxStatementSeconds", "forbidRestoreCopies",
            "forbidCatalogIndex", "allowProductionDebug", "forbidLicensedDiagnostics", "forbidAdminActions",
            "forbidSending", "forbidExternalTools", "forbidUpdateCheck");

    public AdminPolicy {
        readOnlyEnvironments = readOnlyEnvironments == null || readOnlyEnvironments.isEmpty() ? Set.of()
                : Set.copyOf(EnumSet.copyOf(readOnlyEnvironments));
        sources = sources == null ? List.of() : List.copyOf(sources);
        errors = errors == null ? List.of() : List.copyOf(errors);
    }

    /** Una policy con le sole restrizioni di base. */
    public AdminPolicy(boolean readOnlyAll, Set<Environment> readOnlyEnvironments, boolean forbidExport,
            boolean forbidAiAssistant, boolean forbidPlugins, boolean forceConfirmations, List<String> sources,
            List<Explanation> errors) {
        this(readOnlyAll, readOnlyEnvironments, forbidExport, forbidAiAssistant, forbidPlugins, forceConfirmations,
                0, false, false, false, false, sources, errors, false);
    }

    /** Tutte le restrizioni accese, per un file che non si è potuto leggere. */
    public static AdminPolicy lockedDown(String source, Object error) {
        return new AdminPolicy(true, EnumSet.allOf(Environment.class), true, true, true, true,
                LOCKED_STATEMENT_SECONDS, true, false, true, true, List.of(source),
                List.of(Explanation.of(FileProblem.IN_FILE, source, error)), true, true, true, true);
    }

    /** Vero se almeno una restrizione è accesa. */
    public boolean restricts() {
        return readOnlyAll || !readOnlyEnvironments.isEmpty() || forbidExport || forbidAiAssistant || forbidPlugins
                || forceConfirmations || maxStatementSeconds > 0 || forbidRestoreCopies || forbidCatalogIndex
                || forbidLicensedDiagnostics || forbidAdminActions || forbidSending || forbidExternalTools || forbidUpdateCheck;
    }

    /** Vero se le connessioni di questo ambiente si aprono in sola lettura. */
    public boolean readOnly(Environment environment) {
        return readOnlyAll || readOnlyEnvironments.contains(environment);
    }

    /**
     * Il profilo con cui aprire la connessione: in sola lettura se la policy
     * lo chiede per il suo ambiente e con la durata massima delle istruzioni
     * entro quella della policy, altrimenti lo stesso profilo. La
     * sola lettura la fa rispettare la sessione del database.
     */
    public ConnectionProfile apply(ConnectionProfile profile) {
        ConnectionProfile out = readOnly(profile.environment()) && !profile.readOnly() ? profile.withReadOnly(true)
                : profile;
        int seconds = out.options().statementTimeoutSeconds();
        return maxStatementSeconds > 0 && (seconds <= 0 || seconds > maxStatementSeconds)
                ? out.withOptions(out.options().withStatementTimeout(maxStatementSeconds)) : out;
    }

    private static int shorter(int a, int b) {
        return a <= 0 ? b : b <= 0 ? a : Math.min(a, b);
    }

    /** L'unione delle restrizioni: vale ogni restrizione accesa in una delle due. */
    public AdminPolicy union(AdminPolicy other) {
        if (other.equals(NONE)) {
            return this;
        }
        if (equals(NONE)) {
            return other;
        }
        Set<Environment> envs = EnumSet.noneOf(Environment.class);
        envs.addAll(readOnlyEnvironments);
        envs.addAll(other.readOnlyEnvironments);
        List<String> src = new ArrayList<>(sources);
        src.addAll(other.sources);
        List<Explanation> err = new ArrayList<>(errors);
        err.addAll(other.errors);
        return new AdminPolicy(readOnlyAll || other.readOnlyAll, envs, forbidExport || other.forbidExport,
                forbidAiAssistant || other.forbidAiAssistant, forbidPlugins || other.forbidPlugins,
                forceConfirmations || other.forceConfirmations,
                shorter(maxStatementSeconds, other.maxStatementSeconds),
                forbidRestoreCopies || other.forbidRestoreCopies,
                // Un permesso vale solo se lo danno tutti i file.
                allowProductionDebug && other.allowProductionDebug,
                forbidLicensedDiagnostics || other.forbidLicensedDiagnostics,
                forbidAdminActions || other.forbidAdminActions, src, err,
                forbidCatalogIndex || other.forbidCatalogIndex,
                forbidSending || other.forbidSending,
                forbidExternalTools || other.forbidExternalTools,
                forbidUpdateCheck || other.forbidUpdateCheck);
    }

    /**
     * Legge la policy dai file dati, nell'ordine; quelli che non esistono si
     * saltano. Nessun file: {@link #NONE}.
     */
    public static AdminPolicy load(List<Path> files) {
        AdminPolicy out = NONE;
        Set<Path> seen = new LinkedHashSet<>();
        for (Path f : files) {
            Path abs = f.toAbsolutePath().normalize();
            if (seen.add(abs)) {
                out = out.union(read(abs));
            }
        }
        return out;
    }

    /** Legge un file: {@link #NONE} se non c'è, tutte le restrizioni se non si legge o non è valido. */
    public static AdminPolicy read(Path file) {
        String source = file.toString();
        byte[] bytes;
        try {
            if (!Files.exists(file)) {
                return NONE;
            }
            bytes = Files.readAllBytes(file);
        } catch (NoSuchFileException e) {
            return NONE;
        } catch (IOException | SecurityException e) {
            return lockedDown(source, Explanation.of(PolicyProblem.UNREADABLE, e.getMessage()));
        }
        return parse(bytes, source);
    }

    /** Interpreta il contenuto di un file della policy; se non è valido, tutte le restrizioni. */
    public static AdminPolicy parse(byte[] json, String source) {
        try {
            return strict(json, source);
        } catch (IllegalArgumentException | IOException e) {
            return lockedDown(source, Explanation.detail(e));
        }
    }

    private static AdminPolicy strict(byte[] json, String source) throws IOException {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (IOException e) {
            throw rejected(PolicyProblem.NOT_JSON);
        }
        if (root == null || !root.isObject()) {
            throw rejected(PolicyProblem.NOT_OBJECT);
        }
        for (Iterator<String> it = root.fieldNames(); it.hasNext();) {
            String name = it.next();
            if (!FIELDS.contains(name)) {
                throw rejected(PolicyProblem.UNKNOWN_FIELD, name);
            }
        }
        JsonNode format = root.get("format");
        if (format != null && (!format.isInt() || format.asInt() < 1 || format.asInt() > FORMAT)) {
            throw rejected(PolicyProblem.UNKNOWN_FORMAT, format, FORMAT);
        }
        boolean all = false;
        Set<Environment> envs = EnumSet.noneOf(Environment.class);
        JsonNode ro = root.get("readOnly");
        if (ro != null && !ro.isNull()) {
            if (ro.isBoolean()) {
                all = ro.asBoolean();
            } else if (ro.isArray()) {
                for (JsonNode e : ro) {
                    if (!e.isTextual()) {
                        throw rejected(PolicyProblem.READONLY_NAMES);
                    }
                    envs.add(environment(e.asText()));
                }
            } else {
                throw rejected(PolicyProblem.READONLY_SHAPE);
            }
        }
        return new AdminPolicy(all, envs, flag(root, "forbidExport"), flag(root, "forbidAiAssistant"),
                flag(root, "forbidPlugins"), flag(root, "forceConfirmations"),
                seconds(root, "maxStatementSeconds"), flag(root, "forbidRestoreCopies"),
                flag(root, "allowProductionDebug"),
                flag(root, "forbidLicensedDiagnostics"), flag(root, "forbidAdminActions"), List.of(source), List.of(),
                flag(root, "forbidCatalogIndex"), flag(root, "forbidSending"), flag(root, "forbidExternalTools"),
                flag(root, "forbidUpdateCheck"));
    }

    private static ExplainedArgumentException rejected(PolicyProblem problem, Object... args) {
        return new ExplainedArgumentException(Explanation.of(problem, args));
    }

    private static Environment environment(String name) {
        try {
            return Environment.valueOf(name.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw rejected(PolicyProblem.UNKNOWN_ENVIRONMENT, name);
        }
    }

    private static int seconds(JsonNode root, String name) {
        JsonNode n = root.get(name);
        if (n == null || n.isNull()) {
            return 0;
        }
        if (!n.isInt() || n.asInt() < 1 || n.asInt() > ConnectionOptions.MAX_STATEMENT_TIMEOUT_SECONDS) {
            throw rejected(PolicyProblem.NOT_SECONDS, name, ConnectionOptions.MAX_STATEMENT_TIMEOUT_SECONDS);
        }
        return n.asInt();
    }

    private static boolean flag(JsonNode root, String name) {
        JsonNode n = root.get(name);
        if (n == null || n.isNull()) {
            return false;
        }
        if (!n.isBoolean()) {
            throw rejected(PolicyProblem.NOT_BOOLEAN, name);
        }
        return n.asBoolean();
    }

    /**
     * Dove si cerca la policy: accanto all'eseguibile dell'applicazione
     * installata e nelle due cartelle sopra (la cartella di installazione su
     * Windows e Linux, {@code Contents} e il pacchetto {@code .app} su
     * macOS), poi nella cartella di configurazione.
     *
     * @param launcher l'eseguibile dell'applicazione, se è installata
     * @param configDir la cartella di configurazione
     */
    public static List<Path> locations(Optional<Path> launcher, Path configDir) {
        List<Path> out = new ArrayList<>();
        launcher.map(p -> p.toAbsolutePath().getParent()).ifPresent(dir -> {
            Path d = dir;
            for (int level = 0; d != null && level <= 2; level++, d = d.getParent()) {
                out.add(d.resolve(FILE));
            }
        });
        out.add(configDir.resolve(FILE));
        return out;
    }
}
