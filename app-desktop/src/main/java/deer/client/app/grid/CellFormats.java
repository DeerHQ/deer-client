package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.app.Settings;
import deer.client.app.widgets.ValueFormats;
import deer.client.db.ExactValues;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;

/**
 * Come le celle della griglia mostrano date e testi lunghi: le scelte di
 * «Preferenze › Risultati». Cambia solo ciò che si vede: copia, filtri,
 * modifiche, export e pannello del valore usano sempre il valore letto.
 */
public final class CellFormats {
    private static final Settings.Results DEFAULTS = Settings.Results.defaults();
    /** Data, ora facoltativa e scostamento facoltativo, come li scrive {@code ValueFormatter}. */
    private static final Pattern TEMPORAL = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})"
            + "(?:[ T](\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d{1,9})?)?) ?(Z|[+-]\\d{2}(?::?\\d{2}(?::?\\d{2})?)?)?)?");

    /** I caratteri dati a ogni cella, se la scelta non è minore: bastano fino a 1.000 px. */
    private static final int ALWAYS_SHOWN = 500;
    /** Meno di quanto è largo, in pixel, il carattere più stretto della griglia. */
    private static final double NARROWEST_CHAR = 2;

    private static final ReadOnlyObjectWrapper<CellFormats> CURRENT =
            new ReadOnlyObjectWrapper<>(new CellFormats(DEFAULTS));

    private final Settings.Results settings;
    private final Locale locale;
    /** {@code null} con il formato predefinito: la data resta com'è scritta, anche fuori dagli anni a quattro cifre. */
    private final DateTimeFormatter date;
    /** {@code null} con il formato predefinito: l'istante resta com'è scritto, con i suoi decimali. */
    private final DateTimeFormatter timestamp;
    private final boolean showsOffset;

    CellFormats(Settings.Results settings) {
        this(settings, I18n.locale());
    }

    private CellFormats(Settings.Results settings, Locale locale) {
        this.settings = settings;
        this.locale = locale;
        this.date = formatter(settings.dateFormat(), DEFAULTS.dateFormat(), locale);
        this.timestamp = formatter(settings.timestampFormat(), DEFAULTS.timestampFormat(), locale);
        this.showsOffset = hasOffsetLetter(settings.timestampFormat());
    }

    /** Le scelte in vigore; le griglie aperte si ridisegnano quando cambiano. */
    public static ReadOnlyObjectProperty<CellFormats> current() {
        return CURRENT.getReadOnlyProperty();
    }

    /** Mette in vigore le scelte delle preferenze nella lingua dell'interfaccia. */
    public static void use(Settings.Results settings, Locale locale) {
        CellFormats previous = CURRENT.get();
        if (!previous.settings.equals(settings) || !previous.locale.equals(locale)) {
            CURRENT.set(new CellFormats(settings, locale));
        }
    }

    private static DateTimeFormatter formatter(String pattern, String standard, Locale locale) {
        return pattern.equals(standard) ? null : DateTimeFormatter.ofPattern(pattern, locale);
    }

    /** Vero se il formato scrive da sé il fuso o lo scostamento. */
    private static boolean hasOffsetLetter(String pattern) {
        boolean quoted = false;
        for (char c : pattern.toCharArray()) {
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted && "VzOXxZv".indexOf(c) >= 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Una data, o data e ora, nel formato scelto.
     *
     * @return {@code null} se resta com'è: formato predefinito, o un valore che non è una data semplice, come
     *     {@code infinity} o un anno avanti Cristo
     */
    public String temporal(String value) {
        if (date == null && timestamp == null) {
            return null;
        }
        Matcher m = TEMPORAL.matcher(ExactValues.upToNanos(value));
        if (!m.matches()) {
            return null;
        }
        try {
            LocalDate day = LocalDate.parse(m.group(1));
            if (m.group(2) == null) {
                // Con l'ora di mezzanotte anche un formato che la chiede si può scrivere.
                return date == null ? null : date.format(day.atStartOfDay());
            }
            if (timestamp == null) {
                return null;
            }
            LocalDateTime at = day.atTime(LocalTime.parse(m.group(2)));
            String offset = m.group(3);
            if (offset == null) {
                return timestamp.format(at);
            }
            // Lo scostamento non si perde: senza, due istanti diversi si leggerebbero uguali.
            return showsOffset ? timestamp.format(OffsetDateTime.of(at, ZoneOffset.of(offset)))
                    : timestamp.format(at) + (offset.equals("Z") ? "Z" : " " + offset);
        } catch (DateTimeException e) {
            return null;
        }
    }

    /** Vero se il testo supera i caratteri massimi di una cella. */
    public boolean cuts(String text) {
        return text.length() > settings.maxCellChars();
    }

    /**
     * Quanti caratteri dare a una cella larga {@code width}: mai più di quelli scelti, né molti più di quanti ce ne
     * stanno. Misurare un testo costa quanto è lungo: con 2.000 caratteri in ogni cella lo scorrimento era tre volte
     * più lento che con 500, per una parte che non si vede.
     */
    public int limit(double width) {
        return Math.min(settings.maxCellChars(), Math.max(ALWAYS_SHOWN, (int) (width / NARROWEST_CHAR)));
    }

    /** Il testo su una riga, fino a {@code limit} caratteri; «…» in fondo se è tagliato. */
    public static String text(String text, int limit) {
        if (text.length() <= limit) {
            return ValueFormats.oneLine(text);
        }
        int end = Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
        return ValueFormats.oneLine(text.substring(0, end)) + "…";
    }
}
