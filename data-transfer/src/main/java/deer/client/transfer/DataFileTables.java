package deer.client.transfer;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.db.ColumnInfo;
import deer.client.db.DataFileEngine;
import deer.client.db.DataFileEngine.Format;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * File di dati aperti come tabelle di un motore locale ({@link DataFileEngine}):
 * una vista per ogni file CSV, TSV, Parquet o JSON, che il motore rilegge a
 * ogni query, così una modifica al file si vede subito. I file XLSX, che il
 * motore non legge senza scaricare un'estensione, si convertono con
 * {@link XlsxReader} in una tabella del motore, con i tipi suggeriti da
 * {@link TypeGuess}. Nessuno scrive mai sui file d'origine.
 */
public final class DataFileTables {
    /** Quante righe usare per la prima stima dei tipi di un foglio Excel. */
    static final int SAMPLE = 1000;

    private DataFileTables() {}

    /**
     * Un file da aprire.
     *
     * @param file il file, con il percorso assoluto
     * @param format il formato
     * @param table il nome della vista o della tabella
     */
    public record Source(Path file, Format format, String table) {}

    /**
     * Com'è andata l'apertura di un file.
     *
     * @param source il file
     * @param view vero se è una vista sul file, falso se è una tabella convertita
     * @param rows le righe convertite (solo per le tabelle)
     * @param rejected le righe scartate perché un valore non si convertiva
     * @param error il messaggio d'errore, vuoto se è andata bene
     * @param reason il motivo di un errore del client; {@code null} per un errore del motore o se è andata bene
     */
    public record Loaded(Source source, boolean view, long rows, long rejected, String error, Explanation reason) {
        /** Vero se il file è diventato una vista o una tabella. */
        public boolean ok() {
            return error.isEmpty();
        }
    }

    /**
     * I file di dati di una cartella, senza sottocartelle, in ordine di nome.
     *
     * @param folder la cartella
     * @return i file con un'estensione riconosciuta da {@link Format#of}
     * @throws IOException se la cartella non si legge
     */
    public static List<Path> filesIn(Path folder) throws IOException {
        try (Stream<Path> s = Files.list(folder)) {
            return s.filter(Files::isRegularFile).filter(p -> Format.of(p).isPresent())
                    .filter(p -> !p.getFileName().toString().startsWith("."))
                    .sorted().toList();
        }
    }

    /**
     * I nomi delle viste: il nome del file senza estensione, con le lettere
     * e le cifre, unico senza badare alle maiuscole.
     *
     * @param files i file
     * @return un {@link Source} per ogni file di un formato riconosciuto
     */
    public static List<Source> plan(List<Path> files) {
        Set<String> used = new HashSet<>();
        List<Source> out = new ArrayList<>();
        for (Path f : files) {
            var format = Format.of(f);
            if (format.isEmpty()) {
                continue;
            }
            String base = tableName(f);
            String name = base;
            for (int n = 2; !used.add(name.toLowerCase(Locale.ROOT)); n++) {
                name = base + "_" + n;
            }
            out.add(new Source(f.toAbsolutePath(), format.get(), name));
        }
        return out;
    }

    /** Il nome della tabella di un file: senza estensione, con {@code _} al posto di ciò che non è lettera o cifra. */
    static String tableName(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String clean = base.replaceAll("[^\\p{L}\\p{N}_]+", "_").replaceAll("^_+|_+$", "");
        if (clean.isEmpty()) {
            clean = "file";
        }
        return Character.isDigit(clean.charAt(0)) ? "t_" + clean : clean;
    }

    /**
     * L'istruzione che crea la vista di un file letto dal motore.
     *
     * @param plugin il plugin del motore
     * @param engine il motore
     * @param source il file
     * @return il {@code CREATE VIEW}
     */
    public static String viewSql(DatabasePlugin plugin, DataFileEngine engine, Source source) {
        return "CREATE VIEW " + plugin.quoteIdentifier(source.table()) + " AS SELECT * FROM "
                + engine.scan(source.file(), source.format());
    }

    /**
     * Apre un file come vista o, per un XLSX, come tabella convertita. Un
     * errore riguarda solo quel file: si scrive nel risultato.
     *
     * @param connection una connessione del motore
     * @param plugin il plugin del motore
     * @param engine il motore
     * @param source il file
     * @param when il testo dell'ora della conversione, per il commento delle tabelle
     * @return com'è andata
     */
    public static Loaded load(Connection connection, DatabasePlugin plugin, DataFileEngine engine, Source source,
            String when) {
        try {
            if (engine.readsNatively(source.format())) {
                try (Statement st = connection.createStatement()) {
                    st.execute("DROP VIEW IF EXISTS " + plugin.quoteIdentifier(source.table()));
                    st.execute(viewSql(plugin, engine, source));
                    // La vista si legge subito: un file illeggibile si scopre adesso, non alla prima query.
                    st.executeQuery("SELECT * FROM " + plugin.quoteIdentifier(source.table()) + " LIMIT 1").close();
                }
                return new Loaded(source, true, 0, 0, "", null);
            }
            return convertXlsx(connection, plugin, engine, source, when);
        } catch (SQLException | IOException | RuntimeException e) {
            try (Statement st = connection.createStatement()) {
                st.execute("DROP VIEW IF EXISTS " + plugin.quoteIdentifier(source.table()));
            } catch (SQLException ignored) {
                // Era una tabella, o non c'era.
            }
            return new Loaded(source, engine.readsNatively(source.format()), 0, 0,
                    e.getMessage() == null ? e.toString() : e.getMessage(), Explanation.find(e).orElse(null));
        }
    }

