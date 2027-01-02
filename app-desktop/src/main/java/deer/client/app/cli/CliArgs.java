package deer.client.app.cli;

import deer.client.app.automation.TaskEngine;
import deer.client.sql.SqlFlavor;
import deer.client.transfer.ExportFormat;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Gli argomenti della CLI di Deer Client:
 * <pre>
 * run --task &lt;nome&gt; [--type saved|composite] [--yes-i-know]
 * run --quality &lt;insieme&gt;
 * run --connection &lt;nome&gt; --script file.sql [--export out.csv] [--yes-i-know]
 * list connections|tasks
 * help
 * </pre>
 */
public final class CliArgs {
    /** Un comando letto. */
    public sealed interface Command permits RunTask, RunQuality, RunHealth, RunScript, RunReport, Analyze, RunTests, RunLoad, ScanCode, QueryStatsTake, CheckFormat, ListItems, RunUpgrade, Help {}

    /** Esegue un'attività salvata o composta; senza il tipo, quella con quel nome se è una sola. */
    public record RunTask(String task, Optional<TaskType> type, boolean yesIKnow) implements Command {}

    /** Il tipo di un'attività: una salvata e una composta possono avere lo stesso nome. */
    public enum TaskType {
        SAVED("saved"), COMPOSITE("composite");

        private final String text;

        TaskType(String text) {
            this.text = text;
        }

        /** Come si scrive dopo {@code --type}. */
        public String text() {
            return text;
        }

        private static TaskType parse(String text) throws UsageException {
            for (TaskType t : values()) {
                if (t.text.equals(text)) {
                    return t;
                }
            }
            throw new UsageException("--type saved|composite, non «" + text + "»");
        }
    }

    /** Esegue un insieme di regole di qualità dei dati: solo letture. */
    public record RunQuality(String ruleSet) implements Command {}

    /** I controlli di salute di una connessione, con il rapporto HTML a richiesta. */
    public record RunHealth(String connection, Optional<Path> report) implements Command {}

    /** Il rapporto di aggiornamento di una connessione verso una versione. */
    public record RunUpgrade(String connection, String target, Optional<Path> report, Optional<Path> previous)
            implements Command {}

    /** Esegue uno script su una connessione, con l'export facoltativo dell'ultima query. */
    public record RunScript(String connection, Path script, Optional<Path> export, boolean yesIKnow,
            boolean sqlcmd, Map<String, String> defines, Optional<String> encoding) implements Command {
        public RunScript(String connection, Path script, Optional<Path> export, boolean yesIKnow,
                boolean sqlcmd, Map<String, String> defines) {
            this(connection, script, export, yesIKnow, sqlcmd, defines, Optional.empty());
        }

        /** Senza modalità sqlcmd e senza variabili. */
        public RunScript(String connection, Path script, Optional<Path> export, boolean yesIKnow) {
            this(connection, script, export, yesIKnow, false, Map.of());
        }
    }

    /**
     * Controlla il codice di una cartella ({@code folder} e {@code engine}) o di uno schema
     * ({@code connection} e {@code schema}); le altre voci sono {@code null} se non date.
     */
    public record RunReport(String connection, Path definition, Path export, Map<String, String> defines)
            implements Command {}

    public record Analyze(Path folder, String engine, String connection, String schema, Path rules, Path baseline,
            Path saveBaseline, Path report) implements Command {}

    /** Esegue una suite di test delle routine, col rapporto facoltativo. */
    public record RunTests(Path suite, String connection, Optional<Path> report, boolean yesIKnow)
            implements Command {}

    /** Una prova di carico; le soglie superate danno un codice d'uscita diverso. */
    public record RunLoad(Path scenario, String connection, Optional<Path> report, Optional<Path> baseline,
            Optional<Double> maxP95, Optional<Long> maxErrors, boolean yesIKnow) implements Command {}

    /** Le query dentro il codice di una cartella. */
    public record ScanCode(Path folder, List<String> included, List<String> excluded, boolean binaries,
            Optional<Path> report, Optional<Path> baseline)
            implements Command {}

