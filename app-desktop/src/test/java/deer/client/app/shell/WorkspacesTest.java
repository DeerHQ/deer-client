package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.WorkspaceState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I workspace nella loro cartella. */
class WorkspacesTest {
    @Test
    void unFileMessoAManoConUnNomeImpossibileSiSalta(@TempDir Path data) throws Exception {
        Workspaces workspaces = new Workspaces(data);
        workspaces.write("50% fatto", WorkspaceState.empty());
        Files.writeString(data.resolve("workspaces").resolve("100%.json"), "{}");
        assertEquals(List.of("50% fatto"), workspaces.names());
    }
}
