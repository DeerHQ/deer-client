package deer.client.analysis.graph;

import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.TableInfo;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Le tabelle di uno o più schemi e le chiavi esterne tra loro, come grafo:
 * quanto ogni tabella è collegata, quali non hanno chiavi, e i percorsi di
 * join più corti tra due tabelle.
 */
public final class SchemaGraph {
    /** Stati massimi esplorati da {@link #paths}: oltre, la ricerca si ferma con quello che ha. */
    static final int MAX_STATES = 200_000;

    /**
     * Un passo di un percorso di join.
     *
     * @param from la tabella da cui si arriva
     * @param to la tabella a cui si va
     * @param link la chiave usata
     * @param forward vera se {@code from} è la tabella che punta, falsa se è quella puntata
     */
    public record Step(TableKey from, TableKey to, Link link, boolean forward) {}

    /**
     * Le chiavi di una tabella.
     *
     * @param table la tabella
     * @param incoming chiavi esterne che puntano a lei
     * @param outgoing chiavi esterne sue
     * @param hasPrimaryKey vera se ha una chiave primaria
     * @param hasUniqueIndex vera se ha un indice unico (si sa solo se gli indici sono stati letti)
     */
    public record Degree(TableKey table, int incoming, int outgoing, boolean hasPrimaryKey, boolean hasUniqueIndex) {
        /** Chiavi esterne in entrata e in uscita. */
        public int total() {
            return incoming + outgoing;
        }

        /** Vera se non ha chiave primaria, né indici unici, né chiavi esterne. */
        public boolean keyless() {
            return !hasPrimaryKey && !hasUniqueIndex && total() == 0;
        }
    }

    private final Map<TableKey, TableInfo> tables = new LinkedHashMap<>();
    private final Set<String> catalogs = new LinkedHashSet<>();
    private final List<Link> links = new ArrayList<>();
    private final Map<TableKey, List<Link>> adjacency = new HashMap<>();

    /**
     * Il grafo delle tabelle date, con le loro chiavi esterne e quelle virtuali.
     *
     * @param infos le tabelle lette dal catalogo
     * @param virtualLinks chiavi virtuali in più; quelle con tabelle che non ci sono si ignorano
     */
    public SchemaGraph(Collection<TableInfo> infos, Collection<Link> virtualLinks) {
        for (TableInfo info : infos) {
            TableKey key = TableKey.of(info.table());
            tables.put(key, info);
            catalogs.add(key.catalog());
        }
        for (TableInfo info : infos) {
            TableKey from = TableKey.of(info.table());
            for (ForeignKeyDef fk : info.foreignKeys()) {
                resolve(TableKey.of(fk.target(info.table()))).ifPresent(to ->
                        add(new Link(fk.name(), from, fk.columns(), to, fk.refColumns(), false)));
            }
        }
        for (Link v : virtualLinks) {
            // Una chiave virtuale non dice il catalogo: vale in ognuno che ha tutte e due le tabelle, mai tra due.
            for (String catalog : v.from().catalog() == null && v.to().catalog() == null ? catalogs
                    : Collections.<String>singleton(null)) {
                Optional<TableKey> from = resolve(in(catalog, v.from()));
                Optional<TableKey> to = resolve(in(catalog, v.to()));
                if (from.isPresent() && to.isPresent()) {
                    add(new Link(v.name(), from.get(), v.fromColumns(), to.get(), v.toColumns(), true));
                }
            }
        }
    }

    private static TableKey in(String catalog, TableKey key) {
        return catalog == null ? key : new TableKey(catalog, key.schema(), key.name());
    }

    private void add(Link link) {
        links.add(link);
        adjacency.computeIfAbsent(link.from(), k -> new ArrayList<>()).add(link);
        if (!link.to().equals(link.from())) {
            adjacency.computeIfAbsent(link.to(), k -> new ArrayList<>()).add(link);
        }
    }

    /**
     * La tabella del grafo con quella chiave, anche con maiuscole diverse.
     * Senza il catalogo, un nome che sta in più cataloghi non ne sceglie uno.
     */
    public Optional<TableKey> resolve(TableKey key) {
        if (tables.containsKey(key)) {
            return Optional.of(key);
        }
        List<TableKey> same = tables.keySet().stream().filter(k -> k.sameIgnoringCase(key)).toList();
        if (same.isEmpty() && key.schema().isEmpty()) {
            same = tables.keySet().stream().filter(k -> k.sameCatalog(key)
                    && k.name().equalsIgnoreCase(key.name())).toList();
        }
        TableKey first = same.isEmpty() ? null : same.getFirst();
        // Le maiuscole esatte vincono sulle altre, dove i nomi le distinguono.
        TableKey exact = same.stream().filter(k -> k.schema().equals(key.schema()) && k.name().equals(key.name()))
                .findFirst().orElse(first);
        boolean ambiguous = same.stream().anyMatch(k -> !Objects.equals(k.catalog(), exact.catalog()));
        return ambiguous ? Optional.empty() : Optional.ofNullable(exact);
    }

    /** Il nome da mostrare: con lo schema, se c'è, e con il catalogo se il grafo ne ha più di uno. */
    public String label(TableKey key) {
        return catalogs.size() > 1 && key.catalog() != null ? key.catalog() + "." + key.label() : key.label();
    }

    /** Vero se il grafo ha tabelle di più cataloghi. */
    public boolean severalCatalogs() {
        return catalogs.size() > 1;
    }

