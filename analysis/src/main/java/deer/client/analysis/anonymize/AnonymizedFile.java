package deer.client.analysis.anonymize;

import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Il database locale in cui va una copia anonimizzata. Aprirlo basta a crearlo: finché la copia non è confermata, uno
 * che non c'è non si tocca.
 *
 * @param profile il profilo che apre il file; il suo database è {@code file}
 * @param file il file che il motore usa davvero ({@link DatabasePlugin#databaseFile})
 */
public record AnonymizedFile(ConnectionProfile profile, Path file) {

    /**
     * Che cosa farebbe la copia.
     *
     * @param plugin il motore del file
     * @param steps una tabella per passo
     * @param hadData vero se il file c'è già e non è vuoto
     */
    public record Plan(DatabasePlugin plugin, List<AnonymizedCopy.Step> steps, boolean hadData) {}

    /**
     * Guarda la destinazione e la richiude. Se il file non c'è, si guarda un database vuoto dello stesso motore in una
     * cartella temporanea, che poi si toglie. Non sul thread dell'interfaccia.
     */
    public Plan plan(ConnectionFactory factory, AnonymizedCopy copy) throws DatabaseException, IOException {
        if (Files.exists(file)) {
            // Prima di aprirlo: il motore può scriverci qualcosa di suo.
            boolean hadData = hasData();
            return plan(factory, profile, copy, hadData);
        }
        Path empty = Files.createTempDirectory("deer-anonima");
        try {
            // Lo stesso nome: per alcuni motori è anche quello del catalogo.
            return plan(factory, withDatabase(empty.resolve(file.getFileName())), copy, false);
        } finally {
            delete(empty);
        }
    }

    private static Plan plan(ConnectionFactory factory, ConnectionProfile profile, AnonymizedCopy copy,
            boolean hadData) throws DatabaseException {
        try (DatabaseSession s = factory.open(profile, null)) {
            return new Plan(s.plugin(), copy.prepare(s, null, null), hadData);
        }
    }

    /** Apre il file per scriverci, e lo crea se manca. Non sul thread dell'interfaccia. */
    public DatabaseSession open(ConnectionFactory factory) throws DatabaseException, IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        return factory.open(profile, null);
    }

    /** Vero anche quando non si riesce a saperlo: la conferma avvisa. */
    private boolean hasData() {
        try {
            return Files.size(file) > 0;
        } catch (IOException e) {
            return true;
        }
    }

    private ConnectionProfile withDatabase(Path database) {
        return new ConnectionProfile("anonima-" + UUID.randomUUID(), profile.name(), profile.driverId(),
                profile.host(), profile.port(), database.toString(), profile.user(), "", profile.properties(),
                profile.environment(), profile.folder(), false, true, false);
    }

    private static void delete(Path folder) throws IOException {
        List<Path> all;
        try (Stream<Path> files = Files.walk(folder)) {
            all = files.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path p : all) {
            Files.deleteIfExists(p);
        }
    }
}
