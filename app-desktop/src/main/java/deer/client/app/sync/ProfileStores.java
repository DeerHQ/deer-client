package deer.client.app.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.analysis.dashboard.Dashboard;
import deer.client.analysis.dashboard.DashboardStore;
import deer.client.app.I18n;
import deer.client.app.WorkspaceState;
import deer.client.app.automation.AutomationTexts;
import deer.client.app.features.SqlTemplates;
import deer.client.app.shell.Workspaces;
import deer.client.connections.PortablePaths;
import deer.client.core.ClearSecrets;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Dove sta ogni categoria del profilo nelle cartelle dell'app, e come si
 * leggono e si scrivono i suoi elementi. Si lavora sui file: chi ha l'app
 * aperta li ricarica dopo con {@link ProfileReload}.
 *
 * <p>Ogni scrittura tocca solo gli elementi dati: il resto del file resta
 * com'era (la finestra in {@code settings.json}, il workspace in uso in
 * {@code shell.json}…).
 */
public final class ProfileStores {

    /** Le cartelle di configurazione e dei dati di un'installazione. */
    public record Dirs(Path config, Path data, boolean portable) {
        public Dirs(Path config, Path data) {
            this(config, data, false);
        }
    }

    /** Una categoria su disco. */
    public interface Store {
        /** La categoria. */
        ProfileCategory category();

        /** Gli elementi che ci sono adesso, per chiave. */
        Map<String, ProfileItem> read(Dirs dirs) throws IOException;

        /**
         * Scrive gli elementi dati e toglie quelli in {@code deletes}.
         *
         * @return i problemi, uno per elemento non scritto; vuoto se è andato tutto bene
         */
        List<String> apply(Dirs dirs, Map<String, JsonNode> upserts, Set<String> deletes) throws IOException;
    }

    /** I campi di {@code settings.json} che restano su ogni computer: la finestra e i percorsi locali. */
    public static final Set<String> LOCAL_SETTINGS = Set.of("width", "height", "maximized", "navigatorDivider",
            "recentFiles", "scriptsFolder");

    private static final List<Store> ALL = List.of(
            new ListFile(ProfileCategory.CONNECTIONS, false, "connections.json", "connections",
                    n -> n.path("id").asText(""), n -> n.path("name").asText(""), ProfileStores::cleanConnection,
                    null),
            new Fields(ProfileCategory.PREFERENCES, Map.of(
                    "settings.json", f -> !LOCAL_SETTINGS.contains(f),
                    "scrittura.json", f -> true,
                    "execution.json", f -> true)),
            new MapField(ProfileCategory.KEYMAP, "shell.json", "shortcuts"),
            new Fields(ProfileCategory.TOOLBAR, Map.of("shell.json", "toolbar"::equals)),
            new ListFile(ProfileCategory.SNIPPETS, false, SqlTemplates.FILE_NAME, "templates",
                    n -> n.path("name").asText("").toLowerCase(Locale.ROOT), n -> n.path("name").asText(""),
                    Function.identity(), () -> ProfileJson.tree(SqlTemplates.defaults())),
            new ListFile(ProfileCategory.FAVORITES, false, "favorites.json", "favorites",
                    n -> n.path("id").asText(""), n -> n.path("name").asText(""), Function.identity(), null),
            new DashboardFolder(),
            new WorkspaceFolder(),
            new VirtualKeys());

    private ProfileStores() {}

    /** Tutte le categorie, nell'ordine di {@link ProfileCategory}. */
    public static List<Store> all() {
        return ALL;
    }

    /** La categoria data. */
    public static Store of(ProfileCategory category) {
        return ALL.stream().filter(s -> s.category() == category).findFirst().orElseThrow();
    }

    /** Tutti gli elementi delle categorie date, per {@link ProfileItem#id()}. */
    public static Map<String, ProfileItem> readAll(Dirs dirs, Set<ProfileCategory> categories) throws IOException {
        Map<String, ProfileItem> out = new LinkedHashMap<>();
        for (Store s : ALL) {
            if (categories.contains(s.category())) {
                for (ProfileItem i : s.read(dirs).values()) {
                    out.put(i.id(), i);
                }
            }
        }
        return out;
    }

