package deer.client.app.widgets.pdf;

/**
 * Una pagina disegnata.
 *
 * @param index la pagina, da zero
 * @param pages quante pagine ha il PDF
 * @param points la larghezza della pagina in punti (1/72 di pollice)
 * @param width larghezza dell'immagine in pixel
 * @param height altezza dell'immagine in pixel
 * @param argb i pixel, tutti opachi, riga per riga
 */
public record PdfPage(int index, int pages, double points, int width, int height, int[] argb) {}
