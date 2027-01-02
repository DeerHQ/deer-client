package deer.client.updater;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackageManagersTest {
    @Test
    void ilComandoSoloSeIlGestoreSiRiconosce(@TempDir Path root) throws Exception {
        assertEquals(Optional.empty(), PackageManagers.command("/opt/deer-client/bin/deer-client", "Linux", root));
        Path sources = Files.createDirectories(root.resolve("etc/apt/sources.list.d"));
        Files.createFile(sources.resolve("deer-client.sources"));
        assertEquals(Optional.of("sudo apt update && sudo apt install --only-upgrade deer-client"),
                PackageManagers.command("/opt/deer-client/bin/deer-client", "Linux", root));
        assertEquals(Optional.empty(), PackageManagers.command("/home/u/deer-client/bin/deer-client", "Linux", root));
    }
}
