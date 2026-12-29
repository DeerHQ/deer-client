package deer.client.app.ai;

import deer.client.ai.AiConfig;
import deer.client.ai.AiException;
import deer.client.ai.AiProblem;
import deer.client.ai.AiPrompt;
import deer.client.ai.AiProvider;
import deer.client.ai.AiProviders;
import deer.client.ai.ChatReply;
import deer.client.ai.ChatRequest;
import deer.client.ai.ExplainedAiException;
import deer.client.ai.PromptBuilder;
import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import deer.client.platform.CredentialException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.application.Platform;

/**
 * Le chiamate al provider fatte dalle funzioni AI: la chiave si legge fuori
 * dal thread dell'interfaccia e si chiude appena la risposta finisce; la
 * chiamata compare tra le attività in background e si annulla da lì o dal
 * pulsante di chi l'ha avviata. I pezzi della risposta arrivano sul thread
 * dell'interfaccia.
 */
public final class AiCalls {
    private AiCalls() {}

    /** Il costruttore dei prompt nella lingua dell'interfaccia. */
    public static PromptBuilder builder() {
        return new PromptBuilder(answerLanguage());
    }

    /** La lingua dell'interfaccia col suo nome inglese, come la vuole il prompt. */
    static String answerLanguage() {
        return I18n.locale().getDisplayLanguage(Locale.ENGLISH);
    }

    /**
     * Manda una richiesta della conversazione.
     *
     * @param onText riceve i pezzi del testo sul thread dell'interfaccia; può essere {@code null}
     * @return la risposta; annullarla interrompe la richiesta
     */
    public static CompletableFuture<ChatReply> chat(AppContext app, ChatRequest request, Consumer<String> onText) {
        return chat(app, null, request, onText);
    }

    /** Usa la configurazione della richiesta, se il chiamante l'ha già letta per indicare il modello. */
    static CompletableFuture<ChatReply> chat(AppContext app, AiConfig selected, ChatRequest request,
            Consumer<String> onText) {
        // Ogni richiesta al modello passa da qui: la policy che vieta l'assistente vale per tutte,
        // anche per «Descrivi con AI» e la chat.
        if (deer.client.app.tools.AdminGuard.aiForbidden()) {
            return CompletableFuture.failedFuture(new AiException(I18n.t("admin.aiForbidden")));
        }
        AiConfig cfg = selected == null ? AiSettings.load(app) : selected;
        AtomicReference<CompletableFuture<ChatReply>> inner = new AtomicReference<>();
        CompletableFuture<ChatReply> call = CompletableFuture.supplyAsync(() -> {
            try {
                return AiSettings.key(app, cfg);
            } catch (CredentialException e) {
                throw new CompletionException(new AiException(I18n.t("ai.keyUnreadable")));
            }
        }, app.background()).thenComposeAsync(key -> {
            // Creare il provider può accendere il modello sul computer: mai sul thread che manda.
            AiProvider provider;
            try {
                provider = AiProviders.create(cfg, key.orElse(null));
            } catch (AiException e) {
                key.ifPresent(Secret::close);
                return CompletableFuture.failedFuture(e);
            }
            CompletableFuture<ChatReply> f = provider.chat(request, onText == null ? null : fx(onText));
            inner.set(f);
            return f.whenComplete((r, e) -> key.ifPresent(Secret::close));
        }, app.background());
        CompletableFuture<ChatReply> tracked = new CompletableFuture<>();
        call.whenComplete((r, e) -> {
            if (e != null) {
                tracked.completeExceptionally(e);
            } else {
                tracked.complete(r);
            }
        });
        tracked.whenComplete((r, e) -> {
            if (tracked.isCancelled()) {
                call.cancel(true);
                CompletableFuture<ChatReply> f = inner.get();
                if (f != null) {
                    f.cancel(true);
                }
            }
        });
        app.tasks().track(I18n.t("ai.task"), tracked);
        return tracked;
    }

    /** Manda un prompt e ne riceve il testo a pezzi. */
    public static CompletableFuture<String> send(AppContext app, AiPrompt prompt, Consumer<String> onText) {
        CompletableFuture<ChatReply> reply = chat(app, ChatRequest.of(prompt), onText);
        // Chi manda un prompt solo usa il testo così com'è: a metà non va dato per buono.
        CompletableFuture<String> text = reply.thenCompose(r -> r.truncated()
                ? CompletableFuture.failedFuture(new ExplainedAiException(Explanation.of(AiProblem.TOKEN_LIMIT)))
                : CompletableFuture.completedFuture(r.text()));
        text.whenComplete((r, e) -> {
            if (text.isCancelled()) {
                reply.cancel(true);
            }
        });
        return text;
    }

    /** I modelli del provider configurato; con un'altra configurazione per le preferenze. */
    public static CompletableFuture<List<String>> models(AppContext app, AiConfig cfg) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return AiSettings.key(app, cfg);
            } catch (CredentialException e) {
                throw new CompletionException(new AiException(I18n.t("ai.keyUnreadable")));
            }
        }, app.background()).thenComposeAsync(key -> {
            try {
                return AiProviders.forCatalog(cfg, key.orElse(null)).models()
                        .whenComplete((r, e) -> key.ifPresent(Secret::close));
            } catch (AiException e) {
                key.ifPresent(Secret::close);
                return CompletableFuture.failedFuture(e);
            }
        }, app.background());
    }

    /** Il motivo per cui non si può mandare, o vuoto. */
    public static Optional<String> problem(AppContext app) {
        if (deer.client.app.tools.AdminGuard.aiForbidden()) {
            return Optional.of(I18n.t("admin.aiForbidden"));
        }
        return AiSettings.problem(app);
    }

    /** Passa i pezzi al thread dell'interfaccia, mettendo insieme quelli che arrivano mentre aspetta. */
    private static Consumer<String> fx(Consumer<String> onText) {
        StringBuilder pending = new StringBuilder();
        return delta -> {
            boolean schedule;
            synchronized (pending) {
                schedule = pending.isEmpty();
                pending.append(delta);
            }
            if (schedule) {
                Platform.runLater(() -> {
                    String chunk;
                    synchronized (pending) {
                        chunk = pending.toString();
                        pending.setLength(0);
                    }
                    if (!chunk.isEmpty()) {
                        onText.accept(chunk);
                    }
                });
            }
        };
    }
}
