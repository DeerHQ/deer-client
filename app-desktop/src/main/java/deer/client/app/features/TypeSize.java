package deer.client.app.features;

import java.util.Locale;
import java.util.function.Function;
import javafx.beans.property.StringProperty;
import javafx.beans.value.ObservableValue;

/**
 * La lunghezza accanto al tipo di una colonna, quando il tipo cambia. Quella che la finestra aveva proposto,
 * o letto dal database, vale solo per un tipo dello stesso genere: 255 di un {@code VARCHAR} non deve diventare
 * {@code INTEGER(255)}. Quella scritta dall'utente resta dove il tipo nuovo ha una lunghezza. Tornando al tipo di
 * prima torna anche la sua lunghezza, così un tipo scritto un carattere alla volta non la perde.
 */
public final class TypeSize {
    /** Che cosa vuol dire la lunghezza per un tipo. */
    public enum Use {
        /** Niente: il tipo non la prende, o prende un'altra cosa, come le cifre dei secondi. */
        NONE,
        /** La lunghezza di un testo o di un binario. */
        TEXT,
        /** Precisione e scala. */
        DECIMAL
    }

    private final StringProperty length;
    private final StringProperty scale;
    /** L'ultima lunghezza che non ha messo questa classe, con il tipo di allora. */
    private String lastLength;
    private String lastScale;
    private String lastType;
    private Use lastUse;
    private boolean written;
    private boolean adapting;

    private TypeSize(StringProperty length, StringProperty scale) {
        this.length = length;
        this.scale = scale;
    }

    /**
     * Da qui in poi la lunghezza segue il tipo.
     *
     * @param use che cosa vuol dire la lunghezza per un tipo
     * @param scale la scala, o {@code null} se sta in {@code length} dopo una virgola
     */
    public static <T> void follow(ObservableValue<T> type, Function<T, Use> use, StringProperty length,
            StringProperty scale) {
        TypeSize s = new TypeSize(length, scale);
        s.remember(type.getValue(), use.apply(type.getValue()));
        Runnable edited = () -> {
            if (!s.adapting) {
                s.written = true;
                s.remember(type.getValue(), use.apply(type.getValue()));
            }
        };
        length.addListener((o, a, b) -> edited.run());
        if (scale != null) {
            scale.addListener((o, a, b) -> edited.run());
        }
        type.addListener((o, a, b) -> s.adapt(b, use.apply(b)));
    }

    /** Il genere di un tipo SQL scritto per nome. */
    public static Use of(String type) {
        String t = type == null ? "" : type.strip().toUpperCase(Locale.ROOT);
        if (t.contains("(")) {
            return Use.NONE;
        }
        if (t.startsWith("DEC") || t.startsWith("NUM")) {
            return Use.DECIMAL;
        }
        return t.contains("CHAR") || t.contains("BINARY") || t.equals("RAW") ? Use.TEXT : Use.NONE;
    }

    private void remember(Object type, Use use) {
        lastLength = text(length);
        lastScale = scale == null ? "" : text(scale);
        lastType = String.valueOf(type);
        lastUse = use;
    }

    private void adapt(Object type, Use use) {
        boolean keep = lastType.equalsIgnoreCase(String.valueOf(type))
                || use != Use.NONE && (written || use == lastUse);
        boolean onlyLength = use == Use.TEXT;
        adapting = true;
        try {
            length.set(!keep ? "" : scale == null && onlyLength ? lastLength.split(",", 2)[0].strip() : lastLength);
            if (scale != null) {
                scale.set(!keep || onlyLength ? "" : lastScale);
            }
        } finally {
            adapting = false;
        }
    }

    private static String text(StringProperty p) {
        return p.get() == null ? "" : p.get();
    }
}
