package deer.client.analysis.dashboard;

import java.util.Objects;

/**
 * Una tessera della dashboard: una query su una connessione mostrata in un
 * modo, in una posizione della griglia.
 *
 * @param id identificatore nella dashboard
 * @param title il titolo
 * @param source da dove vengono i dati
 * @param connectionId la connessione, per le tessere SQL e di crescita
 * @param sql la query, di sola lettura
 * @param viz come si mostra
 * @param refreshSeconds ogni quanti secondi si aggiorna, almeno 2; 0 per mai (solo a mano)
 * @param column colonna della griglia, da 0
 * @param row riga della griglia, da 0
 * @param columnSpan colonne occupate, almeno 1
 * @param rowSpan righe occupate, almeno 1
 * @param valueColumn la colonna del valore (da 0) per numero, indicatore e linea; per barre e torta quella dei
 *     numeri
 * @param labelColumn la colonna delle etichette per barre e torta, da 0
 * @param rate vero se il valore è un contatore cumulativo da mostrare «al secondo»
 * @param min minimo dell'indicatore
 * @param max massimo dell'indicatore
 * @param unit l'unità: vuota, {@code %}, {@code bytes}
 */
public record Tile(String id, String title, Source source, String connectionId, String sql, Viz viz,
        int refreshSeconds, int column, int row, int columnSpan, int rowSpan, int valueColumn, int labelColumn,
        boolean rate, double min, double max, String unit) {
    /** Da dove vengono i dati. */
    public enum Source {
        /** Una query sulla connessione. */
        SQL,
        /** Le tabelle cresciute di più, dal file locale della crescita. */
        GROWTH
    }

    /** I modi di mostrare i dati. */
    public enum Viz {
        /** Un numero grande. */
        NUMBER,
        /** Un indicatore tra minimo e massimo. */
        GAUGE,
        /** Barre, una per riga. */
        BAR,
        /** Una linea nel tempo, dalla storia degli aggiornamenti. */
        LINE,
        /** Una torta, una fetta per riga. */
        PIE,
        /** La tabella del risultato. */
        TABLE
    }

    /** Normalizza i campi. */
    public Tile {
        Objects.requireNonNull(id, "id");
        title = title == null ? "" : title;
        source = source == null ? Source.SQL : source;
        connectionId = connectionId == null ? "" : connectionId;
        sql = sql == null ? "" : sql;
        viz = viz == null ? Viz.TABLE : viz;
        refreshSeconds = refreshSeconds <= 0 ? 0 : Math.max(2, refreshSeconds);
        column = Math.max(0, column);
        row = Math.max(0, row);
        columnSpan = Math.max(1, columnSpan);
        rowSpan = Math.max(1, rowSpan);
        valueColumn = Math.max(0, valueColumn);
        labelColumn = Math.max(0, labelColumn);
        unit = unit == null ? "" : unit;
        if (max <= min) {
            max = min + 100;
        }
    }

    /** La stessa tessera in un altro posto. */
    public Tile at(int newColumn, int newRow, int newColumnSpan, int newRowSpan) {
        return new Tile(id, title, source, connectionId, sql, viz, refreshSeconds, newColumn, newRow, newColumnSpan,
                newRowSpan, valueColumn, labelColumn, rate, min, max, unit);
    }

    /** La stessa tessera su un'altra connessione. */
    public Tile onConnection(String id2) {
        return new Tile(id, title, source, id2, sql, viz, refreshSeconds, column, row, columnSpan, rowSpan,
                valueColumn, labelColumn, rate, min, max, unit);
    }

    /** Vero se la tessera tiene una storia dei valori. */
    public boolean timeSeries() {
        return viz == Viz.LINE;
    }
}
