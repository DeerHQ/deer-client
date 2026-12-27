package deer.client.app.simulation;

import deer.client.ai.AiConfig;
import deer.client.ai.AiException;
import deer.client.ai.AiPrompt;
import deer.client.ai.AiProvider;
import deer.client.ai.AiProviders;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ai.AiMeta;
import deer.client.core.ClearSecrets;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.core.SimulationMode;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.MetadataService;
import deer.client.simulation.SchemaSource;
import deer.client.simulation.SimulationEngine;
import deer.client.simulation.SimulationException;
import deer.client.simulation.SimulationModel;
import deer.client.simulation.SimulationProblem;
import deer.client.simulation.SimulationResult;
import deer.client.simulation.SimulationSettings;
import deer.client.sql.SqlFlavor;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import javafx.beans.property.ReadOnlyIntegerProperty;
import javafx.beans.property.ReadOnlyIntegerWrapper;

/**
 * Le simulazioni aperte: un motore per connessione, condiviso dalle
 * schede di quella connessione, con il suo mondo. Il mondo vive finché
 * l'applicazione resta aperta: spegnere la simulazione non lo cancella, lo
 * cancella «Azzera simulazione».
 *
 * <p>Il modello è sempre un servizio su questo computer: un indirizzo che
 * non è locale si rifiuta prima di mandare qualsiasi cosa.
 */
public final class Simulations {
    /** La riga davanti alle istruzioni simulate nella cronologia. */
    public static final String HISTORY_MARK = "-- [simulato]";
    /** Il tempo massimo di una risposta del modello: un modello locale su una CPU è lento. */
    static final Duration MODEL_TIMEOUT = Duration.ofMinutes(5);
    /** Il limite della risposta del modello. */
    static final int MAX_TOKENS = 32_000;

    private static final Map<String, SimulationEngine> ENGINES = new ConcurrentHashMap<>();
    /** Le note sulla scala già scritte nell'Output, per connessione: una per tabella finché il mondo non si azzera. */
    private static final Map<String, Set<String>> ANNOUNCED = new ConcurrentHashMap<>();
    /** I modelli già trovati installati, per indirizzo e nome. */
    private static final Set<String> VERIFIED = ConcurrentHashMap.newKeySet();
    /** Cambia a ogni accensione, spegnimento o azzeramento, sul thread dell'interfaccia: le schede si aggiornano. */
    private static final ReadOnlyIntegerWrapper CHANGES = new ReadOnlyIntegerWrapper();
    /** Per le prove: un modello al posto del servizio locale. */
    private static volatile SimulationModel testModel;

    static {
        SimulationMode.addListener((id, on) -> Fx.later(() -> {
            CHANGES.set(CHANGES.get() + 1);
            if (SimulationMode.active().isEmpty()) {
                InternalModel.forget();
            }
        }));
    }

    private Simulations() {}

    /** Cambia quando una simulazione si accende, si spegne o si azzera. */
    public static ReadOnlyIntegerProperty changes() {
        return CHANGES.getReadOnlyProperty();
    }

    /** Vero se la simulazione della connessione è accesa. */
    public static boolean isOn(ConnectionProfile profile) {
        return profile != null && SimulationMode.isOn(profile.id());
    }

    /** Accende o spegne la simulazione della connessione. Si accende solo per scelta dell'utente. */
    public static void set(ConnectionProfile profile, boolean on) {
        if (profile != null) {
            SimulationMode.set(profile.id(), on);
        }
    }

    /**
     * Come {@link #set(ConnectionProfile, boolean)}, dal comando dell'utente:
     * accendendola si prepara anche il modello interno, se è quello scelto, e
     * se manca si chiede il consenso a scaricarlo. Sul thread JavaFX.
     */
    public static void set(AppContext app, ConnectionProfile profile, boolean on) {
        set(profile, on);
        if (on && profile != null) {
            InternalModel.prepare(app, true);
        }
    }

    /** Svuota il mondo della connessione: alla prossima query le tabelle si generano di nuovo. */
    public static CompletableFuture<Void> reset(ConnectionProfile profile) {
        if (profile != null) {
            ANNOUNCED.remove(profile.id());
        }
        SimulationEngine e = profile == null ? null : ENGINES.get(profile.id());
        CompletableFuture<Void> done = e == null ? CompletableFuture.completedFuture(null) : e.reset();
        return done.whenComplete((v, x) -> Fx.later(() -> CHANGES.set(CHANGES.get() + 1)));
    }

