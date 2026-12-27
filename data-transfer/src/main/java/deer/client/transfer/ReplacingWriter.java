package deer.client.transfer;

import deer.client.db.ColumnInfo;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Uno scrittore che sostituisce il file scelto solo quando è completo:
 * scrive in un {@link PartialFile} e, alla chiusura, ne fa il file scelto se
 * chi esporta ha detto con {@link #complete()} che è andato tutto bene.
 * Altrimenti il file di prima resta com'era.
 */
public final class ReplacingWriter implements RowWriter {
    /** Apre lo scrittore di un formato. */
    @FunctionalInterface
    public interface Opener {
        /** @param file dove scrivere, che non è ancora il file scelto */
        RowWriter open(Path file) throws IOException;
    }

    private final PartialFile file;
    private final RowWriter writer;
    private boolean complete;
    private boolean sealed;
    private boolean closed;

    private ReplacingWriter(PartialFile file, RowWriter writer) {
        this.file = file;
        this.writer = writer;
    }

    /**
     * Prepara la scrittura; il file scelto non cambia.
     *
     * @throws IOException se il file scelto non si può scrivere
     */
    public static ReplacingWriter open(Path target, Opener opener) throws IOException {
        PartialFile file = PartialFile.of(target);
        try {
            return new ReplacingWriter(file, opener.open(file.path()));
        } catch (IOException | RuntimeException e) {
            file.discard();
            throw e;
        }
    }

    @Override
    public void start(List<ColumnInfo> columns) throws IOException {
        writer.start(columns);
    }

    @Override
    public void row(List<Object> values) throws IOException {
        writer.row(values);
    }

    @Override
    public void end() throws IOException {
        writer.end();
    }

    /**
     * Scrive e chiude il file accanto, senza ancora sostituire quello scelto:
     * dopo, {@link #close()} deve solo cambiargli nome.
     */
    public void seal() throws IOException {
        if (!sealed) {
            sealed = true;
            // Chiudere scrive le ultime righe: se non riesce il file non è completo.
            writer.close();
        }
    }

    /** L'export è riuscito: {@link #close()} può sostituire il file scelto. */
    public void complete() {
        complete = true;
    }

    /** Chiude, poi sostituisce il file scelto o toglie quello scritto a metà. */
    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        try {
            seal();
        } catch (IOException | RuntimeException e) {
            file.discard();
            throw e;
        }
        if (complete) {
            file.keep();
        } else {
            file.discard();
        }
    }
}