    /** Segnala i file SQL da formattare, senza scriverli. */
    public record CheckFormat(List<Path> paths, Optional<SqlFlavor> dialect) implements Command {}

    /** Fotografie dei contatori delle query: una, o {@code count} a distanza di {@code everyMinutes}. */
    public record QueryStatsTake(String connection, int count, int everyMinutes) implements Command {}

    /** Elenca connessioni o attività. */
    public record ListItems(What what) implements Command {}

    /** L'aiuto. */
    public record Help() implements Command {}

    /** Che cosa elencare. */
    public enum What {
        CONNECTIONS, TASKS
    }

    /** Argomenti sbagliati: il messaggio dice come si scrivono. */
    public static final class UsageException extends Exception {
        private static final long serialVersionUID = 1L;

        public UsageException(String message) {
            super(message);
        }
    }

    /** Il testo dell'aiuto. */
    public static final String USAGE = """
            Uso: deer-client --cli <comando>
              run --task <nome> [--type saved|composite] [--yes-i-know]
                  esegue un'attività salvata (export, copia) o composta; --type dice quale,
                  se hanno lo stesso nome
              run --quality <insieme>
                  esegue un insieme di regole di qualità dei dati (solo letture);
                  esce con 1 se una regola è violata o non si può controllare
              run --health <nome|id> [--report <file.html>]
                  esegue i controlli di salute (solo letture) e salva il rapporto della connessione;
                  esce con 1 se un controllo fallisce o non si può eseguire
              run --connection <nome|id> --script <file.sql> [--export <file>] [--yes-i-know]
                  esegue uno script (se il nome è di più connessioni serve l'id); con --export il risultato dell'ultima query va nel file
                  (il formato viene dall'estensione: csv, tsv, json, jsonl, xlsx, sql, md, html, xml, txt)
                  con --sqlcmd accende la modalità sqlcmd; --define nome=valore (ripetibile) riempie le variabili
              run --connection <nome|id> --report <file.json> --export <file.pdf|html|xlsx> [--define nome=valore]
                  esegue un report (solo letture); ogni parametro della query vuole il suo --define
              analyze --folder <cartella> --engine oracle
              analyze --connection <nome|id> --schema <schema>
                  controlla il codice senza eseguirlo; facoltativi --rules <file>, --baseline <file>
                  (solo i problemi nuovi), --save-baseline <file>, --report <file.html>; esce con 0 senza
                  problemi, 1 con problemi, 5 se l'analisi non è riuscita anche solo in parte
              test --suite <file.json> --connection <nome|id> [--report <file.xml>] [--yes-i-know]
                  esegue i test delle routine; i valori riservati vengono dalle variabili
                  d'ambiente DEER_SECRET_<nome>
              format-check [--dialect <nome>] <file o cartella>...
                  segnala i file SQL da formattare senza scriverli (esce con 1 se ce ne sono); le scelte
                  vengono da .deer-format.properties nelle cartelle dei file
              list connections|tasks
                  elenca le connessioni, o le attività e gli insiemi di regole
              help
            Per un valore che inizia con --, usa --opzione=valore, per esempio '--task=-- Prova città'.
            In UAT e PROD, e con istruzioni distruttive, si scrive solo con --yes-i-know.
            Le connessioni in sola lettura non si modificano mai.
            Codici d'uscita: 0 riuscito, 1 fallito, 2 argomenti sbagliati, 3 rifiutato dalle protezioni,
            4 connessione, attività, insieme di regole o credenziali non trovati.  load --scenario <file> --connection <nome|id> [--report <file>] [--baseline <file>]
       [--max-p95 <ms>] [--max-errors <n>] [--yes-i-know]
      prova di carico; esce con 1 se una soglia è superata
  scan --folder <cartella> [--include <glob>]... [--exclude <glob>]... [--binary] [--report <file>] [--baseline <file>]
      elenca le query dentro il codice, senza eseguirle
  query-stats --connection <nome|id> [--count <n>] [--every <minuti>]
      fotografa i contatori delle query lente (solo letture) nel file locale
  upgrade-check --connection <nome> --target <versione> [--report <file.tsv>] [--previous <file.tsv>]
      rapporto di aggiornamento di versione (sola lettura); esce con 1 se ci sono blocchi
""";

