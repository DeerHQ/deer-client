package deer.client.driver.mysql;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Il testo di un {@code CREATE VIEW | PROCEDURE | FUNCTION | TRIGGER} legato a
 * un database. {@code SHOW CREATE} non scrive il database davanti al nome, e un
 * nome nudo va in quello attivo della sessione: qui si scrive davanti al nome
 * dell'oggetto e, per un trigger, alla tabella di {@code ON}, senza cambiare il
 * database attivo. Il resto del testo non si tocca. Se l'intestazione
 * non si legge, o nomina un altro database, si ferma: chi chiama non deve
 * togliere nulla.
 */
final class MySqlSource {
    /** Una parola, un nome tra apici, una stringa o un segno dell'intestazione. */
    private record Token(int start, int end, String text) {}

    private final String text;
    /** Dove riprende la lettura. */
    private int at;
    /** Il prossimo elemento già letto e non ancora preso, o {@code null}. */
    private Token ahead;

    private MySqlSource(String text) {
        this.text = text;
    }

    /**
     * Il testo con {@code database} davanti al nome dell'oggetto e, per un
     * trigger, alla tabella, senza il punto e virgola finale.
     *
     * @param kind vista, procedura, funzione o trigger
     * @param name il nome dell'oggetto della pagina; per una vista, che non si toglie, il testo può cambiarlo
     * @param database il database dell'oggetto
     * @param fromServer vero per il testo letto dal server: le maiuscole del database possono non combaciare
     * @throws ExplainedArgumentException se la destinazione non è certa
     */
    static String bind(String source, MetaKind kind, String name, String database, boolean fromServer) {
        if (database == null || database.isEmpty()) {
            throw refuse(MySqlText.SOURCE_NO_DATABASE, name);
        }
        return new MySqlSource(fromServer ? withoutTerminator(source) : DatabasePlugin.stripTerminator(source))
                .bound(kind, name, database, fromServer);
    }

    /**
     * Il testo di un trigger con {@code PRECEDES} davanti al corpo.
     *
     * @throws ExplainedArgumentException se l'intestazione non si legge
     */
    static String precedes(String source, String next) {
        String keyword = MetaKind.TRIGGER.name();
        MySqlSource s = new MySqlSource(source);
        s.header(keyword);
        while (!s.accept("ON", keyword)) {
            s.take(keyword);
        }
        s.take(keyword);
        if (s.accept(".", keyword)) {
            s.take(keyword);
        }
        s.expect("FOR", keyword);
        s.expect("EACH", keyword);
        s.expect("ROW", keyword);
        // Se un server lo scrivesse già, non si ripete.
        if (source.substring(s.at).matches("(?is)\\s+(FOLLOWS|PRECEDES)\\s.*")) {
            return source;
        }
        return source.substring(0, s.at) + " PRECEDES `" + next.replace("`", "``") + "`" + source.substring(s.at);
    }

    /** Il testo del server senza il solo punto e virgola che gli aggiunge {@code ddl}. */
    private static String withoutTerminator(String source) {
        String s = source == null ? "" : source.strip();
        return s.endsWith(";") ? s.substring(0, s.length() - 1) : s;
    }

    private String bound(MetaKind kind, String name, String database, boolean fromServer) {
        String keyword = kind.name();
        header(keyword);
        if (accept("IF", keyword)) {
            expect("NOT", keyword);
            expect("EXISTS", keyword);
        }
        List<Integer> unqualified = new ArrayList<>();
        String written = objectName(keyword, database, fromServer, unqualified);
        // I nomi delle routine non guardano le maiuscole.
        boolean same = kind == MetaKind.TRIGGER ? written.equals(name) : written.equalsIgnoreCase(name);
        if (kind != MetaKind.VIEW && !same) {
            throw refuse(MySqlText.SOURCE_OTHER_NAME, written, name);
        }
        if (kind == MetaKind.TRIGGER) {
            while (!accept("ON", keyword)) {
                take(keyword);
            }
            objectName(keyword, database, fromServer, unqualified);
        }
        StringBuilder out = new StringBuilder(text);
        String prefix = "`" + database.replace("`", "``") + "`.";
        for (int i = unqualified.size() - 1; i >= 0; i--) {
            out.insert((int) unqualified.get(i), prefix);
        }
        return out.toString();
    }

    /** {@code CREATE}, le sue clausole e la parola del tipo. */
    private void header(String keyword) {
        expect("CREATE", keyword);
        while (!accept(keyword, keyword)) {
            if (accept("OR", keyword)) {
                expect("REPLACE", keyword);
            } else if (accept("DEFINER", keyword)) {
                expect("=", keyword);
                take(keyword);
                if (accept("(", keyword)) {
                    expect(")", keyword);
                }
                if (accept("@", keyword)) {
                    // Un host senza apici è fatto di più token attaccati: 10.0.0.1, %.
                    Token last = take(keyword);
                    while (peek(keyword) != null && ahead.start() == last.end()) {
                        last = take(keyword);
                    }
                }
            } else if (accept("ALGORITHM", keyword)) {
                expect("=", keyword);
                take(keyword);
            } else if (accept("SQL", keyword)) {
                expect("SECURITY", keyword);
                take(keyword);
            } else if (!accept("AGGREGATE", keyword)) {
                throw refuse(MySqlText.SOURCE_UNREADABLE, keyword);
            }
        }
    }

