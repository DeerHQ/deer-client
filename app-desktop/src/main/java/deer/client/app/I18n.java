package deer.client.app;

import java.text.MessageFormat;
import java.util.List;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Testi dell'interfaccia. L'italiano ({@code messages.properties}) e
 * l'inglese sono i testi di riferimento; spagnolo, francese, tedesco e
 * portoghese sono tradotti dall'inglese con la stessa terminologia.
 */
public final class I18n {
    // volatile: i testi si chiedono anche fuori dal thread JavaFX, per esempio nei commenti del DDL.
    private static volatile ResourceBundle bundle = bundle(Locale.ITALIAN);
    private static volatile Locale locale = Locale.ITALIAN;

    /** Le lingue dell'interfaccia, con il codice ISO. */
    public static final List<String> LANGUAGES = List.of("it", "en", "es", "fr", "de", "pt");

    private I18n() {}

    /** Il nome di una lingua nella lingua stessa, come lo mostra la scelta della lingua. */
    public static String languageName(String code) {
        return switch (code) {
            case "it" -> "Italiano";
            case "en" -> "English";
            case "es" -> "Español";
            case "fr" -> "Français";
            case "de" -> "Deutsch";
            case "pt" -> "Português";
            default -> code;
        };
    }

    /**
     * Sceglie la lingua: uno dei {@link #LANGUAGES}, o vuoto per quella del
     * sistema; una lingua che non c'è diventa l'italiano, come prima.
     */
    public static void init(String language) {
        locale = localeFor(language);
        bundle = bundle(locale);
    }

    /** La lingua effettiva di una preferenza, disponibile già mentre si preparano i servizi. */
    static Locale localeFor(String language) {
        String lang = language == null || language.isBlank() ? Locale.getDefault().getLanguage() : language;
        return LANGUAGES.contains(lang) ? Locale.of(lang) : Locale.ITALIAN;
    }

    /** Senza ripiego sulla lingua del sistema: l'italiano non ha un file suo, e uscirebbe l'inglese. */
    private static ResourceBundle bundle(Locale locale) {
        return ResourceBundle.getBundle("deer.client.app.messages", locale,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
    }

    public static Locale locale() {
        return locale;
    }

    /**
     * Il testo di una chiave, con i valori al posto di {@code {0}}, {@code {1}}… Dove il testo cambia con un
     * conteggio scrive le due forme, singolare e plurale: {@code {0} {0|riga modificata|righe modificate}}.
     */
    public static String t(String key, Object... args) {
        String pattern;
        try {
            pattern = bundle.getString(key);
        } catch (MissingResourceException e) {
            return key;
        }
        // Gli apostrofi dei testi sono caratteri, non le virgolette di MessageFormat.
        return args.length == 0 ? pattern : new MessageFormat(counted(pattern, args).replace("'", "''"), locale)
                .format(args);
    }

    /** Le due forme di un testo che segue un conteggio: {@code {0|singolare|plurale}}. */
    static final Pattern FORMS = Pattern.compile("\\{(\\d+)\\|([^|{}]*)\\|([^|{}]*)}");

    /** Il testo con la forma giusta dopo ogni conteggio; i segnaposto restano. */
    static String counted(String pattern, Object... args) {
        if (pattern.indexOf('|') < 0) {
            return pattern;
        }
        return FORMS.matcher(pattern).replaceAll(m -> {
            int arg = Integer.parseInt(m.group(1));
            return Matcher.quoteReplacement(m.group(arg < args.length && one(args[arg]) ? 2 : 3));
        });
    }

    /** Vero se il conteggio vuole il singolare: uno, e in francese e in portoghese anche zero. */
    private static boolean one(Object count) {
        String n = String.valueOf(count);
        return n.equals("1") || n.equals("0") && (locale.getLanguage().equals("fr")
                || locale.getLanguage().equals("pt"));
    }
}
