package deer.client.app.shell;

import deer.client.app.ui.Icon;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * La barra degli strumenti come elenco di comandi: quelli predefiniti,
 * l'icona di ognuno e le regole per un elenco scelto dall'utente.
 */
public final class Toolbars {
    /** Un separatore verticale. */
    public static final String SEPARATOR = "|";
    /** Lo spazio che spinge a destra i comandi dopo. */
    public static final String SPACER = "~";
    /** Il pulsante che passa dal tema chiaro allo scuro e viceversa. */
    public static final String THEME = "tool.theme";
    /** La modalità presentazione, accesa o spenta. */
    public static final String PRESENTATION = "menu.presentation";

    /** La barra di sempre: connessione ed editor, file, cronologia e palette, poi tema e preferenze. */
    public static final List<String> DEFAULT = List.of("menu.newConnection", "menu.newScript", SEPARATOR,
            "menu.open", "menu.save", "menu.saveAll", SEPARATOR, "menu.history", "menu.pending", "menu.palette",
            SPACER, THEME, "menu.preferences");

    /** I comandi che nella barra hanno anche un testo breve, oltre all'icona. */
    public static final Map<String, String> SHORT_TEXT = Map.of(
            "menu.newConnection", "tool.connection",
            "menu.newScript", "tool.editor",
            "menu.history", "tool.history",
            "menu.palette", "tool.palette");

    private static final Map<String, Icon> ICONS = Map.ofEntries(
            Map.entry("menu.newConnection", Icon.NEW_CONNECTION),
            Map.entry("menu.newScript", Icon.SQL_EDITOR),
            Map.entry("menu.newConsole", Icon.PALETTE),
            Map.entry("menu.open", Icon.FOLDER),
            Map.entry("menu.save", Icon.SAVE),
            Map.entry("menu.saveAll", Icon.SAVE_ALL),
            Map.entry("menu.history", Icon.HISTORY),
            Map.entry("menu.pending", Icon.PENDING),
            Map.entry("menu.palette", Icon.PALETTE),
            Map.entry(THEME, Icon.THEME),
            Map.entry("menu.preferences", Icon.SETTINGS),
            Map.entry("menu.run", Icon.RUN),
            Map.entry("menu.runScript", Icon.RUN_SCRIPT),
            Map.entry("menu.cancel", Icon.STOP),
            Map.entry("menu.commit", Icon.COMMIT),
            Map.entry("menu.rollback", Icon.ROLLBACK),
            Map.entry("editor.format", Icon.FORMAT),
            Map.entry("editor.explain", Icon.PLAN),
            Map.entry("editor.find", Icon.SEARCH),
            Map.entry("menu.search", Icon.SEARCH),
            Map.entry("menu.searchEverywhere", Icon.SEARCH),
            Map.entry("menu.queryLog", Icon.HISTORY),
            Map.entry("menu.compareSchemas", Icon.DIFF),
            Map.entry("menu.newTable", Icon.TABLE),
            Map.entry("menu.connect", Icon.DATABASE),
            Map.entry("menu.disconnect", Icon.CLOSE),
            Map.entry("menu.reconnect", Icon.REFRESH),
            Map.entry("menu.dataTransfer", Icon.EXPORT),
            Map.entry("menu.closeTab", Icon.CLOSE),
            Map.entry("menu.properties", Icon.INFO),
            Map.entry("menu.errorLog", Icon.INFO),
            Map.entry("menu.newWindow", Icon.EXTERNAL),
            Map.entry(PRESENTATION, Icon.PRESENTATION),
            Map.entry("menu.masking", Icon.PRIMARY_KEY),
            Map.entry("menu.docs", Icon.INFO));

    private Toolbars() {}

    /** L'icona di un comando nella barra; per i comandi senza un'icona propria, quella generica. */
    public static Icon icon(String id) {
        return ICONS.getOrDefault(id, Icon.MORE);
    }

    /**
     * L'elenco da usare: quello scelto, ripulito dai comandi che non esistono
     * più, dai doppioni e dai separatori in fila; quello predefinito se l'utente
     * non ha scelto.
     *
     * @param chosen l'elenco salvato, o {@code null}
     * @param known i comandi che esistono
     */
    public static List<String> effective(List<String> chosen, Set<String> known) {
        if (chosen == null) {
            return DEFAULT;
        }
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String id : chosen) {
            if (id == null) {
                continue;
            }
            boolean mark = id.equals(SEPARATOR) || id.equals(SPACER);
            if (mark) {
                if (id.equals(SPACER) && out.contains(SPACER)) {
                    continue;
                }
                if (!out.isEmpty() && out.getLast().equals(SEPARATOR) && id.equals(SEPARATOR)) {
                    continue;
                }
                out.add(id);
            } else if ((known.contains(id) || id.equals(THEME)) && seen.add(id)) {
                out.add(id);
            }
        }
        while (!out.isEmpty() && out.getLast().equals(SEPARATOR)) {
            out.removeLast();
        }
        while (!out.isEmpty() && out.getFirst().equals(SEPARATOR)) {
            out.removeFirst();
        }
        return List.copyOf(out);
    }
}
