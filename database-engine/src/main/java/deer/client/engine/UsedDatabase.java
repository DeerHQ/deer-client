package deer.client.engine;

import deer.client.db.DatabasePlugin;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il database scelto da una {@code USE}. Il nome si legge dall'istruzione: dopo una {@code USE} il driver di
 * MySQL risponde ancora il database di prima a {@link Connection#getCatalog()}, e quello di ClickHouse la
 * tiene solo per l'istruzione che l'ha eseguita.
 */
public final class UsedDatabase {
    /** {@code USE nome}, da sola o in testa a un gruppo di istruzioni di SQL Server. */
    private static final Pattern USE = Pattern.compile(
            "(?im)(?:^|;)\\s*USE\\s+((?:`[^`]+`|\"[^\"]+\"|\\[[^\\]]+\\]|[^\\s;`\"\\[])++)");

    private UsedDatabase() {}

    /** Il nome dell'ultima {@code USE} del testo, senza virgolette. */
    public static Optional<String> of(String sql) {
        String last = null;
        Matcher m = USE.matcher(sql);
        while (m.find()) {
            last = m.group(1);
        }
        return Optional.ofNullable(last).map(name -> name.replaceAll("[`\"\\[\\]]", ""));
    }

    /**
     * Dopo un'istruzione riuscita: se era una {@code USE}, vale per tutta la connessione su ogni motore.
     *
     * @return il database scelto, vuoto per ogni altra istruzione
     */
    static Optional<String> follow(DatabasePlugin plugin, Connection connection, String sql) throws SQLException {
        Optional<String> name = of(sql);
        if (name.isPresent()) {
            plugin.databaseUsed(connection, name.get());
        }
        return name;
    }
}
