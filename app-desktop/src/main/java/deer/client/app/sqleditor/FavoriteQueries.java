package deer.client.app.sqleditor;

import deer.client.core.JsonFileStore;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.Parameter;
import deer.client.sqltools.SqlParameters;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Le query preferite, in {@code favorites.json} nella cartella di
 * configurazione: una query con un nome, una descrizione e parametri con
 * nome ({@code :cliente}, {@code ${anno}}), da eseguire con un clic chiedendo
 * solo i valori. Una preferita vale per una connessione o per tutte. Sicura tra
 * thread; le letture non aspettano una scrittura in corso.
 */
public final class FavoriteQueries {
    /** Il nome del file nella cartella. */
    public static final String FILE_NAME = "favorites.json";

    /**
     * Una query preferita.
     *
     * @param id identificatore stabile
     * @param name il nome, come compare nel menu
     * @param description che cosa fa, per chi non scrive SQL; può essere vuota
     * @param sql il testo, con i parametri
     * @param connectionId la connessione per cui vale, o {@code null} per tutte
     */
    public record Favorite(String id, String name, String description, String sql, String connectionId) {
        public Favorite {
            id = id == null || id.isBlank() ? UUID.randomUUID().toString() : id;
            name = name == null ? "" : name.strip();
            description = description == null ? "" : description.strip();
            sql = sql == null ? "" : sql;
            connectionId = connectionId == null || connectionId.isBlank() ? null : connectionId;
        }

        /** @return vero se vale per tutte le connessioni */
        public boolean global() {
            return connectionId == null;
        }

        /**
         * I nomi dei parametri, nell'ordine in cui compaiono, senza ripetizioni.
         *
         * @param flavor il dialetto, per riconoscere i parametri
         * @return i nomi
         */
        public List<String> parameters(SqlFlavor flavor) {
            LinkedHashSet<String> names = new LinkedHashSet<>();
            for (Parameter p : SqlParameters.find(sql, flavor)) {
                names.add(p.name());
            }
            return List.copyOf(names);
        }
    }

    /** Il contenuto del file. */
    record Document(int format, List<Favorite> favorites) {}

    private final JsonFileStore<Document> store;
    private volatile List<Favorite> favorites;

    /**
     * Legge le preferite dalla cartella; se il file non c'è parte vuota.
     *
     * @param folder la cartella di configurazione
     */
    public FavoriteQueries(Path folder) {
        this.store = new JsonFileStore<>(folder.resolve(FILE_NAME), Document.class);
        List<Favorite> read;
        try {
            read = store.read().map(Document::favorites).orElse(List.of());
        } catch (IOException | RuntimeException e) {
            read = List.of();
        }
        favorites = read == null ? List.of() : List.copyOf(read);
    }

    /** @return tutte le preferite, in ordine */
    public List<Favorite> all() {
        return favorites;
    }

    /**
     * Le preferite per una connessione: le sue e quelle per tutte.
     *
     * @param connectionId la connessione, o {@code null} per le sole globali
     * @return le preferite, in ordine
     */
    public List<Favorite> forConnection(String connectionId) {
        return favorites.stream().filter(f -> f.global() || f.connectionId().equals(connectionId)).toList();
    }

    /**
     * La preferita con questo identificatore.
     *
     * @param id l'identificatore
     * @return la preferita, vuota se non c'è
     */
    public Optional<Favorite> byId(String id) {
        return favorites.stream().filter(f -> f.id().equals(id)).findFirst();
    }

    /**
     * Aggiunge o sostituisce (per identificatore) una preferita e salva.
     *
     * @param favorite la preferita
     * @throws IOException se il file non si scrive
     */
    public synchronized void put(Favorite favorite) throws IOException {
        List<Favorite> next = new ArrayList<>(favorites);
        next.removeIf(f -> f.id().equals(favorite.id()));
        int at = indexOf(favorite.id());
        next.add(at < 0 ? next.size() : Math.min(at, next.size()), favorite);
        write(next);
    }

    /**
     * Toglie una preferita e salva.
     *
     * @param id l'identificatore
     * @throws IOException se il file non si scrive
     */
    public synchronized void remove(String id) throws IOException {
        List<Favorite> next = new ArrayList<>(favorites);
        next.removeIf(f -> f.id().equals(id));
        write(next);
    }

    private int indexOf(String id) {
        for (int i = 0; i < favorites.size(); i++) {
            if (favorites.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    private void write(List<Favorite> next) throws IOException {
        store.write(new Document(1, next));
        favorites = List.copyOf(next);
    }

    /** @return il file delle preferite */
    public Path file() {
        return store.file();
    }
}