    /**
     * Dice se la nota sulla scala di {@code key} (la tabella, o il tipo di nota
     * quando non c'è una tabella) va scritta nell'Output: vero la prima volta,
     * falso finché il mondo della connessione non si azzera.
     */
    public static boolean announce(ConnectionProfile profile, String key) {
        return profile == null || ANNOUNCED.computeIfAbsent(profile.id(), id -> ConcurrentHashMap.newKeySet())
                .add(key);
    }

    /** Annulla l'istruzione simulata in corso della connessione. */
    public static void cancel(ConnectionProfile profile) {
        SimulationEngine e = profile == null ? null : ENGINES.get(profile.id());
        if (e != null) {
            e.cancel();
        }
    }

    /**
     * Esegue un'istruzione nel mondo simulato della connessione. Non apre e
     * non usa la sessione del database: lo schema arriva dalla connessione
     * dei metadati.
     *
     * @param activeSchema lo schema in uso nella scheda, per i nomi senza schema; {@code null} se non c'è
     */
    public static CompletableFuture<ExecutionResult> execute(AppContext app, ConnectionProfile profile,
            String activeSchema, String sql) {
        return simulate(app, profile, activeSchema, sql).thenApply(SimulationResult::result);
    }

    /**
     * Come {@link #execute}, con la scala dei numeri: se il catalogo
     * dà la stima delle righe di una tabella, conteggi e righe modificate
     * sono riportati alla scala del database vero, e la scala lo dice.
     *
     * @param activeSchema lo schema in uso nella scheda, per i nomi senza schema; {@code null} se non c'è
     */
    public static CompletableFuture<SimulationResult> simulate(AppContext app, ConnectionProfile profile,
            String activeSchema, String sql) {
        if (!isOn(profile)) {
            return CompletableFuture.failedFuture(new SimulationException(Explanation.of(SimulationProblem.OFF)));
        }
        SimulationEngine engine = engine(app, profile);
        return app.tasks().track(I18n.t("simulation.task"), engine.simulate(sql, activeSchema));
    }

    private static SimulationEngine engine(AppContext app, ConnectionProfile profile) {
        SimulationEngine existing = ENGINES.get(profile.id());
        if (existing != null) {
            return existing;
        }
        DatabasePlugin plugin = AiMeta.plugin(app, profile).orElse(null);
        SqlFlavor flavor = plugin == null ? SqlFlavor.STANDARD : plugin.flavor();
        SimulationEngine created = new SimulationEngine(schemaSource(app, profile), model(app),
                () -> settings(app), flavor, AiMeta.dialect(app, profile));
        SimulationEngine raced = ENGINES.putIfAbsent(profile.id(), created);
        if (raced != null) {
            created.close();
            return raced;
        }
        return created;
    }

    /** Le impostazioni per il motore; un modello delle prove risponde sempre a tutte le tabelle insieme. */
    private static SimulationSettings settings(AppContext app) {
        SimulationSettings s = SimulationPrefs.load(app).settings();
        return testing() ? new SimulationSettings(s.model(), s.rowsPerTable(), s.seed()) : s;
    }

    /**
     * Lo schema dal catalogo della connessione dei metadati: mai una riga di
     * dati. La richiesta parte dal thread dell'interfaccia, anche quando il
     * motore la fa dal suo: aprire la connessione può chiedere la password o
     * il consenso al driver, con una finestra.
     *
     * <p>Con lo schema arriva la stima delle righe, dalle statistiche
     * del catalogo e dalla stessa connessione dei metadati: mai dalla
     * connessione dell'editor, mai contando le righe.
     */
    static SchemaSource schemaSource(AppContext app, ConnectionProfile profile) {
        return new SchemaSource() {
            @Override
            public CompletableFuture<Optional<TableInfo>> table(String schema, String name) {
                return CompletableFuture.supplyAsync(() -> AiMeta.tableInfo(app, profile, schema, name), Fx::later)
                        .thenCompose(f -> f).thenApply((TableInfo info) ->
                                info == null || info.columns().isEmpty() ? Optional.<TableInfo>empty()
                                        : Optional.of(info));
            }

            @Override
            public CompletableFuture<OptionalLong> estimatedRows(TableInfo table) {
                return CompletableFuture.supplyAsync(() -> AiMeta.metadata(app, profile), Fx::later)
                        .thenCompose(f -> f).thenCompose(md -> catalogRows(md, table.table()));
            }
        };
    }

