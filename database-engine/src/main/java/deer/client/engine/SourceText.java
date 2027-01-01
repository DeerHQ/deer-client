package deer.client.engine;

import deer.client.db.DdlWriter;
import deer.client.db.MetaNode;
import java.util.Optional;
import java.util.regex.Pattern;

/** Dice se il testo letto dal catalogo è davvero il sorgente dell'oggetto. */
final class SourceText {
    /** L'intestazione di un'unità PL/SQL offuscata con {@code wrap}. */
    private static final Pattern WRAPPED = Pattern.compile("(?im)^\\s*CREATE\\s+(?:OR\\s+REPLACE\\s+)?"
            + "(?:(?:NON)?EDITIONABLE\\s+)?(?:PACKAGE(?:\\s+BODY)?|TYPE(?:\\s+BODY)?|PROCEDURE|FUNCTION|TRIGGER)"
            + "\\s+(?:\"[^\"]*\"|[\\w$#]+)(?:\\.(?:\"[^\"]*\"|[\\w$#]+))?\\s+wrapped\\b");

    private SourceText() {
    }

    static Optional<String> readable(MetaNode node, String text) {
        if (text == null || text.isBlank() || text.equals(DdlWriter.unavailable(node))
                || WRAPPED.matcher(text).find()) {
            return Optional.empty();
        }
        return Optional.of(text);
    }
}