    /**
     * Una connessione senza segreti: l'URL con una password e le proprietà
     * segrete si tolgono, come nell'esportazione delle connessioni.
     */
    static JsonNode cleanConnection(JsonNode node) {
        try {
            ConnectionProfile p = ProfileJson.convert(node, ConnectionProfile.class);
            return ProfileJson.tree(ClearSecrets.strip(p));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Un elenco di oggetti dentro un file: connessioni, snippet, preferite. */
    private record ListFile(ProfileCategory category, boolean inData, String file, String field,
            Function<JsonNode, String> key, Function<JsonNode, String> label, Function<JsonNode, JsonNode> clean,
            Supplier<JsonNode> missing) implements Store {

        private Path path(Dirs d) {
            return (inData ? d.data() : d.config()).resolve(file);
        }

        private ArrayNode list(ObjectNode root, boolean exists) {
            JsonNode l = root.get(field);
            if (l instanceof ArrayNode a) {
                return a;
            }
            ArrayNode a = root.putArray(field);
            if (!exists && missing != null && missing.get() instanceof ArrayNode defaults) {
                a.addAll(defaults);
            }
            return a;
        }

        @Override
        public Map<String, ProfileItem> read(Dirs dirs) throws IOException {
            boolean exists = Files.isRegularFile(path(dirs));
            ObjectNode root = ProfileJson.readObject(path(dirs));
            Path home = portableHome(dirs);
            String previousHome = root.path("home").asText(null);
            ArrayNode list = list(root, exists);
            long when = modified(path(dirs));
            Map<String, ProfileItem> out = new LinkedHashMap<>();
            for (JsonNode n : list) {
                String k = key.apply(n);
                moveDatabase(n, previousHome, home);
                JsonNode v = clean.apply(n);
                if (!k.isBlank() && v != null) {
                    out.put(k, new ProfileItem(category, k, label.apply(n), v, when));
                }
            }
            return out;
        }

        @Override
        public List<String> apply(Dirs dirs, Map<String, JsonNode> upserts, Set<String> deletes) throws IOException {
            boolean exists = Files.isRegularFile(path(dirs));
            ObjectNode root = ProfileJson.readObject(path(dirs));
            if (!root.has("format")) {
                root.put("format", 1);
            }
            Path home = portableHome(dirs);
            String previousHome = root.path("home").asText(null);
            ArrayNode list = list(root, exists);
            List<String> problems = new ArrayList<>();
            Map<String, JsonNode> pending = new LinkedHashMap<>(upserts);
            ArrayNode next = JsonNodeFactory.instance.arrayNode();
            for (JsonNode n : list) {
                String k = key.apply(n);
                if (deletes.contains(k)) {
                    continue;
                }
                JsonNode replacement = pending.remove(k);
                moveDatabase(n, previousHome, home);
                next.add(replacement == null ? n : cleaned(k, replacement, problems, n));
            }
            pending.forEach((k, v) -> {
                JsonNode c = cleaned(k, v, problems, null);
                if (c != null) {
                    next.add(c);
                }
            });
            root.set(field, next);
            // Solo i percorsi già nel file vengono dalla cartella precedente.
            if (home != null) {
                root.put("home", home.toString());
            }
            ProfileJson.write(path(dirs), root);
            return problems;
        }

        private Path portableHome(Dirs dirs) {
            return category == ProfileCategory.CONNECTIONS && dirs.portable() ? dirs.data().getParent() : null;
        }

        private static void moveDatabase(JsonNode value, String before, Path home) {
            if (home != null && value instanceof ObjectNode connection && connection.path("database").isTextual()) {
                String database = connection.path("database").asText();
                connection.put("database", PortablePaths.movedDatabase(database, before, home));
            }
        }

        private JsonNode cleaned(String k, JsonNode v, List<String> problems, JsonNode fallback) {
            JsonNode c = clean.apply(v);
            if (c == null || !k.equals(key.apply(c))) {
                problems.add(category.id() + "/" + k);
                return fallback;
            }
            return c;
        }
    }

    /** Alcuni campi di primo livello di uno o più file: le preferenze, la barra. */
    private record Fields(ProfileCategory category, Map<String, java.util.function.Predicate<String>> files)
            implements Store {

        @Override
        public Map<String, ProfileItem> read(Dirs dirs) throws IOException {
            Map<String, ProfileItem> out = new LinkedHashMap<>();
            for (String file : files.keySet().stream().sorted().toList()) {
                Path p = dirs.config().resolve(file);
                if (!Files.isRegularFile(p)) {
                    continue;
                }
                for (Map.Entry<String, JsonNode> f : ProfileJson.fields(ProfileJson.readObject(p))) {
                    if (files.get(file).test(f.getKey())) {
                        String k = file + "#" + f.getKey();
                        out.put(k, new ProfileItem(category, k, k, f.getValue(), modified(p)));
                    }
                }
            }
            return out;
        }

        @Override
        public List<String> apply(Dirs dirs, Map<String, JsonNode> upserts, Set<String> deletes) throws IOException {
            List<String> problems = new ArrayList<>();
            Map<String, ObjectNode> touched = new LinkedHashMap<>();
            for (String k : union(upserts.keySet(), deletes)) {
                int hash = k.indexOf('#');
                String file = hash < 0 ? "" : k.substring(0, hash);
                String field = hash < 0 ? "" : k.substring(hash + 1);
                if (!files.containsKey(file) || !files.get(file).test(field)) {
                    problems.add(category.id() + "/" + k);
                    continue;
                }
                ObjectNode root = touched.get(file);
                if (root == null) {
                    root = ProfileJson.readObject(dirs.config().resolve(file));
                    touched.put(file, root);
                }
                if (deletes.contains(k)) {
                    root.remove(field);
                } else {
                    root.set(field, upserts.get(k));
                }
            }
            for (Map.Entry<String, ObjectNode> e : touched.entrySet()) {
                ProfileJson.write(dirs.config().resolve(e.getKey()), e.getValue());
            }
            return problems;
        }
    }

    /** Le voci di una mappa dentro un file: le scorciatoie. */
    private record MapField(ProfileCategory category, String file, String field) implements Store {
        @Override
        public Map<String, ProfileItem> read(Dirs dirs) throws IOException {
            Map<String, ProfileItem> out = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> e : ProfileJson.fields(
                    ProfileJson.readObject(dirs.config().resolve(file)).get(field))) {
                out.put(e.getKey(), new ProfileItem(category, e.getKey(), e.getKey(), e.getValue(),
                        modified(dirs.config().resolve(file))));
            }
            return out;
        }

        @Override
        public List<String> apply(Dirs dirs, Map<String, JsonNode> upserts, Set<String> deletes) throws IOException {
            ObjectNode root = ProfileJson.readObject(dirs.config().resolve(file));
            ObjectNode map = root.get(field) instanceof ObjectNode o ? o : root.putObject(field);
            deletes.forEach(map::remove);
            upserts.forEach(map::set);
            ProfileJson.write(dirs.config().resolve(file), root);
            return List.of();
        }
    }

    /** Le chiavi virtuali, per connessione, nella cartella dei dati. */
    private static final class VirtualKeys implements Store {
        private static final String FILE = deer.client.analysis.keys.VirtualKeyStore.FILE_NAME;

        @Override
        public ProfileCategory category() {
            return ProfileCategory.VIRTUAL_KEYS;
        }

        @Override
        public Map<String, ProfileItem> read(Dirs dirs) throws IOException {
            Map<String, String> names = new LinkedHashMap<>();
            for (JsonNode c : ProfileJson.readObject(dirs.config().resolve("connections.json")).path("connections")) {
                names.put(c.path("id").asText(""), c.path("name").asText(""));
            }
            Map<String, ProfileItem> out = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> e : ProfileJson.fields(
                    ProfileJson.readObject(dirs.data().resolve(FILE)).get("connections"))) {
                out.put(e.getKey(), new ProfileItem(category(), e.getKey(), names.getOrDefault(e.getKey(), e.getKey()),
                        e.getValue(), modified(dirs.data().resolve(FILE))));
            }
            return out;
        }

        @Override
        public List<String> apply(Dirs dirs, Map<String, JsonNode> upserts, Set<String> deletes) throws IOException {
            ObjectNode root = ProfileJson.readObject(dirs.data().resolve(FILE));
            ObjectNode map = root.get("connections") instanceof ObjectNode o ? o : root.putObject("connections");
            deletes.forEach(map::remove);
            upserts.forEach(map::set);
            ProfileJson.write(dirs.data().resolve(FILE), root);
            return List.of();
        }
    }

