package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.widgets.CompletionItem;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.Routines;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataService;
import deer.client.sql.CodeStructure;
import deer.client.sql.SqlFlavor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import javafx.application.Platform;

/**
 * Routine, package, sinonimi e tipi letti dal server, per completamento, firme e
 * descrizioni. Si leggono a richiesta, una volta, e restano in memoria finché il
 * catalogo della connessione non cambia. Si usa solo dal thread dell'interfaccia.
 */
public final class RoutineCatalog {
    /** Catalogo e schema degli oggetti scritti senza nome davanti. */
    public record Place(String catalog, String schema) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final Runnable loaded;
    private final Map<Place, List<MetaNode>> objects = new HashMap<>();
    private final Map<MetaNode, List<Routines.Routine>> routines = new HashMap<>();
    private long generation;

    /** {@code loaded} si chiama quando arriva qualcosa di nuovo. */
    public RoutineCatalog(AppContext app, ConnectionProfile profile, Runnable loaded) {
        this.app = app;
        this.profile = profile;
        this.loaded = loaded;
    }

    /** I nomi del server che cominciano come la parola prima del cursore, e i parametri dopo EXEC. */
    public List<CompletionItem> completions(CodeStructure code, String text, int caret, Place here,
            List<String> schemas) {
        int from = caret;
        while (from > 0 && wordPart(text.charAt(from - 1))) {
            from--;
        }
        String prefix = text.substring(from, caret).toUpperCase(Locale.ROOT);
        String qualifier = null;
        if (from > 0 && text.charAt(from - 1) == '.') {
            int start = from - 1;
            while (start > 0 && wordPart(text.charAt(start - 1))) {
                start--;
            }
            qualifier = text.substring(start, from - 1);
        }
        List<CompletionItem> out = new ArrayList<>();
        var call = code.invocationAt(caret).filter(CodeStructure.Invocation::exec);
        if (call.isPresent() && qualifier == null) {
            for (Routines.Routine r : routines(call.get().qualifier(), call.get().name(), here, schemas)) {
                for (Routines.Parameter p : r.parameters()) {
                    if (p.name().startsWith("@") && p.name().toUpperCase(Locale.ROOT).startsWith(prefix)
                            && !p.name().equalsIgnoreCase(prefix)) {
                        add(out, new CompletionItem(p.name(), p.name() + " = ", "variable", p.type(), from, caret));
                    }
                }
            }
        }
        if (qualifier == null && prefix.isEmpty()) {
            return out;
        }
        String schema = qualifier == null ? null : named(schemas, qualifier);
        if (qualifier == null || schema != null) {
            for (MetaNode n : objects(schema == null ? here : new Place(here.catalog(), schema))) {
                if (n.name().toUpperCase(Locale.ROOT).startsWith(prefix) && !n.name().equalsIgnoreCase(prefix)) {
                    String kind = "code.kind." + (n.kind() == MetaKind.SYNONYM ? "SYNONYM" : n.kind().name());
                    add(out, new CompletionItem(n.name(), n.name(), "function", I18n.t(kind), from, caret));
                }
            }
        } else {
            find(qualifier, here).filter(n -> n.kind() == MetaKind.PACKAGE).ifPresent(pack -> {
                for (Routines.Routine r : describe(pack)) {
                    if (r.name().toUpperCase(Locale.ROOT).startsWith(prefix)) {
                        add(out, new CompletionItem(r.signature(), r.name(), "function", "",
                                caret - prefix.length(), caret));
                    }
                }
            });
        }
        return out;
    }

    /** Le firme della chiamata che si sta scrivendo, con il parametro corrente tra «»; vuoto se non si sa. */
    public String signature(CodeStructure code, int caret, Place here, List<String> schemas) {
        return code.invocationAt(caret).map(call -> {
            List<String> lines = new ArrayList<>();
            for (Routines.Routine r : routines(call.qualifier(), call.name(), here, schemas)) {
                String line = line(r, call.argument());
                if (!lines.contains(line)) {
                    lines.add(line);
                }
            }
            return String.join("\n", lines);
        }).orElse("");
    }

    /** La descrizione del nome di una routine, di un package, di un sinonimo o di un tipo. */
    public Optional<String> hover(String qualifier, String name, Place here, List<String> schemas) {
        List<Routines.Routine> found = routines(qualifier, name, here, schemas);
        if (!found.isEmpty()) {
            return Optional.of(String.join("\n", found.stream().map(r -> line(r, -1)).distinct().toList()));
        }
        return qualifier != null ? Optional.empty() : find(name, here).map(n -> {
            String kind = "code.kind." + n.kind().name();
            return I18n.t(kind) + " " + n.name() + (n.detail() == null || n.detail().isBlank() ? "" : " · " + n.detail());
        });
    }