    private CliArgs() {}

    /** Legge gli argomenti, senza il {@code --cli} iniziale. */
    public static Command parse(List<String> args) throws UsageException {
        List<String> rest = new ArrayList<>(args);
        if (!rest.isEmpty() && rest.getFirst().equals("--cli")) {
            rest.removeFirst();
        }
        if (rest.isEmpty() || rest.getFirst().equals("help") || rest.getFirst().equals("--help")
                || rest.getFirst().equals("-h")) {
            return new Help();
        }
        String verb = rest.removeFirst();
        return switch (verb) {
            case "list" -> {
                if (rest.size() != 1) {
                    throw new UsageException("list vuole un argomento: connections o tasks");
                }
                yield switch (rest.getFirst()) {
                    case "connections" -> new ListItems(What.CONNECTIONS);
                    case "tasks" -> new ListItems(What.TASKS);
                    default -> throw new UsageException("list connections|tasks, non «" + rest.getFirst() + "»");
                };
            }
            case "run" -> run(rest);
            case "analyze" -> analyze(rest);
            case "test" -> test(rest);
            case "load" -> load(rest);
            case "scan" -> scan(rest);
            case "query-stats" -> queryStats(rest);
            case "format-check" -> formatCheck(rest);
            case "upgrade-check" -> upgradeCheck(rest);
            default -> throw new UsageException("Comando sconosciuto: «" + verb + "»");
        };
    }

    private static Command analyze(List<String> rest) throws UsageException {
        List<String> known = List.of("--folder", "--engine", "--connection", "--schema", "--rules", "--baseline",
                "--save-baseline", "--report");
        java.util.Map<String, String> values = new java.util.HashMap<>();
        for (int i = 0; i < rest.size(); i++) {
            String arg = rest.get(i);
            int equalsAt = arg.indexOf('=');
            String option = optionName(arg, equalsAt);
            if (!known.contains(option)) {
                throw new UsageException("Opzione sconosciuta: «" + arg + "»");
            }
            if (equalsAt < 0 && (i + 1 >= rest.size() || looksLikeOption(rest.get(i + 1)))) {
                throw new UsageException(option + " vuole un valore");
            }
            if (values.put(option, equalsAt >= 0 ? arg.substring(equalsAt + 1) : rest.get(++i)) != null) {
                throw new UsageException(option + " ripetuto");
            }
        }
        boolean folder = values.containsKey("--folder");
        if (folder != values.containsKey("--engine") || folder == values.containsKey("--connection")
                || values.containsKey("--connection") != values.containsKey("--schema")) {
            throw new UsageException("analyze vuole --folder e --engine, oppure --connection e --schema");
        }
        java.util.function.Function<String, Path> path = o -> values.containsKey(o) ? Path.of(values.get(o)) : null;
        return new Analyze(path.apply("--folder"), values.get("--engine"), values.get("--connection"),
                values.get("--schema"), path.apply("--rules"), path.apply("--baseline"),
                path.apply("--save-baseline"), path.apply("--report"));
    }

    private static Command test(List<String> rest) throws UsageException {
        java.util.Map<String, String> values = new java.util.HashMap<>();
        boolean yes = false;
        for (int i = 0; i < rest.size(); i++) {
            String arg = rest.get(i);
            if (arg.equals("--yes-i-know")) {
                yes = true;
                continue;
            }
            int equalsAt = arg.indexOf('=');
            String option = optionName(arg, equalsAt);
            if (!option.equals("--suite") && !option.equals("--connection") && !option.equals("--report")) {
                throw new UsageException("Opzione sconosciuta: «" + arg + "»");
            }
            if (equalsAt < 0 && (i + 1 >= rest.size() || looksLikeOption(rest.get(i + 1)))) {
                throw new UsageException(option + " vuole un valore");
            }
            if (values.put(option, equalsAt >= 0 ? arg.substring(equalsAt + 1) : rest.get(++i)) != null) {
                throw new UsageException(option + " ripetuto");
            }
        }
        if (!values.containsKey("--suite") || !values.containsKey("--connection")) {
            throw new UsageException("test vuole --suite <file.json> e --connection <nome>");
        }
        return new RunTests(Path.of(values.get("--suite")), values.get("--connection"),
                Optional.ofNullable(values.get("--report")).map(Path::of), yes);
    }

