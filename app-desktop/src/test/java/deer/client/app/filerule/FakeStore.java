package deer.client.app.filerule;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

/** In {@link FileRuleTest} fa un servizio che più finestre condividono. */
final class FakeStore {
    private FakeStore() {}

    static void load(Path file) {
        try {
            new JsonFileStore<>(file, String.class).read();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
