package deer.client.app.sync;

import com.fasterxml.jackson.databind.JsonNode;
import deer.client.app.Fx;
import deer.client.app.shell.Workspaces;
import deer.client.connections.ConnectionImport;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Esportazione e importazione del profilo in un file. L'importazione non
 * scrive nulla finché l'utente non ha visto l'anteprima: che cosa si
 * aggiunge, che cosa cambia, per categoria. Non toglie mai niente.
 */
public final class ProfileTransfer {

    /** Che cosa succede a un elemento del file. */
    public enum Change {
        /** Non c'è su questo computer: si aggiunge. */
        ADD,
        /** C'è con un altro valore: si sostituisce. */
        CHANGE,
        /** C'è uguale: non si tocca. */
        SAME
    }

    /**
     * Un elemento dell'anteprima.
     *
     * @param item l'elemento del file
     * @param change che cosa succede
     * @param current il valore di adesso, o {@code null} se non c'è
     * @param review i campi della connessione che non si importano senza conferma (comandi, URL, query
     *     d'avvio…); vuoto per gli altri elementi
     */
    public record Line(ProfileItem item, Change change, JsonNode current, List<ConnectionImport.Field> review) {
        public Line {
            review = List.copyOf(review);
        }
    }

    /**
     * L'anteprima di un'importazione, per categoria.
     *
     * @param lines gli elementi, per categoria, nell'ordine del file
     * @param written quando il file è stato scritto
     */
    public record Preview(Map<ProfileCategory, List<Line>> lines, Instant written) {
        /** Quanti elementi della categoria hanno quel cambiamento. */
        public long count(ProfileCategory c, Change change) {
            return lines.getOrDefault(c, List.of()).stream().filter(l -> l.change() == change).count();
        }

        /** Se si resta nel workspace aperto, il prossimo salvataggio riscrive il file appena importato. */
        boolean replacesWorkspace(Set<ProfileCategory> chosen, String current) {
            return !current.isEmpty() && chosen.contains(ProfileCategory.WORKSPACES)
                    && lines.getOrDefault(ProfileCategory.WORKSPACES, List.of()).stream()
                            .anyMatch(l -> l.change() != Change.SAME && Workspaces.sameName(l.item().key(), current));
        }

        /** Le connessioni con campi da confermare. */
        public List<Line> needingReview() {
            return lines.getOrDefault(ProfileCategory.CONNECTIONS, List.of()).stream()
                    .filter(l -> l.change() != Change.SAME && !l.review().isEmpty()).toList();
        }
    }

    /**
     * L'esito di un'importazione.
     *
     * @param added gli elementi aggiunti
     * @param changed gli elementi sostituiti
     * @param problems gli elementi non scritti, con il motivo
     * @param categories le categorie toccate
     */
    public record Result(List<ProfileItem> added, List<ProfileItem> changed, List<String> problems,
            Set<ProfileCategory> categories) {}

    private ProfileTransfer() {}

    /**
     * Scrive il profilo in un file.
     *
     * @param categories le categorie da esportare
     * @param passphrase la passphrase, o {@code null} per un file in chiaro
     * @return gli elementi scritti
     */
    public static List<ProfileItem> export(ProfileStores.Dirs dirs, Set<ProfileCategory> categories, Path target,
            char[] passphrase, int iterations) throws IOException {
        List<ProfileItem> items = List.copyOf(ProfileStores.readAll(dirs, categories).values());
        List<ProfileFile.Entry> entries = items.stream().map(i -> ProfileFile.Entry.of(i, 0)).toList();
        ProfileFile.write(target, new ProfileFile.Document("", "", Instant.now(), entries), passphrase, iterations);
        return items;
    }

