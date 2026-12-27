package deer.client.app.privacy;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.ListChangeListener;
import javafx.scene.control.Tooltip;
import javafx.stage.Window;

/**
 * La modalità presentazione, per mostrare Deer Client su uno schermo
 * condiviso: nasconde nomi degli host, nomi utente e percorsi dei file nei
 * titoli, nella barra di stato, nell'elenco delle connessioni e nei
 * suggerimenti; accende il mascheramento delle colonne che sembrano
 * sensibili ({@link Masking}); ingrandisce un po' i caratteri.
 */
public final class Presentation {
    /** Il segno al posto di ciò che si nasconde. */
    public static final String HIDDEN = "•••";
    private static final BooleanProperty ON = new SimpleBooleanProperty(false);
    /** Un percorso assoluto di almeno due livelli, Unix o Windows. */
    private static final Pattern PATH = Pattern.compile(
            "(?<![\\w:/])(?:[A-Za-z]:[\\\\/]|/)(?:[^\\s/\\\\:*?\"<>|«»]+[\\\\/])+[^\\s/\\\\:*?\"<>|«»]*");
    private static final Object ORIGINAL = new Object();
    private static volatile Supplier<Collection<String>> secrets = List::of;
    private static boolean installed;

    private Presentation() {}

    /** Vero se la modalità è accesa. */
    public static boolean isOn() {
        return ON.get();
    }

    /** La proprietà, per chi deve aggiornarsi quando cambia. Va toccata sul thread dell'interfaccia. */
    public static BooleanProperty property() {
        return ON;
    }

    /** Accende o spegne la modalità. */
    public static void set(boolean on) {
        ON.set(on);
    }

    /** Chi dice quali testi nascondere: host, utenti e file delle connessioni. */
    public static void setSecrets(Supplier<Collection<String>> supplier) {
        secrets = supplier == null ? List::of : supplier;
    }

    /** Il testo da mostrare: con la modalità accesa, senza host, utenti e percorsi. */
    public static String scrub(String text) {
        return isOn() ? scrub(text, secrets.get(), System.getProperty("user.home", "")) : text;
    }

    /**
     * Il testo senza i segreti dati, senza la cartella dell'utente e senza
     * percorsi assoluti.
     *
     * @param secrets i testi da nascondere (host, utenti, file); quelli più corti di tre caratteri si ignorano
     * @param home la cartella dell'utente
     */
    public static String scrub(String text, Collection<String> secrets, String home) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = text;
        List<String> sorted = new ArrayList<>();
        for (String s : secrets) {
            if (s != null && s.strip().length() >= 3) {
                sorted.add(s.strip());
            }
        }
        // I più lunghi prima: un percorso prima della cartella che lo contiene.
        sorted.sort(Comparator.comparingInt(String::length).reversed());
        for (String s : sorted) {
            out = out.replace(s, HIDDEN);
        }
        if (home != null && home.length() > 1) {
            out = out.replace(home, HIDDEN);
        }
        return PATH.matcher(out).replaceAll(HIDDEN);
    }

    /**
     * Da qui in poi ogni suggerimento (tooltip) che si apre, con la modalità
     * accesa, mostra il testo ripulito; quando si chiude torna quello vero.
     * Va chiamato una volta, sul thread dell'interfaccia.
     */
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
        Window.getWindows().addListener((ListChangeListener<Window>) change -> {
            while (change.next()) {
                for (Window w : change.getAddedSubList()) {
                    if (w instanceof Tooltip t) {
                        hook(t);
                    }
                }
            }
        });
    }

    private static void hook(Tooltip t) {
        if (t.getProperties().putIfAbsent(Presentation.class, Boolean.TRUE) != null) {
            return;
        }
        t.addEventHandler(javafx.stage.WindowEvent.WINDOW_SHOWING, e -> clean(t));
        t.addEventHandler(javafx.stage.WindowEvent.WINDOW_SHOWN, e -> clean(t));
        t.addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN, e -> {
            Object original = t.getProperties().remove(ORIGINAL);
            if (original instanceof String s) {
                t.setText(s);
            }
        });
        // La prima volta il suggerimento entra nell'elenco quando si sta già aprendo.
        clean(t);
    }

    private static void clean(Tooltip t) {
        if (isOn() && t.getText() != null && !t.getProperties().containsKey(ORIGINAL)) {
            String clean = scrub(t.getText());
            if (!clean.equals(t.getText())) {
                t.getProperties().put(ORIGINAL, t.getText());
                t.setText(clean);
            }
        }
    }
}