    /** La tabella con il nome scritto a mano, come lo dà {@link #label} o più corto se non è ambiguo. */
    public Optional<TableKey> find(String text) {
        String wanted = text.strip();
        return tables.keySet().stream().filter(k -> label(k).equals(wanted)).findFirst()
                .or(() -> tables.keySet().stream().filter(k -> label(k).equalsIgnoreCase(wanted)).findFirst())
                .or(() -> resolve(new TableKey(null, "", wanted)));
    }

    /** Le tabelle, nell'ordine in cui sono arrivate. */
    public List<TableKey> tables() {
        return List.copyOf(tables.keySet());
    }

    /** La struttura letta di una tabella. */
    public Optional<TableInfo> info(TableKey key) {
        return Optional.ofNullable(tables.get(key));
    }

    /** Tutte le chiavi, vere e virtuali. */
    public List<Link> links() {
        return List.copyOf(links);
    }

    /** Le chiavi di ogni tabella. */
    public List<Degree> degrees() {
        Map<TableKey, int[]> counts = new LinkedHashMap<>();
        tables.keySet().forEach(k -> counts.put(k, new int[2]));
        for (Link l : links) {
            counts.get(l.to())[0]++;
            counts.get(l.from())[1]++;
        }
        List<Degree> out = new ArrayList<>();
        counts.forEach((k, c) -> {
            TableInfo info = tables.get(k);
            boolean unique = info.indexes().stream().anyMatch(IndexDef::uniqueEverywhere);
            out.add(new Degree(k, c[0], c[1], !info.primaryKey().isEmpty(), unique));
        });
        return out;
    }

    /** Le tabelle più collegate, prima quelle con più chiavi esterne in entrata e in uscita. */
    public List<Degree> hubs(int limit) {
        return degrees().stream().filter(d -> d.total() > 0)
                .sorted(Comparator.comparingInt(Degree::total).reversed()
                        .thenComparing(d -> label(d.table()), String.CASE_INSENSITIVE_ORDER))
                .limit(limit).toList();
    }

    /** Le tabelle senza chiave primaria. */
    public List<TableKey> withoutPrimaryKey() {
        return degrees().stream().filter(d -> !d.hasPrimaryKey()).map(Degree::table).toList();
    }

    /** Le tabelle senza alcuna chiave: né primaria, né unica, né esterna. */
    public List<TableKey> keyless() {
        return degrees().stream().filter(Degree::keyless).map(Degree::table).toList();
    }

    /**
     * I percorsi più corti tra due tabelle attraverso le chiavi esterne, in
     * entrambe le direzioni, senza passare due volte dalla stessa tabella.
     * Prima i più corti; a parità di lunghezza, prima quelli con meno chiavi
     * virtuali.
     *
     * @param from la tabella di partenza
     * @param to la tabella d'arrivo
     * @param limit percorsi massimi
     * @param maxSteps passi massimi di un percorso
     * @return i percorsi, vuoto se le tabelle non sono collegate (o sono la stessa)
     */
    public List<List<Step>> paths(TableKey from, TableKey to, int limit, int maxSteps) {
        Optional<TableKey> a = resolve(from);
        Optional<TableKey> b = resolve(to);
        if (a.isEmpty() || b.isEmpty() || a.get().equals(b.get()) || limit <= 0) {
            return List.of();
        }
        List<List<Step>> found = new ArrayList<>();
        Deque<List<Step>> queue = new ArrayDeque<>();
        queue.add(List.of());
        int shortest = -1;
        int states = 0;
        while (!queue.isEmpty() && states < MAX_STATES) {
            List<Step> path = queue.poll();
            states++;
            if (shortest >= 0 && path.size() > shortest + 2) {
                break;
            }
            TableKey here = path.isEmpty() ? a.get() : path.getLast().to();
            if (path.size() >= maxSteps) {
                continue;
            }
            Set<TableKey> visited = new HashSet<>();
            visited.add(a.get());
            path.forEach(s -> visited.add(s.to()));
            for (Link l : adjacency.getOrDefault(here, List.of())) {
                List<Step> nexts = new ArrayList<>(2);
                if (l.from().equals(here)) {
                    nexts.add(new Step(here, l.to(), l, true));
                }
                if (l.to().equals(here)) {
                    nexts.add(new Step(here, l.from(), l, false));
                }
                for (Step s : nexts) {
                    if (visited.contains(s.to())) {
                        continue;
                    }
                    List<Step> longer = new ArrayList<>(path);
                    longer.add(s);
                    if (s.to().equals(b.get())) {
                        found.add(List.copyOf(longer));
                        if (shortest < 0) {
                            shortest = longer.size();
                        }
                    } else {
                        queue.add(longer);
                    }
                }
            }
        }
        return found.stream().sorted(Comparator.<List<Step>>comparingInt(List::size)
                .thenComparingLong(p -> p.stream().filter(s -> s.link().virtual()).count()))
                .limit(limit).toList();
    }

    /** Un percorso come catena da leggere: {@code ordini → clienti → paesi}. */
    public String chain(List<Step> path) {
        if (path.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder(label(path.getFirst().from()));
        for (Step s : path) {
            b.append(s.forward() ? " → " : " ← ").append(label(s.to()));
            if (s.link().virtual()) {
                b.append(" (virtuale)");
            }
        }
        return b.toString();
    }
}
