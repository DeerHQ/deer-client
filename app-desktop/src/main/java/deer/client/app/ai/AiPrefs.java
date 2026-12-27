package deer.client.app.ai;

import deer.client.ai.PromptTemplate;
import deer.client.app.AppContext;
import deer.client.app.I18n;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Le preferenze del pannello AI e dei prompt salvati, ognuna in un file suo
 * nella cartella di configurazione: {@code ai-chat.json} e {@code ai-prompts.json}.
 * Stanno in memoria ({@link AiMemory}): un cambio vale subito e il file si
 * scrive in sottofondo; il future di chi salva porta l'errore.
 */
public final class AiPrefs {
    private AiPrefs() {}

    /**
     * Le scelte del pannello AI.
     *
     * @param saveConversations vero per salvare le conversazioni su questo computer (spento all'inizio)
     * @param agentTools vero per offrire al modello gli strumenti, che chiedono comunque un clic ciascuno
     */
    public record Chat(boolean saveConversations, boolean agentTools) {
        /** I valori iniziali: niente su disco, strumenti offerti. */
        public static Chat defaults() {
            return new Chat(false, true);
        }
    }

    /**
     * I prompt salvati.
     *
     * @param prompts i prompt, nell'ordine scelto
     */
    public record Prompts(List<PromptTemplate> prompts) {
        /** Copia la lista. */
        public Prompts {
            prompts = prompts == null ? List.of() : List.copyOf(prompts);
        }
    }

    /** Le scelte del pannello. */
    public static Chat chat(AppContext app) {
        return app.ai().chat().get().orElse(Chat.defaults());
    }

    /** Salva le scelte del pannello. */
    public static CompletableFuture<?> saveChat(AppContext app, Chat chat) {
        return app.ai().chat().set(chat);
    }

    /** I prompt salvati; la prima volta quelli proposti. */
    public static List<PromptTemplate> prompts(AppContext app) {
        return app.ai().prompts().get().map(Prompts::prompts).orElseGet(AiPrefs::defaultPrompts);
    }

    /** I prompt proposti la prima volta, nella lingua dell'interfaccia. */
    public static List<PromptTemplate> defaultPrompts() {
        // Le chiavi per intero: MessagesTest le cerca nei sorgenti.
        return List.of(
                new PromptTemplate(I18n.t("ai.prompts.default.optimize.name"),
                        I18n.t("ai.prompts.default.optimize.text")),
                new PromptTemplate(I18n.t("ai.prompts.default.explain.name"),
                        I18n.t("ai.prompts.default.explain.text")),
                new PromptTemplate(I18n.t("ai.prompts.default.comment.name"),
                        I18n.t("ai.prompts.default.comment.text")));
    }

    /** Salva i prompt. */
    public static CompletableFuture<?> savePrompts(AppContext app, List<PromptTemplate> prompts) {
        return app.ai().prompts().set(new Prompts(prompts));
    }
}