    /** Le dashboard: un file per dashboard; una con una query che scrive non si salva. */
    private static final class DashboardFolder implements Store {
        @Override
        public ProfileCategory category() {
            return ProfileCategory.DASHBOARDS;
        }

        @Override
        public Map<String, ProfileItem> read(Dirs dirs) throws IOException {
            Map<String, ProfileItem> out = new LinkedHashMap<>();
            DashboardStore store = new DashboardStore(dirs.config());
            Map<String, Long> when = new java.util.HashMap<>();
            if (Files.isDirectory(store.folder())) {
                try (Stream<Path> s = Files.list(store.folder())) {
                    for (Path f : s.filter(p -> p.getFileName().toString().endsWith(".json")).toList()) {
                        try {
                            ProfileJson.read(f).ifPresent(n -> when.put(n.path("name").asText(""), modified(f)));
                        } catch (IOException e) {
                            // Un file rovinato: lo salta anche DashboardStore.
                        }
                    }
                }
            }
            for (Dashboard d : store.all()) {
                out.put(d.name(), new ProfileItem(category(), d.name(), d.name(), ProfileJson.tree(d),
                        when.getOrDefault(d.name(), 0L)));
            }
            return out;
        }

        @Override
        public List<String> apply(Dirs dirs, Map<String, JsonNode> upserts, Set<String> deletes) throws IOException {
            DashboardStore store = new DashboardStore(dirs.config());
            List<String> problems = new ArrayList<>();
            for (String name : deletes) {
                store.delete(name);
            }
            for (Map.Entry<String, JsonNode> e : upserts.entrySet()) {
                try {
                    Dashboard d = ProfileJson.convert(e.getValue(), Dashboard.class);
                    if (!d.name().equals(e.getKey())) {
                        throw new IOException(I18n.t("profile.nameMismatch"));
                    }
                    store.save(d);
                } catch (IOException | RuntimeException ex) {
                    problems.add(category().id() + "/" + e.getKey() + ": " + AutomationTexts.fileError(ex));
                }
            }
            return problems;
        }
    }