    private static Loaded convertXlsx(Connection connection, DatabasePlugin plugin, DataFileEngine engine,
            Source source, String when) throws IOException, SQLException {
        List<String> header;
        List<List<String>> sample = new ArrayList<>();
        BitSet textCodes = new BitSet();
        // Una colonna in fondo può non avere il titolo: conta la riga più larga di tutto il foglio.
        int width = 0;
        try (XlsxReader reader = XlsxReader.open(source.file())) {
            header = reader.next();
            List<String> row;
            while ((row = reader.next()) != null) {
                int cells = filled(row);
                width = Math.max(width, cells);
                if (sample.size() < SAMPLE) {
                    sample.add(row);
                } else {
                    recordTextCodes(textCodes, row, cells);
                }
            }
        }
        if (header == null || header.isEmpty()) {
            throw new ExplainedIOException(Explanation.of(TransferProblem.EMPTY_SHEET));
        }
        List<String> titles = new ArrayList<>(header);
        while (titles.size() < width) {
            titles.add(null);
        }
        List<String> names = columnNames(titles);
        List<ImportType> types = TypeGuess.guessColumns(sample, names.size());
        List<ColumnInfo> columns = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            ImportType type = types.get(i);
            if (textCodes.get(i) && (type == ImportType.INTEGER || type == ImportType.DECIMAL)) {
                type = ImportType.TEXT;
                types.set(i, type);
            }
            columns.add(new ColumnInfo(names.get(i), type.sqlName(), jdbcType(type)));
        }
        EngineTableWriter writer = new EngineTableWriter(connection, plugin, engine, null, source.table());
        long rejected;
        try (XlsxReader reader = XlsxReader.open(source.file())) {
            reader.next();
            ConvertedRows rows = CsvImportPlan.identity(names).convert(new PaddedReader(reader, names.size()), types,
                    ImportOptions.proposedFor(reader));
            writer.start(columns);
            while (rows.hasNext()) {
                writer.row(rows.next());
            }
            writer.end();
            rejected = rows.rejectedRows();
        } finally {
            writer.close();
        }
        plugin.commentSql(new MetaNode(MetaKind.TABLE, source.table(), null, null, null, null, "", false),
                "Convertita da " + source.file().getFileName() + " il " + when).ifPresent(sql -> {
                    try (Statement st = connection.createStatement()) {
                        st.execute(sql);
                    } catch (SQLException ignored) {
                        // Il commento è solo un promemoria.
                    }
                });
        return new Loaded(source, false, writer.rows(), rejected, "", null);
    }

    /** Segna le colonne con codici che perderebbero gli zeri se convertiti in numeri. */
    private static void recordTextCodes(BitSet textCodes, List<String> row, int cells) {
        for (int i = textCodes.nextClearBit(0); i < cells; i = textCodes.nextClearBit(i + 1)) {
            String value = row.get(i);
            if (value != null) {
                String text = value.strip();
                if (TypeGuess.leadingZero(text) && ImportType.DECIMAL.accepts(text)) {
                    textCodes.set(i);
                }
            }
        }
    }

    /** Quante celle ha una riga fino all'ultima con un valore: una cella solo formattata non fa una colonna. */
    private static int filled(List<String> row) {
        int n = row.size();
        while (n > 0 && (row.get(n - 1) == null || row.get(n - 1).isEmpty())) {
            n--;
        }
        return n;
    }

    /** I nomi delle colonne di un foglio: vuoti come {@code colonna_N}, ripetuti con un numero. */
    static List<String> columnNames(List<String> header) {
        Set<String> used = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (int i = 0; i < header.size(); i++) {
            String h = header.get(i);
            String base = h == null || h.isBlank() ? "colonna_" + (i + 1) : h.strip();
            String name = base;
            for (int n = 2; !used.add(name.toLowerCase(Locale.ROOT)); n++) {
                name = base + "_" + n;
            }
            out.add(name);
        }
        return out;
    }

    /** Il tipo JDBC con cui il motore crea la colonna di un tipo d'importazione. */
    static int jdbcType(ImportType type) {
        return switch (type) {
            case INTEGER -> Types.BIGINT;
            case DECIMAL -> Types.DECIMAL;
            case BOOLEAN -> Types.BOOLEAN;
            case DATE -> Types.DATE;
            case TIMESTAMP -> Types.TIMESTAMP;
            case ARRAY, TEXT -> Types.VARCHAR;
        };
    }

    /** Righe di lunghezza fissa: le celle mancanti in fondo valgono {@code null}. */
    private record PaddedReader(RecordReader inner, int width) implements RecordReader {
        @Override
        public List<String> next() throws IOException {
            List<String> row = inner.next();
            if (row == null || row.size() == width) {
                return row;
            }
            List<String> out = new ArrayList<>(row.subList(0, Math.min(width, row.size())));
            while (out.size() < width) {
                out.add(null);
            }
            return out;
        }

        @Override
        public long lineNumber() {
            return inner.lineNumber();
        }

        @Override
        public void close() throws IOException {
            inner.close();
        }
    }
}
