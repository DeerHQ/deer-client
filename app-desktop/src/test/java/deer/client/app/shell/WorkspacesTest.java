package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.WorkspaceState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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

    @Test
    void ilSalvataggioConservaLoScriptRicevutoELeModificheLocali(@TempDir Path data) throws Exception {
        var workspaces = new Workspaces(data);
        var opened = new WorkspaceState(List.of(new WorkspaceState.Editor("SQL", "", "SELECT 1", "")), 0);
        var received = new WorkspaceState(List.of(new WorkspaceState.Editor("SQL", "", "SELECT 101", "")), 0);
        var local = new WorkspaceState(List.of(new WorkspaceState.Editor("SQL", "", "SELECT 2", "")), 0);
        var latest = new WorkspaceState(List.of(new WorkspaceState.Editor("SQL", "", "SELECT 3", "")), 0);
        var copies = new ArrayList<String>();
        workspaces.write("Vendite", opened);
        var draft = workspaces.draft("Vendite", opened, opened);

        workspaces.write("Vendite", received);
        draft.save(opened, copies::add);
        assertEquals(received, workspaces.read("Vendite"));
        assertEquals(List.of(), copies);

        draft.save(local, copies::add);
        draft.save(latest, copies::add);
        assertEquals(List.of("Vendite (2)"), copies);
        assertEquals(latest, workspaces.read("Vendite (2)"));
        assertEquals(received, workspaces.read("Vendite"));
    }
}
