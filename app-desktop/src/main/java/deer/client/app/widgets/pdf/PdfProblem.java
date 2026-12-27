package deer.client.app.widgets.pdf;

import java.io.IOException;

/** Perché un PDF, o una sua pagina, non si può disegnare. */
public final class PdfProblem extends IOException {
    private static final long serialVersionUID = 1L;

    /** I motivi, ognuno con il suo messaggio nel pannello. */
    public enum Kind {
        /** Il file è rovinato, o non ha pagine. */
        BROKEN,
        /** Serve una password. */
        PROTECTED,
        /** Aperto occuperebbe troppa memoria. */
        TOO_LARGE,
        /** Il disegno di una pagina dura troppo. */
        TOO_SLOW,
        /** Altri disegni, fermati, occupano ancora i loro thread. */
        BUSY,
        /** Nel frattempo si è scelto altro: non è un errore da mostrare. */
        CANCELLED
    }

    private final Kind kind;

    PdfProblem(Kind kind, Throwable cause) {
        super(kind.name(), cause);
        this.kind = kind;
    }

    /** Un PDF che non si comincia nemmeno, perché altri tengono occupati i loro thread. */
    public static PdfProblem busy() {
        return new PdfProblem(Kind.BUSY, null);
    }

    /** Il motivo. */
    public Kind kind() {
        return kind;
    }
}
