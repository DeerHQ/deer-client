package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.db.ColumnInfo;

/**
 * I testi dell'intestazione di una colonna della griglia: il nome, e sotto,
 * se l'utente lo chiede, il tipo; nel suggerimento il tipo, la tabella da cui
 * viene la colonna e, quando l'ordine si chiede al server, come funziona.
 */
public final class ColumnHeaders {
    private ColumnHeaders() {}

    /** Il testo dell'intestazione: il nome, e il tipo sulla seconda riga se {@code showType}. */
    public static String text(ColumnInfo info, boolean showType) {
        String type = info.typeName() == null ? "" : info.typeName().strip();
        return showType && !type.isEmpty() ? info.label() + "\n" + type.toLowerCase(java.util.Locale.ROOT)
                : info.label();
    }

    /** Il suggerimento: tipo, tabella d'origine se nota, e l'ordinamento sul server se attivo. */
    public static String tooltip(ColumnInfo info, boolean serverSort) {
        StringBuilder sb = new StringBuilder(info.typeName() == null ? "" : info.typeName());
        if (!info.sourceTable().isEmpty()) {
            sb.append('\n').append(I18n.t("grid.header.source", info.sourceTable()));
        }
        if (serverSort) {
            sb.append('\n').append(I18n.t("grid.serverSortTip"));
        }
        return sb.toString();
    }
}
