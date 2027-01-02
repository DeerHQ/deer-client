package deer.client.app.sqleditor;

import deer.client.app.save.WriteBehind;
import deer.client.core.JsonFileStore;
import deer.client.sqltools.check.SqlLinter;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le preferenze della scrittura nell'editor SQL, in {@code scrittura.json}
 * nella cartella di configurazione: analisi mentre si scrive, linter e le sue
 * regole, tasti che accettano un completamento, modalità Vim, riga sopra le
 * istruzioni (code lens) e disposizione delle schede degli editor.
 *
 * @param analysis segna errori di sintassi, tabelle e colonne sconosciute mentre si scrive
 * @param lint mostra gli avvisi del linter
 * @param disabledRules le regole del linter spente, per nome ({@code select-star}...)
 * @param acceptKeys quali tasti accettano un completamento: {@code both}, {@code tab} o {@code enter}
 * @param vim modalità Vim
 * @param codeLens la riga «Esegui · Spiega · ultimo» sopra ogni istruzione
 * @param tabLayout le schede degli editor: {@code single} (una riga), {@code wrap} (più righe)
 *     o {@code vertical} (elenco a lato)
 * @param autoIndent andando a capo mette il rientro
 * @param blockMatch evidenzia l'inizio e la fine dei blocchi
 * @param replacements le sostituzioni automatiche, come {@code sigla=testo}
 */
