package deer.client.app.simulation;

import deer.client.ai.AiConfig;
import deer.client.ai.AiException;
import deer.client.ai.AiPrompt;
import deer.client.ai.AiProvider;
import deer.client.ai.AiProviders;
import deer.client.ai.ProviderPreset;
import deer.client.ai.local.LlamaEngine;
import deer.client.ai.local.LocalAi;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ai.LocalModelPane;
import deer.client.app.tools.AdminGuard;
import deer.client.core.SimulationMode;
import deer.client.simulation.SimulationException;
import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;

/**
 * Il modello interno per la simulazione: lo stesso {@link LocalAi} di
 * «Correggi», quindi un solo motore per tutta l'applicazione. Accendendo la
 * simulazione si guarda se c'è, se manca si chiede il consenso con la stessa
 * domanda delle preferenze, e si accende. Tutto fuori dal thread JavaFX; lo
 * stato si legge nel banner.
 *
 * <p>Lo stato si tocca solo sul thread JavaFX.
 */
final class InternalModel {
    /** Quanto può essere lunga una risposta: con la richiesta deve stare nel contesto del modello. */
    static final int MAX_TOKENS = 4_096;

    /** A che punto è il modello. */
    enum Step { NONE, LOOKING, MISSING, DOWNLOADING, STARTING, READY, FAILED }

    /**
     * Che cosa mostra il banner.
     *
     * @param problem il motivo, per {@link Step#FAILED}; vuoto altrimenti
     */
    record State(Step step, String problem) {
        State(Step step) {
            this(step, "");
        }

        /** Vero se c'è qualcosa da aspettare, e quindi da annullare. */
        boolean waiting() {
            return step == Step.LOOKING || step == Step.DOWNLOADING || step == Step.STARTING;
        }
    }

    private static final ReadOnlyObjectWrapper<State> STATE = new ReadOnlyObjectWrapper<>(new State(Step.NONE));
    /** Cambia a ogni richiesta e a ogni annullamento: ciò che arriva da una di prima non conta più. */
    private static int turn;

    private InternalModel() {}

    static ReadOnlyObjectProperty<State> state() {
        return STATE.getReadOnlyProperty();
    }

    /**
     * Prepara il modello, se la simulazione usa quello interno.
     *
     * @param offer vero per chiedere il consenso allo scaricamento se il modello manca
     */
    static void prepare(AppContext app, boolean offer) {
        if (Simulations.testing() || AdminGuard.aiForbidden() || SimulationMode.active().isEmpty()
                || offer && STATE.get().waiting()) {
            return;
        }
        int mine = ++turn;
        STATE.set(new State(Step.LOOKING));
        // Vuoto se la simulazione usa un servizio dell'utente. Sempre in un giro suo: la domanda è una finestra modale.
        Fx.on(Platform::runLater, CompletableFuture.supplyAsync(() -> SimulationPrefs.load(app).internal()
                ? Optional.of(local().status()) : Optional.<LocalAi.Status>empty(), app.background()), found -> {
                    if (mine == turn) {
                        found.ifPresentOrElse(s -> found(app, s, offer, mine), () -> STATE.set(new State(Step.NONE)));
                    }
                }, e -> failed(e, mine));
    }

    private static void found(AppContext app, LocalAi.Status status, boolean offer, int mine) {
        if (status.ready()) {
            start(app, mine);
            return;
        }
        if (!status.supported()) {
            STATE.set(new State(Step.FAILED, unsupported()));
            return;
        }
        if (status.externalServer().isPresent() && !status.engineReady()) {
            // Il motore indicato dall'utente non c'è: scaricare non lo farebbe comparire.
            STATE.set(new State(Step.FAILED, I18n.t("ai.local.externalMissing", status.externalServer().get())));
            return;
        }
        Optional<CompletableFuture<Void>> download = LocalModelPane.downloading();
        if (download.isEmpty() && offer) {
            download = LocalModelPane.offer(app, local(), status, Fx.owner());
            if (mine != turn) {
                // Mentre la domanda era aperta la simulazione si è spenta o è cambiata.
                return;
            }
        }
        if (download.isEmpty()) {
            STATE.set(new State(Step.MISSING));
            return;
        }
        STATE.set(new State(Step.DOWNLOADING));
        Fx.on(download.get(), done -> {
            if (mine == turn) {
                start(app, mine);
            }
        }, e -> {
            if (mine == turn && Fx.cancelled(e)) {
                STATE.set(new State(Step.MISSING));
            } else {
                failed(e, mine);
            }
        });
    }

