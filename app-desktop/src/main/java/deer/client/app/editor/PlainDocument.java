package deer.client.app.editor;

import org.fxmisc.richtext.GenericStyledArea;
import org.fxmisc.richtext.model.ReadOnlyStyledDocument;
import org.fxmisc.richtext.model.ReadOnlyStyledDocumentBuilder;
import org.fxmisc.richtext.model.TextOps;

/**
 * Il testo semplice come documento di RichTextFX, diviso in righe con
 * {@code indexOf} o, se ci sono {@code \r}, con un ciclo sui caratteri.
 * {@code replaceText} di RichTextFX fa lo stesso
 * documento con l'espressione {@code \r\n|\r|\n}, che scorre il testo due
 * volte: su uno script da 1 MB è il pezzo più lungo di {@code replaceText}. Il documento è uguale a quello di
 * {@code replaceText}: stesse righe, stessi stili, stessi separatori ({@code \r\n}, {@code \r} e {@code \n}
 * chiudono una riga).
 */
final class PlainDocument {
    private PlainDocument() {}

    /**
     * Mette {@code text} al posto di tutto il testo dell'area, come
     * {@code area.replaceText(text)}.
     *
     * @param area l'area
     * @param text il testo nuovo
     */
    static <PS, S> void replaceAll(GenericStyledArea<PS, String, S> area, String text) {
        area.replace(0, area.getLength(), of(text, area.getParagraphStyleForInsertionAt(0),
                area.getTextStyleForInsertionAt(0), area.getSegOps()));
    }

    /**
     * Il documento di {@code text}: lo stesso di
     * {@code ReadOnlyStyledDocument.fromString(text, paragraphStyle, style, ops)}.
     */
    static <PS, S> ReadOnlyStyledDocument<PS, String, S> of(String text, PS paragraphStyle, S style,
            TextOps<String, S> ops) {
        ReadOnlyStyledDocumentBuilder<PS, String, S> builder = new ReadOnlyStyledDocumentBuilder<>(ops,
                paragraphStyle);
        int start = 0;
        if (text.indexOf('\r') < 0) {
            // Il caso di quasi tutti i file: indexOf è veloce anche prima che il ciclo sia compilato.
            for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', start)) {
                builder.addParagraph(ops.create(text.substring(start, i)), style, paragraphStyle);
                start = i + 1;
            }
            builder.addParagraph(ops.create(text.substring(start)), style, paragraphStyle);
            return builder.build();
        }
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                builder.addParagraph(ops.create(text.substring(start, i)), style, paragraphStyle);
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') {
                    i++;
                }
                start = i + 1;
            }
        }
        builder.addParagraph(ops.create(text.substring(start)), style, paragraphStyle);
        return builder.build();
    }
}