public record WritingPreferences(Boolean analysis, Boolean lint, List<String> disabledRules, String acceptKeys,
        Boolean vim, Boolean codeLens, String tabLayout, Boolean autoIndent, Boolean blockMatch,
        List<String> replacements) {
    private static final Logger LOG = LoggerFactory.getLogger(WritingPreferences.class);
    private static final String FILE = "scrittura.json";
    private static final Set<String> ACCEPT = Set.of("both", "tab", "enter");
    private static final Set<String> LAYOUTS = Set.of("single", "wrap", "vertical");
    private static volatile WritingPreferences current;
    private static final List<WeakReference<Runnable>> LISTENERS = new CopyOnWriteArrayList<>();

    /** Le preferenze senza quelle dei gesti, che restano ai predefiniti. */
    public WritingPreferences(Boolean analysis, Boolean lint, List<String> disabledRules, String acceptKeys,
            Boolean vim, Boolean codeLens, String tabLayout) {
        this(analysis, lint, disabledRules, acceptKeys, vim, codeLens, tabLayout, true, true, List.of());
    }

    /** I valori predefiniti: analisi, linter e code lens accesi, Tab e Invio accettano, Vim spento, una riga di schede. */
    public static WritingPreferences defaults() {
        return new WritingPreferences(true, true, List.of(), "both", false, true, "single");
    }

    /**
     * I valori nei limiti: i campi mancanti prendono il predefinito.
     *
     * @return le preferenze corrette
     */
    public WritingPreferences normalized() {
        String keys = acceptKeys == null ? "both" : acceptKeys.toLowerCase(Locale.ROOT);
        String layout = tabLayout == null ? "single" : tabLayout.toLowerCase(Locale.ROOT);
        return new WritingPreferences(analysis == null || analysis, lint == null || lint,
                disabledRules == null ? List.of() : disabledRules.stream().filter(r -> r != null && !r.isBlank())
                        .map(String::strip).distinct().toList(),
                ACCEPT.contains(keys) ? keys : "both", vim != null && vim, codeLens == null || codeLens,
                LAYOUTS.contains(layout) ? layout : "single", autoIndent == null || autoIndent,
                blockMatch == null || blockMatch, replacements == null ? List.of()
                        : replacements.stream().filter(r -> r != null && r.indexOf('=') > 0).toList());
    }

    /** @return vero se Tab accetta un completamento */
    public boolean tabAccepts() {
        return !"enter".equals(acceptKeys);
    }

    /** @return vero se Invio accetta un completamento */
    public boolean enterAccepts() {
        return !"tab".equals(acceptKeys);
    }

    /** @return le regole del linter accese; nessuna se il linter è spento */
    public Set<SqlLinter.Rule> enabledRules() {
        Set<SqlLinter.Rule> out = EnumSet.noneOf(SqlLinter.Rule.class);
        if (Boolean.FALSE.equals(lint)) {
            return out;
        }
        for (SqlLinter.Rule r : SqlLinter.Rule.values()) {
            if (disabledRules == null || disabledRules.stream().noneMatch(d -> d.equalsIgnoreCase(r.id()))) {
                out.add(r);
            }
        }
        return out;
    }

    /**
     * Il file delle preferenze.
     *
     * @param configDir la cartella di configurazione
     * @return il file, anche se non c'è ancora
     */
    public static Path file(Path configDir) {
        return configDir.resolve(FILE);
    }

    /**
     * Legge il file, senza cambiare le preferenze in uso.
     *
     * @param configDir la cartella di configurazione
     * @return le preferenze del file; quelle predefinite se non c'è
     * @throws IOException se il file non si legge
     */
    public static WritingPreferences read(Path configDir) throws IOException {
        return store(configDir).read().orElse(defaults()).normalized();
    }

    private static JsonFileStore<WritingPreferences> store(Path configDir) {
        return new JsonFileStore<>(file(configDir), WritingPreferences.class);
    }

    /**
     * Le preferenze salvate, lette una volta e poi tenute in memoria: la prima
     * lettura la fa l'avvio dell'app, fuori dal thread JavaFX.
     *
     * @param configDir la cartella di configurazione
     * @return le preferenze; quelle predefinite se il file non c'è o non si legge
     */
    public static WritingPreferences load(Path configDir) {
        WritingPreferences p = current;
        if (p != null) {
            return p;
        }
        try {
            p = read(configDir);
        } catch (IOException | RuntimeException e) {
            LOG.warn("{} illeggibile, uso le preferenze predefinite: {}", FILE, e.getMessage());
            p = defaults();
        }
        current = p;
        return p;
    }

    /**
     * Rende le preferenze quelle in uso e avvisa chi ascolta, senza scriverle: vengono dal file.
     *
     * @param preferences le preferenze lette
     */
    public static void use(WritingPreferences preferences) {
        current = preferences.normalized();
        for (WeakReference<Runnable> ref : LISTENERS) {
            Runnable r = ref.get();
            if (r == null) {
                LISTENERS.remove(ref);
            } else {
                r.run();
            }
        }
    }

    /**
     * Rende le preferenze quelle in uso, subito, avvisa chi ascolta e le scrive
     * in sottofondo.
     *
     * @param writes la coda delle scritture
     * @param configDir la cartella di configurazione
     * @param preferences le preferenze
     * @return finisce quando il file è scritto, con l'errore se non si scrive
     */
    public static CompletableFuture<?> save(WriteBehind writes, Path configDir, WritingPreferences preferences) {
        WritingPreferences p = preferences.normalized();
        use(p);
        JsonFileStore<WritingPreferences> store = store(configDir);
        return writes.save(store.file(), p, value -> {
            store.write(value);
            return true;
        });
    }

    /**
     * Chi vuole sapere quando le preferenze cambiano. Il riferimento è debole:
     * chi ascolta tiene il {@link Runnable} finché vive.
     *
     * @param listener chi ascolta, chiamato sul thread che salva
     */
    public static void addListener(Runnable listener) {
        // Chi ascoltava e non c'è più (un editor chiuso) si toglie qui: altrimenti
        // l'elenco cresce di una voce per ogni scheda aperta, finché nessuno salva.
        LISTENERS.removeIf(ref -> ref.get() == null);
        LISTENERS.add(new WeakReference<>(listener));
    }

    /** @return quanti ascoltatori sono in elenco, anche quelli già raccolti dal GC: per le prove */
    static int listenerCount() {
        return LISTENERS.size();
    }

    /** Dimentica le preferenze in memoria: la prossima lettura torna al file. */
    static void forget() {
        current = null;
    }
}