    private static Command queryStats(List<String> rest) throws UsageException {
        Map<String, String> values = new java.util.HashMap<>();
        for (int i = 0; i < rest.size(); i += 2) {
            String name = rest.get(i);
            if (!List.of("--connection", "--count", "--every").contains(name) || i + 1 >= rest.size()) {
                throw new UsageException("Opzione non valida: «" + name + "»");
            }
            values.put(name, rest.get(i + 1));
        }
        if (!values.containsKey("--connection")) {
            throw new UsageException("query-stats vuole --connection");
        }
        try {
            int count = Integer.parseInt(values.getOrDefault("--count", "1"));
            int every = Integer.parseInt(values.getOrDefault("--every", "60"));
            if (count < 1 || every < 1) {
                throw new UsageException("--count e --every vogliono un numero maggiore di zero");
            }
            return new QueryStatsTake(values.get("--connection"), count, every);
        } catch (NumberFormatException e) {
            throw new UsageException("--count e --every vogliono un numero intero");
        }
    }

    private static Command load(List<String> rest) throws UsageException {
        Map<String, String> values = new java.util.HashMap<>();
        boolean yes = false;
        for (int i = 0; i < rest.size(); i++) {
            String name = rest.get(i);
            if (name.equals("--yes-i-know")) {
                yes = true;
            } else if (List.of("--scenario", "--connection", "--report", "--baseline", "--max-p95", "--max-errors")
                    .contains(name) && i + 1 < rest.size()) {
                values.put(name, rest.get(++i));
            } else {
                throw new UsageException("Opzione non valida: «" + name + "»");
            }
        }
        if (!values.containsKey("--scenario") || !values.containsKey("--connection")) {
            throw new UsageException("load vuole --scenario e --connection");
        }
        try {
            return new RunLoad(Path.of(values.get("--scenario")), values.get("--connection"),
                    Optional.ofNullable(values.get("--report")).map(Path::of),
                    Optional.ofNullable(values.get("--baseline")).map(Path::of),
                    Optional.ofNullable(values.get("--max-p95")).map(Double::valueOf),
                    Optional.ofNullable(values.get("--max-errors")).map(Long::valueOf), yes);
        } catch (NumberFormatException e) {
            throw new UsageException("Soglia non valida: " + e.getMessage());
        }
    }

    private static Command scan(List<String> rest) throws UsageException {
        Path folder = null;
        Path report = null;
        Path baseline = null;
        List<String> excluded = new java.util.ArrayList<>();
        List<String> included = new java.util.ArrayList<>();
        boolean binaries = rest.contains("--binary");
        List<String> options = rest.stream().filter(a -> !a.equals("--binary")).toList();
        for (int i = 0; i + 1 < options.size(); i += 2) {
            String value = options.get(i + 1);
            switch (options.get(i)) {
                case "--include" -> included.add(value);
                case "--folder" -> folder = Path.of(value);
                case "--exclude" -> excluded.add(value);
                case "--report" -> report = Path.of(value);
                case "--baseline" -> baseline = Path.of(value);
                default -> throw new UsageException("Opzione non valida: «" + options.get(i) + "»");
            }
        }
        if (folder == null || options.size() % 2 != 0) {
            throw new UsageException("scan vuole --folder <cartella>");
        }
        return new ScanCode(folder, included, excluded, binaries, Optional.ofNullable(report),
                Optional.ofNullable(baseline));
    }

