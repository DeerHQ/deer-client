package deer.client.app.notebook;

import deer.client.app.I18n;
import deer.client.app.editor.FileStamp;
import deer.client.app.save.DocumentSaving;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Scrive il notebook di una scheda. Di ogni file ricorda com'era quando la
 * scheda lo ha letto o scritto: uno cambiato da un altro programma non si
 * sovrascrive senza il sì dell'utente, come per gli script. Il confronto
 * sta nel lavoro che scrive, fuori dal thread JavaFX; non tiene la scheda.
 */
final class NotebookSaving implements DocumentSaving.Writer<NotebookSaving.Snapshot> {
    /**
     * Il notebook da scrivere, com'era alla versione data.
     *
     * @param chosen il file è stato scelto nel selettore, che ha già chiesto se sostituirlo
     * @param approved l'impronta del file cambiato che l'utente ha detto di sovrascrivere, o {@code null}
     */
    record Snapshot(Notebook notebook, long version, boolean chosen, String approved) {}

    /** Il file non è come la scheda lo conosce: non si è scritto. */
    static final class ChangedOutside extends IOException {
        private static final long serialVersionUID = 1L;
        /** L'impronta trovata. */
        final String found;

        ChangedOutside(String found) {
            super(I18n.t("save.external.reason"));
            this.found = found;
        }

        boolean missing() {
            return FileStamp.MISSING.equals(found);
        }
    }

    private final Map<Path, String> known = new ConcurrentHashMap<>();

    /** Com'era il file quando la scheda lo ha letto; vuoto se non si sa. */
    void know(Path file, String stamp) {
        if (stamp != null && !stamp.isBlank()) {
            known.put(key(file), stamp);
        }
    }

    /** L'impronta che la scheda conosce del file, vuota se non c'è. */
    String stamp(Path file) {
        return file == null ? "" : known.getOrDefault(key(file), "");
    }

    @Override
    public void write(Snapshot snapshot, Path file) throws IOException {
        String expected = snapshot.chosen() ? null : known.get(key(file));
        if (expected != null) {
            FileStamp.Found found = FileStamp.read(file);
            if (found != null && !found.stamp().equals(expected) && !found.stamp().equals(snapshot.approved())
                    && !found.stamp().equals(FileStamp.of(NotebookFile.toJson(snapshot.notebook())))) {
                throw new ChangedOutside(found.stamp());
            }
        }
        known.put(key(file), NotebookFile.write(snapshot.notebook(), file));
    }

    private static Path key(Path file) {
        return file.toAbsolutePath().normalize();
    }
}
