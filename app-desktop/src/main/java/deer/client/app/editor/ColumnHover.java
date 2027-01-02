package deer.client.app.editor;

import deer.client.app.sqleditor.IdentifierAt;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import deer.client.sqltools.ColumnRef;
import deer.client.sqltools.TableRef;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** La colonna sotto il mouse: tipo e tabella, fra le tabelle nominate nell'istruzione. */
final class ColumnHover {
    private static final int MAX_LINES = 5;

    private ColumnHover() {}

    static List<String> describe(String text, int index, SqlFlavor flavor, CatalogCache catalog) {
        var name = IdentifierAt.at(text, index, flavor);
        if (name.isEmpty()) {
            return List.of();
        }
        List<Token> statement = new ArrayList<>();
        boolean here = false;
        for (Token t : new SqlLexer(flavor).tokenize(text)) {
            if (t.type() == TokenType.SEMICOLON || t.type() == TokenType.SLASH_TERMINATOR) {
                if (here) {
                    break;
                }
                statement.clear();
                continue;
            }
            if (t.significant()) {
                statement.add(t);
                here |= t.start() <= index && index < t.end();
            }
        }
        LinkedHashSet<String> all = new LinkedHashSet<>();
        LinkedHashSet<String> qualified = new LinkedHashSet<>();
        for (int i = 0; i < statement.size(); i++) {
            var word = IdentifierAt.at(text, statement.get(i).start(), flavor);
            if (word.isEmpty() || word.get().start() == name.get().start()) {
                continue;
            }
            var table = catalog.find(word.get().schema(), word.get().name());
            if (table.isEmpty()) {
                continue;
            }
            TableRef t = table.get();
            for (ColumnRef column : catalog.columns(t)) {
                if (column.name().equalsIgnoreCase(name.get().name())) {
                    String line = t.name() + "." + column.name() + " · " + column.type();
                    all.add(line);
                    if (t.name().equalsIgnoreCase(name.get().schema())) {
                        qualified.add(line);
                    }
                }
            }
        }
        return (qualified.isEmpty() ? all : qualified).stream().limit(MAX_LINES).toList();
    }
}