    /**
     * Un nome, con o senza database davanti: se non c'è, la sua posizione va in
     * {@code unqualified}; se è di un altro database, si ferma.
     */
    private String objectName(String keyword, String database, boolean fromServer, List<Integer> unqualified) {
        Token first = take(keyword);
        String name = identifier(first, keyword);
        if (!accept(".", keyword)) {
            unqualified.add(first.start());
            return name;
        }
        if (!(fromServer ? name.equalsIgnoreCase(database) : name.equals(database))) {
            throw refuse(MySqlText.SOURCE_OTHER_DATABASE, name, database);
        }
        return identifier(take(keyword), keyword);
    }

    private static String identifier(Token token, String keyword) {
        String s = token.text();
        char quote = s.charAt(0);
        if (isWord(quote)) {
            return s;
        }
        if ((quote == '`' || quote == '"') && s.length() > 2) {
            return s.substring(1, s.length() - 1).replace("" + quote + quote, "" + quote);
        }
        throw refuse(MySqlText.SOURCE_UNREADABLE, keyword);
    }

    private Token take(String keyword) {
        Token token = peek(keyword);
        if (token == null) {
            throw refuse(MySqlText.SOURCE_UNREADABLE, keyword);
        }
        ahead = null;
        return token;
    }

    private boolean accept(String word, String keyword) {
        Token token = peek(keyword);
        if (token != null && token.text().toUpperCase(Locale.ROOT).equals(word)) {
            ahead = null;
            return true;
        }
        return false;
    }

    private void expect(String word, String keyword) {
        if (!accept(word, keyword)) {
            throw refuse(MySqlText.SOURCE_UNREADABLE, keyword);
        }
    }

    /**
     * Il prossimo elemento, {@code null} alla fine del testo. Si legge un elemento alla volta, con le regole di
     * MySQL e solo fin dove serve: {@code SqlLexer} non le conosce (barra rovesciata, {@code #}, {@code --} senza
     * spazio, commenti che non si annidano), e del corpo non si deve interpretare nulla.
     */
    private Token peek(String keyword) {
        if (ahead != null) {
            return ahead;
        }
        skipBlanks(keyword);
        if (at >= text.length()) {
            return null;
        }
        int start = at;
        char c = text.charAt(at);
        if (isWord(c)) {
            while (at < text.length() && isWord(text.charAt(at))) {
                at++;
            }
        } else if (c == '`' || c == '"' || c == '\'') {
            at = quotedEnd(c, keyword);
        } else {
            at++;
        }
        ahead = new Token(start, at, text.substring(start, at));
        return ahead;
    }

    /** Salta spazi e commenti; un commento che il server esegue rende incerta l'intestazione. */
    private void skipBlanks(String keyword) {
        while (at < text.length()) {
            if (Character.isWhitespace(text.charAt(at))) {
                at++;
            } else if (text.charAt(at) == '#' || lineComment()) {
                int end = text.indexOf('\n', at);
                at = end < 0 ? text.length() : end;
            } else if (text.startsWith("/*", at)) {
                int end = text.indexOf("*/", at + 2);
                if (end < 0 || text.startsWith("/*!", at) || text.startsWith("/*M!", at)) {
                    throw refuse(MySqlText.SOURCE_UNREADABLE, keyword);
                }
                at = end + 2;
            } else {
                return;
            }
        }
    }

    /** {@code --} è un commento solo se dopo c'è uno spazio, un carattere di controllo o la fine. */
    private boolean lineComment() {
        return text.startsWith("--", at) && (at + 2 == text.length() || text.charAt(at + 2) <= ' ');
    }

    /** La fine di un nome o di una stringa, con l'apice raddoppiato. */
    private int quotedEnd(char quote, String keyword) {
        for (int i = at + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && quote != '`') {
                // Se è un escape lo decide il sql_mode, che qui non si conosce.
                break;
            }
            if (c == quote) {
                if (i + 1 == text.length() || text.charAt(i + 1) != quote) {
                    return i + 1;
                }
                i++;
            }
        }
        throw refuse(MySqlText.SOURCE_UNREADABLE, keyword);
    }

    /** I caratteri di un nome senza apici: lettere, cifre, {@code _}, {@code $} e tutto ciò che non è ASCII. */
    private static boolean isWord(char c) {
        return c >= 0x80 || c == '_' || c == '$' || c >= '0' && c <= '9' || c >= 'A' && c <= 'Z'
                || c >= 'a' && c <= 'z';
    }

    static ExplainedArgumentException refuse(MySqlText reason, Object... args) {
        return new ExplainedArgumentException(Explanation.of(reason, args));
    }
}
