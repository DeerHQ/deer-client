package deer.client.transfer;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.ControlCharacters;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Una tabella incollata dagli appunti (testo con tabulazioni o tabella HTML
 * da Excel, Google Fogli o una pagina web) che diventa una tabella nuova:
 * nomi delle colonne dalla prima riga, se è un'intestazione, tipi suggeriti
 * da {@link TypeGuess} su tutte le righe, {@code CREATE TABLE} nel dialetto
 * del database di destinazione ({@link DatabasePlugin#createTableSql}) e
 * righe convertite nel tipo di ogni colonna.
 *
 * @param columns i nomi delle colonne
 * @param types un tipo per colonna
 * @param rows le righe di dati, senza l'intestazione, tutte lunghe quanto le colonne
 * @param emptyText vero se in una colonna di testo una cella vuota è un testo vuoto e non un NULL
 */
public record PastedTable(List<String> columns, List<ImportType> types, List<List<String>> rows,
        boolean emptyText, Set<Integer> key, Set<Integer> required) {

    /** Precisione e scala scritte nel nome di un tipo decimale, come {@code DECIMAL(18,2)}. */
    private static final Pattern DECIMAL_SIZE = Pattern.compile("\\((\\d+),\\s*(\\d+)\\)");

    /** Copie immutabili. */
    public PastedTable {
        columns = List.copyOf(columns);
        types = List.copyOf(types);
        rows = List.copyOf(rows);
        key = Set.copyOf(key);
        required = Set.copyOf(required);
    }

    /** Una tabella senza chiave né colonne obbligatorie. */
    public PastedTable(List<String> columns, List<ImportType> types, List<List<String>> rows, boolean emptyText) {
        this(columns, types, rows, emptyText, Set.of(), Set.of());
    }

    /**
     * La tabella con le scelte dell'utente.
     *
     * @param key le posizioni delle colonne della chiave primaria
     * @param required le posizioni delle colonne obbligatorie
     * @throws IllegalArgumentException se due colonne hanno lo stesso nome
     */
    public PastedTable edited(List<String> names, List<ImportType> chosen, Set<Integer> key,
            Set<Integer> required) {
        Set<String> seen = new HashSet<>();
        for (String name : names) {
            if (name.isBlank() || !seen.add(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException(name);
            }
        }
        return new PastedTable(names, chosen, rows, emptyText, key, required);
    }

    /** Una tabella dove una cella vuota è un NULL. */
    public PastedTable(List<String> columns, List<ImportType> types, List<List<String>> rows) {
        this(columns, types, rows, false);
    }

    /**
     * La tabella dalle righe incollate.
     *
     * @param raw le righe, la prima forse un'intestazione
     * @param firstRowIsHeader vero se la prima riga dà i nomi delle colonne
     * @return la tabella
     * @throws IllegalArgumentException se non ci sono righe
     */
    public static PastedTable of(List<List<String>> raw, boolean firstRowIsHeader) {
        return of(CopiedTable.ofRows(raw), firstRowIsHeader);
    }

    /**
     * La tabella da ciò che c'è negli appunti. Se le celle sono quelle
     * dell'origine ({@link CopiedTable#exact}) i valori non cambiano: un NULL
     * resta NULL, un testo vuoto resta vuoto, e una colonna di testo resta di
     * testo anche se contiene solo numeri.
     *
     * @param copied gli appunti
     * @param firstRowIsHeader vero se la prima riga di {@link CopiedTable#allRows()} dà i nomi delle colonne
     * @throws IllegalArgumentException se non ci sono righe
     */
    public static PastedTable of(CopiedTable copied, boolean firstRowIsHeader) {
        List<List<String>> raw = copied.allRows();
        if (raw.isEmpty() || firstRowIsHeader && raw.size() == 1 && raw.getFirst().isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(TransferProblem.NO_CLIPBOARD_ROWS));
        }
        int width = raw.stream().mapToInt(List::size).max().orElse(0);
        List<String> header = firstRowIsHeader ? raw.getFirst() : List.of();
        List<String> names = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (int i = 0; i < width; i++) {
            String h = i < header.size() ? header.get(i) : null;
            String base = h == null || h.isBlank() ? "colonna_" + (i + 1) : h.strip();
            String name = base;
            for (int n = 2; !used.add(name.toLowerCase(Locale.ROOT)); n++) {
                name = base + "_" + n;
            }
            names.add(name);
        }
        List<List<String>> data = new ArrayList<>();
        for (List<String> r : raw.subList(firstRowIsHeader ? 1 : 0, raw.size())) {
            List<String> row = new ArrayList<>(r);
            while (row.size() < width) {
                row.add(copied.exact() ? null : "");
            }
            data.add(row);
        }
        List<ImportType> types = new ArrayList<>(TypeGuess.guessColumns(data, width));
        for (int i = 0; i < width && copied.exact(); i++) {
            if (i < copied.text().size() && copied.text().get(i) && !sameText(types.get(i), data, i)) {
                types.set(i, ImportType.TEXT);
            }
        }
        return new PastedTable(names, types, data, copied.exact());
    }

    /**
     * Vero se una colonna di testo si può convertire senza cambiare niente:
     * solo le date e le ore scritte come le riscrive il tipo. Un codice fatto
     * di cifre resta un testo.
     */
    private static boolean sameText(ImportType type, List<List<String>> data, int column) {
        if (type != ImportType.DATE && type != ImportType.TIMESTAMP) {
            return type == ImportType.TEXT;
        }
        for (List<String> r : data) {
            String v = r.get(column);
            if (v != null && (v.isBlank() || !String.valueOf(type.parse(v)).equals(v.replace(' ', 'T')))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Vero se la prima riga sembra un'intestazione: tutte le celle piene,
     * diverse tra loro e nessuna un numero, mentre sotto almeno una colonna
     * ha dati non di testo; oppure tutte le righe sono di testo e la prima ha
     * celle tutte diverse dalle altre righe.
     *
     * @param raw le righe incollate
     */
    public static boolean looksLikeHeader(List<List<String>> raw) {
        if (raw.size() < 2) {
            return false;
        }
        List<String> first = raw.getFirst();
        Set<String> seen = new HashSet<>();
        for (String cell : first) {
            if (cell == null || cell.isBlank() || !seen.add(cell.strip().toLowerCase(Locale.ROOT))
                    || isNumber(cell.strip())) {
                return false;
            }
        }
        List<ImportType> below = TypeGuess.guessColumns(raw.subList(1, raw.size()), first.size());
        if (below.stream().anyMatch(t -> t != ImportType.TEXT)) {
            return true;
        }
        // Tutto testo: è un'intestazione se nessun suo valore si ripete sotto nella stessa colonna.
        for (int i = 0; i < first.size(); i++) {
            int col = i;
            String h = first.get(i).strip();
            if (raw.subList(1, raw.size()).stream().anyMatch(r -> col < r.size() && h.equals(r.get(col)))) {
                return false;
            }
        }
        return true;
    }

    /**
     * La definizione della tabella nel database di destinazione: tipi del
     * dialetto ({@link DatabasePlugin#portableColumnType}), testi lunghi
     * quanto serve, nessuna chiave.
     *
     * @param plugin il plugin di destinazione
     * @param table la tabella nuova
     * @return la definizione
     */
    public TableInfo definition(DatabasePlugin plugin, MetaNode table) {
        List<ColumnDef> defs = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            ImportType t = types.get(i);
            int jdbc = jdbcType(t, plugin);
            int size = 0;
            int scale = 0;
            if (jdbc == Types.VARCHAR) {
                int max = 1;
                for (List<String> r : rows) {
                    max = Math.max(max, r.get(i) == null ? 0 : r.get(i).length());
                }
                // Margine per i dati che arriveranno: il doppio, arrotondato, fino a 4000.
                size = max > 2000 ? 0 : Math.max(50, Integer.highestOneBit(max * 2 - 1) << 1);
                size = Math.min(size, 4000);
            } else if (jdbc == Types.DECIMAL) {
                int intDigits = 1;
                for (List<String> r : rows) {
                    String v = r.get(i) == null ? "" : r.get(i).strip().replace(',', '.');
                    if (!v.isEmpty()) {
                        java.math.BigDecimal d = new java.math.BigDecimal(v);
                        scale = Math.max(scale, Math.max(0, d.scale()));
                        intDigits = Math.max(intDigits, d.precision() - d.scale());
                    }
                }
                // La scala è quella dei dati: i limiti del motore li mette il dialetto.
                size = Math.max(18, intDigits + scale);
            }
            String typeName = plugin.portableColumnType(jdbc, size, scale);
            Matcher declared = DECIMAL_SIZE.matcher(typeName);
            if (jdbc == Types.DECIMAL && declared.find()) {
                // Precisione e scala sono quelle scritte, forse ridotte dal motore.
                size = Integer.parseInt(declared.group(1));
                scale = Integer.parseInt(declared.group(2));
            }
            defs.add(new ColumnDef(columns.get(i), typeName, jdbc, size, scale, !key.contains(i) && !required.contains(i),
                    "", false, "", i + 1));
        }
        return new TableInfo(table, defs, key.stream().sorted().map(columns::get).toList(), List.of(), List.of(),
                "");
    }

    /**
     * Le colonne dove il database salverebbe, senza dare un errore, un valore diverso da quello incollato
     * ({@link DatabasePlugin#keepsValue}): si dice prima di inserire.
     *
     * @param plugin il plugin di destinazione
     * @param table la tabella nuova
     * @return i nomi delle colonne, vuoto se nessun valore cambia
     * @throws IllegalArgumentException se un valore non si converte
     */
    public List<String> lossyColumns(DatabasePlugin plugin, MetaNode table) {
        List<ColumnDef> defs = definition(plugin, table).columns();
        List<List<Object>> values = values(plugin);
        List<String> out = new ArrayList<>();
        for (int c = 0; c < columns.size(); c++) {
            int column = c;
            if (values.stream().anyMatch(row -> !plugin.keepsValue(defs.get(column), row.get(column)))) {
                out.add(columns.get(c));
            }
        }
        return out;
    }

    /**
     * Il {@code CREATE TABLE} nel dialetto di destinazione, senza punto e virgola.
     *
     * @param plugin il plugin di destinazione
     * @param table la tabella nuova
     */
    public String createTableSql(DatabasePlugin plugin, MetaNode table) {
        return DatabasePlugin.stripTerminator(plugin.createTableSql(definition(plugin, table)));
    }

    /**
     * Le righe convertite nel tipo di ogni colonna; le celle vuote sono NULL,
     * salvo i testi vuoti con {@link #emptyText}.
     * Dove il database salva date e ore come testo restano testo ISO 8601.
     *
     * @param plugin il plugin di destinazione
     * @return le righe, nell'ordine di {@link #columns()}
     * @throws IllegalArgumentException se un valore non si converte, con riga e colonna
     */
    public List<List<Object>> values(DatabasePlugin plugin) {
        List<List<Object>> out = new ArrayList<>(rows.size());
        for (int r = 0; r < rows.size(); r++) {
            List<Object> row = new ArrayList<>(columns.size());
            for (int c = 0; c < columns.size(); c++) {
                String v = rows.get(r).get(c);
                try {
                    boolean none = v == null || v.isEmpty() && !(emptyText && types.get(c) == ImportType.TEXT);
                    Object parsed = none ? null : types.get(c).parse(v);
                    row.add(parsed instanceof java.time.temporal.Temporal && plugin.storesTemporalAsText()
                            ? parsed.toString() : parsed);
                } catch (IllegalArgumentException e) {
                    throw new ExplainedArgumentException(Explanation.of(TransferProblem.CELL, r + 1, columns.get(c),
                            Explanation.detail(e)), e);
                }
            }
            out.add(row);
        }
        return out;
    }

    /**
     * Gli {@code INSERT} delle prime righe, per l'anteprima, con i letterali
     * del dialetto di destinazione ({@link DatabasePlugin#shownLiteral}).
     *
     * @param plugin il plugin di destinazione
     * @param table la tabella nuova
     * @param limit quante righe al massimo
     * @return un'istruzione per riga, senza punto e virgola
     * @throws IllegalArgumentException se una cella ha un testo che il motore non può tenere
     */
    public List<String> insertPreview(DatabasePlugin plugin, MetaNode table, int limit) {
        TableInfo def = definition(plugin, table);
        List<List<Object>> values = values(plugin);
        String cols = String.join(", ", columns.stream().map(plugin::quoteIdentifier).toList());
        List<String> out = new ArrayList<>();
        for (List<Object> row : values.subList(0, Math.min(limit, values.size()))) {
            for (int c = 0; c < row.size(); c++) {
                // Un testo che il motore non può tenere, come uno con il carattere nullo, si dice già qui.
                plugin.valueLiteral(row.get(c), def.columns().get(c).jdbcType());
            }
            out.add(ControlCharacters.statement(plugin, literal -> {
                List<String> literals = new ArrayList<>();
                for (int c = 0; c < row.size(); c++) {
                    literals.add(literal.apply(row.get(c), def.columns().get(c).jdbcType()));
                }
                return "INSERT INTO " + plugin.qualified(table) + " (" + cols + ") VALUES ("
                        + String.join(", ", literals) + ")";
            }));
        }
        return out;
    }

    private static boolean isNumber(String s) {
        try {
            ImportType.DECIMAL.parse(s);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Il tipo JDBC di una colonna nuova; le date restano testo dove il database le salva come testo. */
    static int jdbcType(ImportType type, DatabasePlugin plugin) {
        return switch (type) {
            case INTEGER -> Types.BIGINT;
            case DECIMAL -> Types.DECIMAL;
            case BOOLEAN -> Types.BOOLEAN;
            case DATE -> plugin.storesTemporalAsText() ? Types.VARCHAR : Types.DATE;
            case TIMESTAMP -> plugin.storesTemporalAsText() ? Types.VARCHAR : Types.TIMESTAMP;
            case ARRAY, TEXT -> Types.VARCHAR;
        };
    }
}