    private static Command formatCheck(List<String> rest) throws UsageException {
        List<Path> paths = new ArrayList<>();
        Optional<SqlFlavor> dialect = Optional.empty();
        for (int i = 0; i < rest.size(); i++) {
            String arg = rest.get(i);
            if (arg.equals("--dialect") || arg.startsWith("--dialect=")) {
                if (arg.equals("--dialect") && i + 1 >= rest.size()) {
                    throw new UsageException("--dialect vuole un valore");
                }
                String value = arg.equals("--dialect") ? rest.get(++i) : arg.substring("--dialect=".length());
                List<SqlFlavor> known = List.of(SqlFlavor.STANDARD, SqlFlavor.ORACLE, SqlFlavor.POSTGRESQL,
                        SqlFlavor.MYSQL, SqlFlavor.SQLITE, SqlFlavor.SQLSERVER);
                dialect = Optional.of(known.stream().filter(f -> f.name().equals(value)).findFirst()
                        .orElseThrow(() -> new UsageException("--dialect " + known.stream().map(SqlFlavor::name)
                                .collect(Collectors.joining("|")) + ", non «" + value + "»")));
            } else if (arg.startsWith("--")) {
                throw new UsageException("Opzione sconosciuta: «" + arg + "»");
            } else {
                paths.add(Path.of(arg));
            }
        }
        if (paths.isEmpty()) {
            throw new UsageException("format-check vuole almeno un file o una cartella");
        }
        return new CheckFormat(paths, dialect);
    }

    private static Command upgradeCheck(List<String> rest) throws UsageException {
        String connection = null;
        String target = null;
        Path report = null;
        Path previous = null;
        for (int i = 0; i < rest.size(); i++) {
            String arg = rest.get(i);
            int eq = arg.indexOf('=');
            String option = eq < 0 ? arg : arg.substring(0, eq);
            if (eq < 0 && i + 1 >= rest.size()) {
                throw new UsageException(option + " vuole un valore");
            }
            String value = eq < 0 ? rest.get(++i) : arg.substring(eq + 1);
            switch (option) {
                case "--connection" -> connection = value;
                case "--target" -> target = value;
                case "--report" -> report = Path.of(value);
                case "--previous" -> previous = Path.of(value);
                default -> throw new UsageException("Opzione sconosciuta: «" + option + "»");
            }
        }
        if (connection == null || target == null) {
            throw new UsageException("upgrade-check vuole --connection e --target");
        }
        return new RunUpgrade(connection, target, Optional.ofNullable(report), Optional.ofNullable(previous));
    }

    private static Command health(List<String> rest) throws UsageException {
        String connection = null;
        Path report = null;
        for (int i = 0; i < rest.size(); i++) {
            String arg = rest.get(i);
            int eq = arg.indexOf('=');
            String option = eq < 0 ? arg : arg.substring(0, eq);
            if (eq < 0 && i + 1 >= rest.size()) {
                throw new UsageException(option + " vuole un valore");
            }
            String value = eq < 0 ? rest.get(++i) : arg.substring(eq + 1);
            switch (option) {
                case "--health" -> connection = value;
                case "--report" -> report = Path.of(value);
                default -> throw new UsageException("Opzione sconosciuta: «" + option + "»");
            }
        }
        return new RunHealth(connection, Optional.ofNullable(report));
    }

