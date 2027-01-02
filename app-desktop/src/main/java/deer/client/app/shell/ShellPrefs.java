package deer.client.app.shell;

import java.util.List;
import java.util.Map;

/**
 * Le preferenze della finestra che non stanno in {@code settings.json}: la
 * barra degli strumenti, le scorciatoie scelte dall'utente, la modalità
 * presentazione, il ripristino dei risultati, il primo avvio e il workspace
 * in uso. Stanno in {@code shell.json}, nella cartella di configurazione.
 *
 * @param toolbar i comandi della barra, in ordine; {@code null} per quelli predefiniti
 *     ({@link Toolbars#DEFAULT}); {@code |} è un separatore, {@code ~} lo spazio che spinge a destra
 * @param shortcuts le scorciatoie cambiate: comando → combinazione; la stringa vuota toglie la scorciatoia
 * @param presentation la modalità presentazione è accesa
 * @param restoreResults alla riapertura gli editor mostrano l'ultimo risultato salvato; {@code null} vale sì
 * @param firstRunDone il primo avvio (database d'esempio e giro guidato) è già stato proposto
 * @param workspace il workspace in uso; vuoto per quello predefinito
 * @param showHome la pagina iniziale si vede quando non c'è nessuna scheda aperta; {@code null} vale sì
 * @param lastUsed quando ogni connessione si è aperta l'ultima volta: id → millisecondi dal 1970
 * @param folders l'ultima cartella scelta per tipo di operazione ({@link FileDialogs.Kind}), e con
 *     {@code last} l'ultima di tutte
 */
public record ShellPrefs(List<String> toolbar, Map<String, String> shortcuts, boolean presentation,
        Boolean restoreResults, boolean firstRunDone, String workspace, Boolean showHome,
        Map<String, Long> lastUsed, Map<String, String> folders, Integer uiScale, Boolean highContrast,
        Boolean reducedMotion) {

    /** Quante connessioni usate di recente si ricordano. */
    public static final int MAX_LAST_USED = 50;

    /** Nessuna scelta: tutto come da predefinito. */
    public static ShellPrefs defaults() {
        return new ShellPrefs(null, Map.of(), false, true, false, "", true, Map.of(), Map.of(), null, null, null);
    }

    /** Senza {@code null} dove serve un valore. */
    public ShellPrefs normalized() {
        return new ShellPrefs(toolbar == null ? null : List.copyOf(toolbar),
                shortcuts == null ? Map.of() : Map.copyOf(shortcuts), presentation,
                restoreResults == null || restoreResults, firstRunDone, workspace == null ? "" : workspace.strip(),
                showHome == null || showHome, lastUsed == null ? Map.of() : Map.copyOf(lastUsed),
                folders == null ? Map.of() : Map.copyOf(folders), uiScale, highContrast,
                reducedMotion);
    }

    /** Scala dell'interfaccia in percento, da 100 a 200. */
    public int scale() {
        return uiScale == null ? 100 : Math.clamp(uiScale, 100, 200);
    }

    public boolean contrast() {
        return highContrast != null && highContrast;
    }

    /** {@code reducedMotion} null: si segue il sistema. */
    public ShellPrefs withAppearance(int scale, boolean contrast, Boolean motion) {
        return new ShellPrefs(toolbar, shortcuts, presentation, restoreResults, firstRunDone, workspace, showHome,
                lastUsed, folders, scale, contrast, motion);
    }

    /** Vero se gli editor ripristinano l'ultimo risultato. */
    public boolean restoresResults() {
        return restoreResults == null || restoreResults;
    }

    /** Vero se la pagina iniziale si mostra quando non c'è nessuna scheda aperta. */
    public boolean showsHome() {
        return showHome == null || showHome;
    }

    public ShellPrefs withToolbar(List<String> t) {
        return new ShellPrefs(t, shortcuts, presentation, restoreResults, firstRunDone, workspace, showHome, lastUsed, folders, uiScale, highContrast,
                reducedMotion);
    }

    public ShellPrefs withShortcuts(Map<String, String> s) {
        return new ShellPrefs(toolbar, s, presentation, restoreResults, firstRunDone, workspace, showHome, lastUsed, folders, uiScale, highContrast,
                reducedMotion);
    }

    public ShellPrefs withPresentation(boolean p) {
        return new ShellPrefs(toolbar, shortcuts, p, restoreResults, firstRunDone, workspace, showHome, lastUsed, folders, uiScale, highContrast,
                reducedMotion);
    }

    public ShellPrefs withRestoreResults(boolean r) {
        return new ShellPrefs(toolbar, shortcuts, presentation, r, firstRunDone, workspace, showHome, lastUsed, folders, uiScale, highContrast,
                reducedMotion);
    }

    public ShellPrefs withFirstRunDone(boolean d) {
        return new ShellPrefs(toolbar, shortcuts, presentation, restoreResults, d, workspace, showHome, lastUsed, folders, uiScale, highContrast,
                reducedMotion);
    }

    public ShellPrefs withWorkspace(String w) {
        return new ShellPrefs(toolbar, shortcuts, presentation, restoreResults, firstRunDone, w, showHome, lastUsed, folders, uiScale, highContrast,
                reducedMotion);
    }

    public ShellPrefs withShowHome(boolean h) {
        return new ShellPrefs(toolbar, shortcuts, presentation, restoreResults, firstRunDone, workspace, h, lastUsed, folders, uiScale, highContrast,
                reducedMotion);
    }

    /**
     * Con la connessione usata adesso: le più vecchie oltre
     * {@link #MAX_LAST_USED} si dimenticano.
     */
    public ShellPrefs withUsed(String connectionId, long when) {
        java.util.Map<String, Long> next = new java.util.HashMap<>(lastUsed == null ? Map.of() : lastUsed);
        next.put(connectionId, when);
        if (next.size() > MAX_LAST_USED) {
            next.entrySet().stream().sorted(Map.Entry.comparingByValue()).limit(next.size() - MAX_LAST_USED)
                    .map(Map.Entry::getKey).toList().forEach(next::remove);
        }
        return new ShellPrefs(toolbar, shortcuts, presentation, restoreResults, firstRunDone, workspace, showHome,
                next, folders, uiScale, highContrast,
                reducedMotion);
    }

    /** Con questa cartella per un tipo di operazione. */
    ShellPrefs withFolder(String kind, String folder) {
        java.util.Map<String, String> next = new java.util.HashMap<>(folders == null ? Map.of() : folders);
        next.put(kind, folder);
        return new ShellPrefs(toolbar, shortcuts, presentation, restoreResults, firstRunDone, workspace, showHome,
                lastUsed, next, uiScale, highContrast,
                reducedMotion);
    }
}