    /** L'anteprima del documento letto, rispetto a ciò che c'è in {@code dirs}. */
    public static Preview preview(ProfileStores.Dirs dirs, ProfileFile.Document doc) throws IOException {
        Map<String, ProfileItem> local = ProfileStores.readAll(dirs, Set.of(ProfileCategory.values()));
        Map<ProfileCategory, List<Line>> out = new EnumMap<>(ProfileCategory.class);
        Map<String, ProfileItem> seen = new LinkedHashMap<>();
        for (ProfileFile.Entry e : doc.entries()) {
            e.item().ifPresent(i -> seen.put(i.id(), i));
        }
        for (ProfileItem i : seen.values()) {
            ProfileItem here = local.get(i.id());
            JsonNode value = i.value();
            if (i.category() == ProfileCategory.CONNECTIONS) {
                value = ProfileStores.cleanConnection(value);
                if (value == null) {
                    continue;
                }
                i = new ProfileItem(i.category(), i.key(), i.label(), value);
            }
            Change c = here == null ? Change.ADD : here.hash().equals(i.hash()) ? Change.SAME : Change.CHANGE;
            // L'importazione sostituisce la connessione: senza conferma toglie anche i campi già uguali.
            List<ConnectionImport.Field> fields = c == Change.SAME ? List.of() : review(i, null);
            out.computeIfAbsent(i.category(), k -> new ArrayList<>())
                    .add(new Line(i, c, here == null ? null : here.value(), fields));
        }
        return new Preview(out, doc.written());
    }

    /**
     * I campi della connessione del file che non si importano senza conferma,
     * e che non sono già uguali in quella di questo computer.
     */
    static List<ConnectionImport.Field> review(ProfileItem incoming, ProfileItem here) {
        if (incoming.category() != ProfileCategory.CONNECTIONS) {
            return List.of();
        }
        List<ConnectionImport.Finding> in = findings(incoming.value());
        List<ConnectionImport.Finding> now = here == null ? List.of() : findings(here.value());
        return in.stream().filter(f -> !now.contains(f)).map(ConnectionImport.Finding::field).distinct().toList();
    }

    private static List<ConnectionImport.Finding> findings(JsonNode value) {
        try {
            ConnectionProfile p = ProfileJson.convert(value, ConnectionProfile.class);
            return ConnectionImport.inspect(List.of(p), d -> true).getFirst().findings();
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    /**
     * La connessione da scrivere: com'è nel file se l'utente ha confermato i
     * campi da rivedere, altrimenti senza quei campi; mai con segreti.
     */
    static JsonNode connectionToWrite(JsonNode value, boolean keepReviewed) throws IOException {
        ConnectionProfile p = ProfileJson.convert(value, ConnectionProfile.class);
        ConnectionImport.Candidate c = ConnectionImport.inspect(List.of(p), d -> true).getFirst();
        if (!c.risky()) {
            return ProfileStores.cleanConnection(value);
        }
        return ProfileJson.tree(keepReviewed ? c.kept() : c.stripped());
    }

    /**
     * Scrive gli elementi delle categorie scelte che si aggiungono o cambiano.
     *
     * @param keepReviewed vero se l'utente ha confermato i campi da rivedere delle connessioni
     */
    public static Result apply(ProfileStores.Dirs dirs, Preview preview, Set<ProfileCategory> chosen,
            boolean keepReviewed) throws IOException {
        List<ProfileItem> added = new ArrayList<>();
        List<ProfileItem> changed = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        Set<ProfileCategory> touched = java.util.EnumSet.noneOf(ProfileCategory.class);
        for (ProfileCategory c : ProfileCategory.values()) {
            if (!chosen.contains(c)) {
                continue;
            }
            Map<String, JsonNode> upserts = new LinkedHashMap<>();
            for (Line l : preview.lines().getOrDefault(c, List.of())) {
                if (l.change() == Change.SAME) {
                    continue;
                }
                JsonNode v = l.item().value();
                if (c == ProfileCategory.CONNECTIONS) {
                    try {
                        v = connectionToWrite(v, keepReviewed);
                    } catch (IOException | RuntimeException e) {
                        problems.add(l.item().id() + ": " + Fx.message(e));
                        continue;
                    }
                }
                upserts.put(l.item().key(), v);
                (l.change() == Change.ADD ? added : changed).add(l.item());
            }
            if (!upserts.isEmpty()) {
                problems.addAll(ProfileStores.of(c).apply(dirs, upserts, Set.of()));
                touched.add(c);
            }
        }
        return new Result(added, changed, problems, touched);
    }
}
