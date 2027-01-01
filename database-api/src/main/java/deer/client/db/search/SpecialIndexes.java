package deer.client.db.search;

import deer.client.core.Explanation;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** Gli indici XML, JSON e vettoriali di un motore. */
public interface SpecialIndexes {
    enum Kind { XML_PRIMARY, XML_PATH, XML_VALUE, XML_PROPERTY, JSON, VECTOR }

    /**
     * Che cosa si può creare di un genere.
     *
     * @param columns le colonne adatte
     * @param primaries gli indici XML primari della tabella, per quelli secondari
     * @param unavailable perché non si può, se è così
     */
    record Offer(Kind kind, List<String> columns, List<String> primaries, Optional<Explanation> unavailable) {}

    List<Offer> offers(Connection connection, MetaNode table) throws SQLException;

    /**
     * L'istruzione che crea l'indice.
     *
     * @param extra l'indice primario, i percorsi JSON separati da virgole, o la metrica del vettore
     */
    String createSql(MetaNode table, Kind kind, String name, String column, String extra);
}
