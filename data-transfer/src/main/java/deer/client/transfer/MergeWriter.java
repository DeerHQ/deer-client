package deer.client.transfer;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Un'istruzione di inserimento o aggiornamento per riga, nella sintassi del database di destinazione: eseguita
 * due volte non crea doppioni.
 */
public final class MergeWriter extends AbstractRowWriter {
    private final Writer out;
    private final Function<List<String>, String> statement;

    /**
     * @param options i letterali del dialetto di destinazione
     * @param statement l'istruzione dai letterali di una riga, nell'ordine delle colonne
     */
    public MergeWriter(Path file, ExportOptions options, Function<List<String>, String> statement)
            throws IOException {
        super(options);
        this.out = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
        this.statement = statement;
    }

    @Override
    void writeStart() {
        // Nessuna intestazione.
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        List<String> literals = new ArrayList<>(values.size());
        for (int i = 0; i < values.size(); i++) {
            Object v = values.get(i);
            literals.add(switch (Values.kind(v)) {
                case NULL -> "NULL";
                case NUMBER -> Values.number((Number) v);
                case BOOLEAN -> options.booleanLiteral().apply((Boolean) v);
                case BINARY -> options.binaryLiteral().apply((byte[]) v);
                case TEMPORAL, TEXT -> options.stringLiteral().apply(Values.text(v, options.dateFormat()),
                        columns.get(i));
            });
        }
        out.write(statement.apply(literals));
        out.write('\n');
    }

    @Override
    void writeEnd() throws IOException {
        out.flush();
    }

    @Override
    public void close() throws IOException {
        out.close();
    }
}