    /** I workspace con nome, un file ciascuno nella cartella dei dati. */
    private static final class WorkspaceFolder implements Store {
        @Override
        public ProfileCategory category() {
            return ProfileCategory.WORKSPACES;
        }

        @Override
        public Map<String, ProfileItem> read(Dirs dirs) throws IOException {
            Map<String, ProfileItem> out = new LinkedHashMap<>();
            Path dir = dirs.data().resolve("workspaces");
            if (!Files.isDirectory(dir)) {
                return out;
            }
            List<Path> files;
            try (Stream<Path> s = Files.list(dir)) {
                files = s.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
            }
            for (Path f : files) {
                String n = f.getFileName().toString();
                String name = Workspaces.nameOf(n).filter(Workspaces::valid).orElse(null);
                if (name == null) {
                    continue;
                }
                try {
                    JsonNode v = ProfileJson.read(f).orElse(null);
                    if (v != null) {
                        out.put(name, new ProfileItem(category(), name, name, v, modified(f)));
                    }
                } catch (IOException e) {
                    // Un file rovinato non ferma gli altri.
                }
            }
            return out;
        }

        @Override
        public List<String> apply(Dirs dirs, Map<String, JsonNode> upserts, Set<String> deletes) throws IOException {
            Workspaces w = new Workspaces(dirs.data());
            List<String> problems = new ArrayList<>();
            for (String name : deletes) {
                if (Workspaces.valid(name) && w.exists(name)) {
                    w.delete(name);
                }
            }
            for (Map.Entry<String, JsonNode> e : upserts.entrySet()) {
                try {
                    w.write(e.getKey(), ProfileJson.convert(e.getValue(), WorkspaceState.class));
                } catch (IOException | RuntimeException ex) {
                    problems.add(category().id() + "/" + e.getKey() + ": " + AutomationTexts.fileError(ex));
                }
            }
            return problems;
        }
    }

    /** Quando è cambiato il file, in millisecondi; 0 se non c'è. */
    static long modified(Path file) {
        try {
            return Files.isRegularFile(file) ? Files.getLastModifiedTime(file).toMillis() : 0;
        } catch (IOException e) {
            return 0;
        }
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> out = new java.util.LinkedHashSet<>(a);
        out.addAll(b);
        return out;
    }
}