    static String line(Routines.Routine r, int current) {
        List<String> params = new ArrayList<>();
        for (int i = 0; i < r.parameters().size(); i++) {
            Routines.Parameter p = r.parameters().get(i);
            String value = p.defaultText() != null ? " = " + p.defaultText() : p.hasDefault() && !p.name().startsWith("@") ? " = …" : "";
            String one = (p.name().isEmpty() ? "" : p.name() + " ") + p.direction() + " " + p.type() + value;
            params.add(i == current ? "«" + one + "»" : one);
        }
        return (r.pack() == null ? "" : r.pack() + ".") + r.name() + "(" + String.join(", ", params) + ")"
                + (r.returnType() == null ? "" : " → " + r.returnType());
    }

    private List<Routines.Routine> routines(String qualifier, String name, Place here, List<String> schemas) {
        if (qualifier != null) {
            String schema = named(schemas, qualifier);
            if (schema == null) {
                return find(qualifier, here).filter(n -> n.kind() == MetaKind.PACKAGE)
                        .map(pack -> describe(pack).stream().filter(r -> r.name().equalsIgnoreCase(bare(name)))
                                .toList())
                        .orElse(List.of());
            }
            here = new Place(here.catalog(), schema);
        }
        return find(name, here).filter(n -> n.kind() == MetaKind.PROCEDURE || n.kind() == MetaKind.FUNCTION)
                .map(this::describe).orElse(List.of());
    }

    /** L'oggetto con quel nome; di un sinonimo, quello a cui porta. */
    private Optional<MetaNode> find(String name, Place here) {
        Optional<MetaNode> found = objects(here).stream().filter(n -> n.name().equalsIgnoreCase(bare(name)))
                .findFirst();
        if (found.isEmpty() || found.get().kind() != MetaKind.SYNONYM) {
            return found;
        }
        List<String> target = target(found.get().detail());
        if (target.isEmpty()) {
            return found;
        }
        String last = target.getLast();
        Place there = target.size() < 2 ? here : new Place(here.catalog(), target.get(target.size() - 2));
        return objects(there).stream().filter(n -> n.kind() != MetaKind.SYNONYM && n.name().equalsIgnoreCase(last))
                .findFirst().or(() -> found);
    }

    /** Le parti di un nome come «SCHEMA.NOME» o «[dbo].[nome]». */
    static List<String> target(String detail) {
        if (detail == null || detail.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : detail.split("\\.")) {
            out.add(bare(part));
        }
        return out;
    }

    private static String bare(String name) {
        String n = name.strip();
        return n.length() > 1 && "[\"`".indexOf(n.charAt(0)) >= 0 ? n.substring(1, n.length() - 1) : n;
    }

    private static String named(List<String> schemas, String name) {
        return schemas.stream().filter(s -> s.equalsIgnoreCase(bare(name))).findFirst().orElse(null);
    }

    private static void add(List<CompletionItem> out, CompletionItem item) {
        if (!out.contains(item)) {
            out.add(item);
        }
    }

    private static boolean wordPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '@' || c == '$' || c == '#';
    }

    private List<MetaNode> objects(Place place) {
        return cached(objects, place, md -> md.codeObjects(place.catalog(), place.schema()));
    }

    private List<Routines.Routine> describe(MetaNode node) {
        return cached(routines, node, md -> md.routineParameters(node));
    }

    /** Ciò che c'è; la prima richiesta avvia la lettura e intanto risponde vuoto. */
    private <K, V> List<V> cached(Map<K, List<V>> map, K key,
            java.util.function.Function<MetadataService, CompletableFuture<List<V>>> read) {
        long now = app.sessions().metadataCache(profile.id()).generation();
        if (now != generation) {
            generation = now;
            objects.clear();
            routines.clear();
        }
        List<V> found = map.get(key);
        if (found != null) {
            return found;
        }
        metadata().ifPresent(md -> {
            map.put(key, List.of());
            read.apply(md).whenComplete((values, error) -> Platform.runLater(() -> {
                // Un errore (permesso mancante, motore senza la vista) resta «nessun suggerimento».
                if (values != null && !values.isEmpty()) {
                    map.put(key, values);
                    loaded.run();
                }
            }));
        });
        return List.of();
    }

    /** Solo una connessione già aperta: suggerire non ne apre una. */
    private Optional<MetadataService> metadata() {
        Optional<DatabaseSession> session = app.sessions().session(profile.id()).or(() -> app.sessions().all()
                .stream().filter(s -> s.profile().id().equals(profile.id())).findFirst());
        try {
            return session.isEmpty() ? Optional.empty() : Optional.of(session.get().metadata());
        } catch (DatabaseException e) {
            return Optional.empty();
        }
    }
}
