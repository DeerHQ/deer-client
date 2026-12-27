package deer.client.app.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.ModelFile;
import deer.client.app.save.DocumentSaving;
import deer.client.app.save.FileFermo;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Un modello salvato e riaperto con il file fermo: la lettura chiesta dopo vede il salvataggio. */
class ModelloFermoTest {
    @TempDir
    Path dir;

    @Test
    void openingAfterASaveSeesTheSavedModel() throws Exception {
        WriteBehind writes = new WriteBehind();
        Path file = dir.resolve("m." + ModelFile.EXTENSION);
        DocumentSaving<DataModel> saving = new DocumentSaving<>(writes, Runnable::run, ModelFile::write);
        DataModel model = DataModel.empty("Negozio");
        try (FileFermo stuck = new FileFermo(writes, file)) {
            saving.save(file, model, (target, value) -> { }, e -> { throw new AssertionError(e); });
            CompletableFuture<DataModel> read = FileTurns.submit(writes, file, () -> ModelFile.read(file));
            assertFalse(read.isDone());
            assertFalse(Files.exists(file));
            stuck.sblocca();
            assertEquals("Negozio", read.get(30, TimeUnit.SECONDS).name());
        }
    }

    /** Salvato «uno», chiesto «due» e poi annullato: chiudendo, «uno» sullo schermo andrebbe perso. */
    @Test
    void whileASaveIsWaitingDirtyComparesWithWhatItWillWrite() {
        CompletableFuture<Boolean> waiting = new CompletableFuture<>();
        assertTrue(ModelDesignerWindow.differs("uno", "uno", waiting, "due"));
        assertFalse(ModelDesignerWindow.differs("due", "uno", waiting, "due"));
        waiting.complete(false);
        assertTrue(ModelDesignerWindow.differs("due", "uno", waiting, "due"));
        assertFalse(ModelDesignerWindow.differs("uno", "uno", waiting, "due"));
        assertFalse(ModelDesignerWindow.differs("uno", "uno", null, null));
    }
}
