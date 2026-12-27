package deer.client.platform.windows;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

@EnabledOnOs(OS.WINDOWS)
class WindowsDocumentsFolderTest {

    @Test
    void windowsDiceDoveStaDocumenti() {
        var documents = new WindowsDocumentsFolderProvider().documents().orElseThrow();
        assertTrue(documents.isAbsolute() && Files.isDirectory(documents), documents.toString());
    }
}
