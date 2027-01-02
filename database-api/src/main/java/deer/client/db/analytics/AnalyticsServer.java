package deer.client.db.analytics;

import java.io.IOException;
import java.net.URI;
import java.util.List;

/**
 * Un server di modelli analitici raggiunto con XMLA su HTTPS (ADR 0045). Le
 * chiamate bloccano: l'interfaccia le fa fuori dal thread grafico.
 */
public interface AnalyticsServer {

    Session open(URI url, String user, char[] password) throws IOException;

    /**
     * Una tabella di testi; un valore assente è {@code null}.
     *
     * @param types il tipo XSD di ogni colonna ({@code xsd:int}…), vuoto se il server non lo dice
     */
    record Table(List<String> columns, List<List<String>> rows, List<String> types) {
        public Table(List<String> columns, List<List<String>> rows) {
            this(columns, rows, List.of());
        }

        public boolean numeric(int column) {
            return column < types.size()
                    && types.get(column).matches("xsd:(?:byte|short|int|integer|long|float|double|decimal|unsigned.*)");
        }
    }

    interface Session extends AutoCloseable {
        /** Le righe di una richiesta di scoperta ({@code DBSCHEMA_CATALOGS}, {@code MDSCHEMA_CUBES}…). */
        Table discover(String requestType, String catalog) throws IOException;

        /** Esegue una query DAX o MDX, o un comando TMSL. */
        Table execute(String catalog, String statement) throws IOException;

        /** Chiede al server di fermare il comando in corso. */
        void cancel() throws IOException;

        @Override
        void close();
    }
}
