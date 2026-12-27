package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.DriverReady;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DataFileEngine;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Il motore analitico locale che legge file di dati, ospita le query
 * federate e scrive Parquet: quello del primo plugin che ne ha uno
 * ({@link DatabasePlugin#dataFileEngine()}). Il suo driver si scarica solo con
 * il consenso dell'utente, come per una connessione; dove il driver non ha
 * la libreria nativa (per esempio macOS su Intel) le funzioni che lo usano
 * restano spente e dicono perché.
 */
public final class LocalEngine {
    private LocalEngine() {}

    /**
     * Il motore e il plugin che lo dà.
     *
     * @param plugin il plugin
     * @param files il motore
     */
    public record Engine(DatabasePlugin plugin, DataFileEngine files) {}

    /** Il motore locale, se un plugin lo dà. */
    public static Optional<Engine> find(AppContext app) {
        for (DatabasePlugin p : app.plugins().all()) {
            Optional<DataFileEngine> e = p.dataFileEngine();
            if (e.isPresent()) {
                return Optional.of(new Engine(p, e.get()));
            }
        }
        return Optional.empty();
    }

    /**
     * Perché il motore locale non si può usare qui, se non si può: nessun
     * plugin lo dà, o il suo driver non funziona su questo sistema.
     *
     * @return il motivo da mostrare, vuoto se il motore si può usare
     */
    public static Optional<String> unavailable(AppContext app) {
        Optional<Engine> e = find(app);
        if (e.isEmpty()) {
            return Optional.of(I18n.t("local.none"));
        }
        DatabasePlugin plugin = e.get().plugin();
        return plugin.unavailableHere().map(reason -> I18n.t("local.unavailable", plugin.displayName(),
                plugin.unavailableReason().map(ExplanationTexts::text).orElse(reason)));
    }

    /** Vero se il profilo è del motore locale. */
    public static boolean isEngineProfile(AppContext app, ConnectionProfile profile) {
        return find(app).map(e -> e.plugin().id().equals(profile.driverId())).orElse(false);
    }

    /**
     * Il motore pronto: c'è, funziona qui e il suo driver è scaricato (con
     * il consenso chiesto ora, se serve). Il driver si cerca sul disco in
     * background: chi apre, esporta o importa un file non ferma il thread
     * JavaFX.
     *
     * @param then riceve il motore sul thread JavaFX; non si chiama se manca, e il motivo l'utente l'ha già
     *     visto, o se l'utente non accetta il download
     */
    public static void whenReady(AppContext app, Consumer<Engine> then) {
        Optional<String> reason = unavailable(app);
        if (reason.isPresent()) {
            Fx.error(I18n.t("local.title"), reason.get());
            return;
        }
        Engine e = find(app).orElseThrow();
        Fx.on(DriverReady.ensure(app, e.plugin(), e.plugin().driverSource()), ready -> {
            if (ready) {
                then.accept(e);
            }
        }, error -> Fx.error(I18n.t("local.title"), error));
    }

    /**
     * Un profilo del motore su un file di database, con le proprietà che gli
     * vietano di scaricare estensioni.
     *
     * @param engine il motore
     * @param id l'identificatore del profilo
     * @param name il nome mostrato
     * @param database il file del database del motore
     */
    public static ConnectionProfile profile(Engine engine, String id, String name, Path database) {
        return new ConnectionProfile(id, name, engine.plugin().id(), "", 0, database.toAbsolutePath().toString(), "",
                "", Map.copyOf(engine.files().offlineProperties()), Environment.DEV, "", false, true, false);
    }

    /**
     * Un database del motore nuovo, in una cartella dei dati dell'applicazione.
     *
     * @param kind la sottocartella, per esempio {@code file-di-dati}
     * @param id l'identificatore del profilo, che dà il nome al file
     */
    public static Path databaseFile(AppContext app, String kind, String id) throws IOException {
        Path dir = Files.createDirectories(app.platform().directories().data().resolve(kind));
        return dir.resolve(id + ".db");
    }

    /** Un database d'appoggio temporaneo, per gli export: il file si toglie a fine lavoro. */
    public static Path temporaryDatabase(AppContext app) throws IOException {
        Path dir = Files.createDirectories(app.platform().directories().cache().resolve("motore-locale"));
        return dir.resolve("appoggio-" + UUID.randomUUID() + ".db");
    }

    /**
     * Apre una connessione JDBC diretta al database del motore, fuori dalle
     * sessioni: serve allo scrittore in blocco. In background.
     *
     * @param profile un profilo del motore
     * @return la connessione, da chiudere
     */
    public static Connection open(AppContext app, Engine engine, ConnectionProfile profile)
            throws SQLException, DatabaseException {
        Driver driver = app.drivers().driver(engine.plugin().driverSource(profile));
        Connection c = driver.connect(engine.plugin().jdbcUrl(profile), engine.plugin().connectionProperties(profile,
                null));
        if (c == null) {
            throw new SQLException(I18n.t("local.badUrl"));
        }
        return deer.client.core.perf.FxThreadGuard.wrap(c);
    }

    /** Toglie un database d'appoggio e i suoi file accessori (il registro delle scritture). */
    public static void deleteQuietly(Path database) {
        for (Path p : new Path[] {database, database.resolveSibling(database.getFileName() + ".wal")}) {
            try {
                Files.deleteIfExists(p);
            } catch (IOException ignored) {
                // Resta nella cartella della cache, che il sistema può ripulire.
            }
        }
    }
}