    private static Command run(List<String> rest) throws UsageException {
        if (!rest.isEmpty() && (rest.getFirst().equals("--health") || rest.getFirst().startsWith("--health="))) {
            return health(rest);
        }
        String task = null;
        String connection = null;
        String script = null;
        String report = null;
        String export = null;
        String quality = null;
        String type = null;
        String encoding = null;
        boolean yes = false;
        boolean sqlcmd = false;
        Map<String, String> defines = new LinkedHashMap<>();
        for (int i = 0; i < rest.size(); i++) {
            String arg = rest.get(i);
            if (arg.equals("--yes-i-know")) {
                yes = true;
                continue;
            }
            if (arg.equals("--sqlcmd")) {
                sqlcmd = true;
                continue;
            }
            if (arg.equals("--define")) {
                String pair = i + 1 < rest.size() ? rest.get(++i) : "";
                int at = pair.indexOf('=');
                if (at <= 0) {
                    throw new UsageException("--define vuole nome=valore");
                }
                defines.put(pair.substring(0, at), pair.substring(at + 1));
                continue;
            }
            int equalsAt = arg.indexOf('=');
            String option = optionName(arg, equalsAt);
            switch (option) {
                case "--task", "--connection", "--script", "--report", "--export", "--quality", "--type", "--encoding" -> {
                    String value;
                    if (equalsAt >= 0) {
                        value = arg.substring(equalsAt + 1);
                    } else {
                        if (i + 1 >= rest.size() || looksLikeOption(rest.get(i + 1))) {
                            throw new UsageException(option + " vuole un valore");
                        }
                        value = rest.get(++i);
                    }
                    String old = switch (option) {
                        case "--task" -> task;
                        case "--connection" -> connection;
                        case "--script" -> script;
                        case "--report" -> report;
                        case "--quality" -> quality;
                        case "--type" -> type;
                        case "--encoding" -> encoding;
                        default -> export;
                    };
                    if (old != null) {
                        throw new UsageException(option + " ripetuto");
                    }
                    switch (option) {
                        case "--task" -> task = value;
                        case "--connection" -> connection = value;
                        case "--script" -> script = value;
                        case "--report" -> report = value;
                        case "--quality" -> quality = value;
                        case "--type" -> type = value;
                        case "--encoding" -> encoding = value;
                        default -> export = value;
                    }
                }
                default -> throw new UsageException("Opzione sconosciuta: «" + arg + "»");
            }
        }
        if (report != null) {
            if (task != null || script != null || quality != null || type != null || sqlcmd || yes
                    || encoding != null || connection == null || export == null) {
                throw new UsageException("--report vuole --connection ed --export, con --define per i parametri");
            }
            return new RunReport(connection, Path.of(report), Path.of(export), defines);
        }
        if (type != null && task == null) {
            throw new UsageException("--type va con --task");
        }
        if ((sqlcmd || !defines.isEmpty()) && (connection == null || script == null)) {
            throw new UsageException("--sqlcmd e --define vanno con --connection e --script");
        }
        if (quality != null) {
            if (task != null || connection != null || script != null || export != null || yes) {
                throw new UsageException("--quality va da solo: le regole leggono soltanto");
            }
            return new RunQuality(quality);
        }
        if (task != null) {
            if (connection != null || script != null || export != null) {
                throw new UsageException("--task non va insieme a --connection, --script o --export");
            }
            return new RunTask(task, type == null ? Optional.empty() : Optional.of(TaskType.parse(type)), yes);
        }
        if (connection == null || script == null) {
            throw new UsageException(
                    "run vuole --task <nome>, --quality <insieme>, oppure --connection <nome> e --script <file>");
        }
        if (export != null && TaskEngine.unknownExtension(Path.of(export))) {
            throw new UsageException("--export: «" + Path.of(export).getFileName() + "» non ha l'estensione di un "
                    + "formato che si può esportare (" + Arrays.stream(ExportFormat.values())
                            .map(ExportFormat::extension).distinct().collect(Collectors.joining(", ")) + ")");
        }
        return new RunScript(connection, Path.of(script), Optional.ofNullable(export).map(Path::of), yes, sqlcmd,
                defines, Optional.ofNullable(encoding));
    }

    private static String optionName(String arg, int equalsAt) {
        return equalsAt >= 0 ? arg.substring(0, equalsAt) : arg;
    }

    private static boolean looksLikeOption(String arg) {
        // I job già generati possono passare un nome come «-- Prova città» in un argomento separato.
        return arg.startsWith("--")
                && optionName(arg, arg.indexOf('=')).codePoints().noneMatch(Character::isWhitespace);
    }
}