    /**
     * Le righe di una tabella secondo le statistiche del catalogo, lette
     * sulla connessione dei metadati con {@link DatabasePlugin#estimateTableRows}.
     * Una stima che non si legge è vuota, mai un errore: la simulazione va
     * avanti sui numeri del campione.
     */
    static CompletableFuture<OptionalLong> catalogRows(MetadataService metadata, MetaNode table) {
        return metadata.read((connection, plugin) -> plugin.estimateTableRows(connection, table))
                .exceptionally(e -> OptionalLong.empty());
    }

    /** Per le prove: il modello da usare al posto del servizio locale; {@code null} per tornare al servizio. */
    public static void useModelForTests(SimulationModel model) {
        testModel = model;
    }

    /** Vero se una prova ha messo il suo modello al posto di quello vero. */
    static boolean testing() {
        return testModel != null;
    }

    /** Vero se l'indirizzo è un servizio su questo computer. */
    public static boolean local(String baseUrl) {
        try {
            URI uri = URI.create(baseUrl == null ? "" : baseUrl.strip());
            return AiConfig.loopback(uri.getHost());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Il modello: quello interno o il servizio locale delle impostazioni. Con
     * un servizio, prima della prima richiesta controlla che risponda e che il
     * modello sia installato, e se no lo dice con le istruzioni per Ollama.
     */
    static SimulationModel model(AppContext app) {
        return new SimulationModel() {
            @Override
            public CompletableFuture<String> ask(String system, String user) {
                return ask(system, user, null);
            }

            @Override
            public CompletableFuture<String> ask(String system, String user, String schema) {
                return Simulations.ask(app, system, user, schema);
            }
        };
    }

    private static CompletableFuture<String> ask(AppContext app, String system, String user, String schema) {
        SimulationModel test = testModel;
        if (test != null) {
            return test.ask(system, user);
        }
        if (deer.client.app.tools.AdminGuard.aiForbidden()) {
            return CompletableFuture.failedFuture(new SimulationException(I18n.t("admin.aiForbidden")));
        }
        SimulationPrefs prefs = SimulationPrefs.load(app);
        if (prefs.internal()) {
            return InternalModel.ask(app, system, user, schema);
        }
        if (!local(prefs.baseUrl())) {
            return CompletableFuture.failedFuture(SimulationException.setup(I18n.t("simulation.notLocal",
                    ClearSecrets.hide(prefs.baseUrl())), null));
        }
        if (prefs.model().isEmpty()) {
            return CompletableFuture.failedFuture(SimulationException.setup(I18n.t("simulation.noModel"), null));
        }
        AiProvider provider;
        try {
            provider = AiProviders.create(prefs.config(), null, null, MODEL_TIMEOUT);
        } catch (AiException e) {
            return CompletableFuture.failedFuture(SimulationException.setup(Fx.message(e), e));
        }
        String key = prefs.baseUrl() + "|" + prefs.model();
        CompletableFuture<Void> ready = VERIFIED.contains(key) ? CompletableFuture.completedFuture(null)
                : provider.models().handle((List<String> models, Throwable e) -> {
                    if (e != null) {
                        throw new CompletionException(serviceDown(prefs));
                    }
                    if (!installed(models, prefs.model())) {
                        throw new CompletionException(SimulationException.setup(I18n.t(
                                "simulation.modelMissing", prefs.model()), null));
                    }
                    VERIFIED.add(key);
                    return null;
                });
        return ready.thenCompose(v -> provider.send(new AiPrompt(system, user, MAX_TOKENS)));
    }

    /** Il servizio non risponde: l'indirizzo si ripete senza utente e password. */
    static SimulationException serviceDown(SimulationPrefs prefs) {
        return SimulationException.setup(I18n.t("simulation.serviceDown", ClearSecrets.hide(prefs.baseUrl()),
                prefs.model()), null);
    }

    /** Vero se il modello è tra quelli del servizio; Ollama aggiunge {@code :latest} ai nomi senza versione. */
    static boolean installed(List<String> models, String model) {
        return models.stream().anyMatch(m -> m.equals(model) || m.equals(model + ":latest")
                || model.endsWith(":latest") && m.equals(model.substring(0, model.length() - 7)));
    }
}
