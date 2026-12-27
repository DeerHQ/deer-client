package deer.client.ai;

/** Un pezzo di un messaggio della conversazione. */
public sealed interface ChatPart {

    /**
     * Testo.
     *
     * @param text il testo
     */
    record Text(String text) implements ChatPart {
        /** Mai {@code null}. */
        public Text {
            text = text == null ? "" : text;
        }
    }

    /**
     * Un'immagine allegata dall'utente, per i modelli che leggono le immagini.
     *
     * @param mediaType per esempio {@code image/png}
     * @param base64 i byte in Base64
     * @param name il nome del file, da mostrare
     */
    record Image(String mediaType, String base64, String name) implements ChatPart {}

    /**
     * Uno strumento che il modello chiede di usare. Non si esegue da solo:
     * l'utente lo vede e lo consente o lo rifiuta.
     *
     * @param id l'identificatore della chiamata, dal provider
     * @param name lo strumento
     * @param inputJson gli argomenti, come oggetto JSON
     */
    record ToolCall(String id, String name, String inputJson) implements ChatPart {
        /** Argomenti vuoti se mancano. */
        public ToolCall {
            inputJson = inputJson == null || inputJson.isBlank() ? "{}" : inputJson;
        }
    }

    /**
     * L'esito di uno strumento, che torna al modello.
     *
     * @param callId la chiamata a cui risponde
     * @param name lo strumento
     * @param content il testo dell'esito
     * @param error vero se lo strumento è fallito o l'utente l'ha rifiutato
     */
    record ToolResult(String callId, String name, String content, boolean error) implements ChatPart {}
}
