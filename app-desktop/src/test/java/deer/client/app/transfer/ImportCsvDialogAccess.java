package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.transfer.RecordReader;
import java.io.IOException;
import java.nio.file.Path;

/** Il lettore che sceglie la finestra d'importazione, per le prove dell'interfaccia di un altro pacchetto. */
public final class ImportCsvDialogAccess {
    private ImportCsvDialogAccess() {}

    /** Il lettore del file secondo l'estensione, come nella finestra d'importazione. */
    public static RecordReader open(AppContext app, Path file) throws IOException {
        return ImportCsvDialog.open(app, file, null, null, null);
    }
}
