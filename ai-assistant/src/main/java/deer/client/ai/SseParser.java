package deer.client.ai;

import java.util.function.BiConsumer;

/**
 * Legge un flusso Server-Sent Events riga per riga: raccoglie {@code event:}
 * e {@code data:} e consegna l'evento alla riga vuota. Ignora i commenti
 * ({@code :}) e i campi che non usa.
 */
public final class SseParser {
    private final BiConsumer<String, String> onEvent;
    private String event = "";
    private final StringBuilder data = new StringBuilder();
    private boolean hasData;

    /**
     * @param onEvent riceve il nome dell'evento (vuoto se manca) e i dati
     */
    public SseParser(BiConsumer<String, String> onEvent) {
        this.onEvent = onEvent;
    }

    /** Una riga del flusso, senza il ritorno a capo. */
    public void line(String line) {
        if (line == null) {
            return;
        }
        String l = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
        if (l.isEmpty()) {
            dispatch();
            return;
        }
        if (l.startsWith(":")) {
            return;
        }
        int colon = l.indexOf(':');
        String field = colon < 0 ? l : l.substring(0, colon);
        String value = colon < 0 ? "" : l.substring(colon + 1);
        if (value.startsWith(" ")) {
            value = value.substring(1);
        }
        switch (field) {
            case "event" -> event = value;
            case "data" -> {
                if (hasData) {
                    data.append('\n');
                }
                data.append(value);
                hasData = true;
            }
            default -> {
                // id, retry e campi sconosciuti non servono.
            }
        }
    }

    /** Fine del flusso: consegna l'ultimo evento se non è chiuso da una riga vuota. */
    public void end() {
        dispatch();
    }

    private void dispatch() {
        if (hasData) {
            onEvent.accept(event, data.toString());
        }
        event = "";
        data.setLength(0);
        hasData = false;
    }
}