    private static void start(AppContext app, int mine) {
        STATE.set(new State(Step.STARTING));
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                local().start();
            } catch (IOException e) {
                throw new CompletionException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CompletionException(e);
            }
        }, app.background()), done -> {
            if (mine == turn) {
                STATE.set(new State(Step.READY));
            }
        }, e -> failed(e, mine));
    }

    private static void failed(Throwable e, int mine) {
        if (mine == turn) {
            STATE.set(new State(Step.FAILED, Fx.message(e)));
        }
    }

    /** Il modello ha risposto: può essere stato scaricato dalle preferenze, dopo un no. */
    private static void answered() {
        Step step = STATE.get().step();
        if (step == Step.MISSING || step == Step.FAILED) {
            STATE.set(new State(Step.READY));
        }
    }

    /**
     * Smette di aspettare. Uno scaricamento si ferma; un motore che si sta già
     * accendendo finisce da solo, perché può servire anche a «Correggi».
     */
    static void cancel() {
        if (STATE.get().step() == Step.DOWNLOADING) {
            LocalModelPane.cancelDownload();
            return;
        }
        forget();
    }

    /** Nessuna simulazione è accesa: lo stato non serve più. Uno scaricamento va avanti tra le attività. */
    static void forget() {
        turn++;
        STATE.set(new State(Step.NONE));
    }

    private static LocalAi local() {
        return LocalAi.shared().orElseThrow(() -> new IllegalStateException(I18n.t("ai.local.unavailable")));
    }

    private static String unsupported() {
        return I18n.t("simulation.internal.unsupported",
                LlamaEngine.platform(System.getProperty("os.name"), System.getProperty("os.arch")));
    }

    /**
     * Manda una richiesta al modello interno, accendendolo se serve. Non
     * scarica mai niente: se il modello manca lo dice.
     *
     * @param schema lo schema JSON della risposta, o {@code null}
     */
    static CompletableFuture<String> ask(AppContext app, String system, String user, String schema) {
        CompletableFuture<String> out = new CompletableFuture<>();
        try {
            // Accendere il motore può durare minuti: non sul thread della simulazione, che deve potersi annullare.
            app.background().execute(() -> send(system, user, schema, out));
        } catch (RejectedExecutionException e) {
            out.completeExceptionally(e);
        }
        return out;
    }

    private static void send(String system, String user, String schema, CompletableFuture<String> out) {
        try {
            LocalAi.Status status = local().status();
            if (!status.ready()) {
                out.completeExceptionally(SimulationException.setup(status.supported()
                        ? I18n.t("simulation.internal.missing") : unsupported(), null));
                return;
            }
            AiProvider provider = AiProviders.create(AiConfig.of(ProviderPreset.DEER_AI, "", ""), null, null,
                    Simulations.MODEL_TIMEOUT);
            if (out.isDone()) {
                return;
            }
            CompletableFuture<String> call = provider.send(new AiPrompt(system, user, MAX_TOKENS, schema));
            out.whenComplete((r, e) -> {
                if (out.isCancelled()) {
                    call.cancel(true);
                }
            });
            call.whenComplete((r, e) -> {
                if (e != null) {
                    out.completeExceptionally(e);
                } else {
                    out.complete(r);
                    Fx.later(InternalModel::answered);
                }
            });
        } catch (AiException | RuntimeException e) {
            out.completeExceptionally(e);
        }
    }
}
