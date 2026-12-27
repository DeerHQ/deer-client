package deer.client.app.sqleditor;

import deer.client.db.ServerMessage;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Le righe del pannello dell'output del server: ogni messaggio con l'ora in
 * cui è arrivato. Tiene al massimo {@link #MAX_LINES} righe, togliendo le
 * più vecchie.
 */
public final class ServerOutputLog {
    /** Righe tenute al massimo. */
    public static final int MAX_LINES = 50_000;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    /**
     * Una riga del pannello.
     *
     * @param time quando è arrivata
     * @param kind che cosa è
     * @param text il testo
     */
    public record Line(LocalTime time, ServerMessage.Kind kind, String text) {
        /**
         * La riga come si copia: ora, tipo e testo.
         *
         * @return il testo
         */
        public String format() {
            String tag = switch (kind) {
                case OUTPUT -> "";
                case NOTICE -> "[NOTICE] ";
                case WARNING -> "[WARNING] ";
            };
            return time.format(TIME) + "  " + tag + text;
        }
    }

    private final List<Line> lines = new ArrayList<>();

    /**
     * I messaggi da mostrare dopo un'istruzione: quelli del server e, in più,
     * gli avvisi SQL che il server non ha già mandato con lo stesso testo.
     *
     * @param server i messaggi raccolti dal plugin
     * @param warnings gli avvisi SQL dell'istruzione
     * @return i messaggi, prima quelli del server
     */
    public static List<ServerMessage> merge(List<ServerMessage> server, List<String> warnings) {
        List<ServerMessage> out = new ArrayList<>(server);
        Set<String> seen = new HashSet<>();
        for (ServerMessage m : server) {
            seen.add(m.text());
        }
        for (String w : warnings) {
            if (w != null && seen.add(w)) {
                out.add(new ServerMessage(ServerMessage.Kind.WARNING, w));
            }
        }
        return out;
    }

    /**
     * Aggiunge i messaggi con l'ora data.
     *
     * @param time l'ora di arrivo
     * @param messages i messaggi
     * @return le righe aggiunte
     */
    public List<Line> add(LocalTime time, List<ServerMessage> messages) {
        List<Line> added = new ArrayList<>();
        for (ServerMessage m : messages) {
            // Un messaggio su più righe diventa più righe, con la stessa ora.
            for (String part : m.text().split("\\R", -1)) {
                added.add(new Line(time, m.kind(), part));
            }
        }
        lines.addAll(added);
        int extra = lines.size() - MAX_LINES;
        if (extra > 0) {
            lines.subList(0, extra).clear();
        }
        return added;
    }

    /**
     * Le righe, dalla più vecchia.
     *
     * @return una copia
     */
    public List<Line> lines() {
        return List.copyOf(lines);
    }

    /** Toglie tutte le righe. */
    public void clear() {
        lines.clear();
    }

    /**
     * Tutte le righe come testo, una per riga, per gli appunti.
     *
     * @return il testo
     */
    public String copyText() {
        StringBuilder sb = new StringBuilder();
        for (Line l : lines) {
            sb.append(l.format()).append('\n');
        }
        return sb.toString();
    }
}
