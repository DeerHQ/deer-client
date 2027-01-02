package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.notebook.Notebook;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La sessione salvata, con e senza il campo {@code unsaved} e le schede che non sono editor. */
class WorkspaceStateTest {
    @TempDir
    Path dir;

    @Test
    void unaSessioneScrittaSenzaUnsavedSiLeggeComeSalvata() throws IOException {
        Path file = Files.writeString(dir.resolve("session.json"), """
                {"editors": [{"title": "a.sql", "connectionId": "", "text": "select 1", "file": "a.sql",
                  "result": ""}], "selected": 0}
                """);
        WorkspaceState.Editor editor = new JsonFileStore<>(file, WorkspaceState.class).read().orElseThrow()
                .editors().getFirst();
        assertEquals("select 1", editor.text());
        assertFalse(editor.unsaved());
    }

    @Test
    void unaSessioneDiPrimaNonHaAltreSchede() throws IOException {
        Path file = Files.writeString(dir.resolve("session.json"), """
                {"editors": [{"title": "a", "connectionId": "", "text": "", "file": ""}], "selected": 0,
                 "layout": null, "connections": ["c1"]}
                """);
        WorkspaceState state = new JsonFileStore<>(file, WorkspaceState.class).read().orElseThrow();
        assertEquals(1, state.editors().size());
        assertNull(state.others());
    }

    @Test
    void notebookETabelleSiSalvanoSenzaRisultatiESiRileggono() throws IOException {
        Notebook.Result result = new Notebook.Result("2026-12-24T08:00:00Z", 1, false, null, null,
                List.of(new Notebook.Column("nome", "TEXT", 12)), null, List.of(List.of("riservato")));
        Notebook ran = new Notebook(Notebook.FORMAT, "Vendite", null, List.of(
                new Notebook.Cell("t", Notebook.Kind.MARKDOWN, null, null, "Testo", null, null),
                new Notebook.Cell("q", Notebook.Kind.SQL, "q1", new Notebook.ConnectionRef("c1", "Negozio"),
                        "select 1", null, result)));
        List<WorkspaceState.OtherTab> others = List.of(
                new WorkspaceState.OtherTab(0, true, new WorkspaceState.NotebookTab("", ran.withoutResults(), true),
                        null),
                new WorkspaceState.OtherTab(1, false, new WorkspaceState.NotebookTab("b.deernb", null, false), null),
                new WorkspaceState.OtherTab(2, false, null, new WorkspaceState.ObjectTab("c1", "TABLE", "clienti",
                        null, "public", null, "DATA")));
        var store = new JsonFileStore<>(dir.resolve("session.json"), WorkspaceState.class);
        store.write(new WorkspaceState(List.of(), 0, null, null, others));

        assertFalse(Files.readString(store.file()).contains("riservato"));
        List<WorkspaceState.OtherTab> read = store.read().orElseThrow().others();
        assertEquals(others, read);
        assertEquals(ran, read.getFirst().notebook().content().withResultsOf(ran));
    }

    @Test
    void gruppiENomiDelleSchedeSiRitrovano() throws Exception {
        var groups = new WorkspaceState.Groups(List.of(1, 2), 0, 2, 0.4,
                List.of(new WorkspaceState.Mark(2, true, "Ordini")));
        var store = new JsonFileStore<>(dir.resolve("gruppi.json"), WorkspaceState.class);
        store.write(new WorkspaceState(List.of(), 0, null, null, List.of(), groups));

        assertEquals(groups, store.read().orElseThrow().groups());
    }

    @Test
    void unaCellaModificataNonPrendeIlRisultatoDelFile() {
        Notebook.Result result = new Notebook.Result("2026-12-24T08:00:00Z", 0, false, 3L, null, null, null, null);
        Notebook saved = new Notebook(Notebook.FORMAT, "", null, List.of(
                new Notebook.Cell("q", Notebook.Kind.SQL, "q1", null, "select 1", null, result)));
        Notebook edited = new Notebook(Notebook.FORMAT, "", null, List.of(
                saved.cells().getFirst().withResult(null).withText("select 2")));
        assertNull(edited.withResultsOf(saved).cells().getFirst().result());
    }

    @Test
    void unaSchedaIncompletaNonFaPerdereLeAltre() throws IOException {
        Path file = Files.writeString(dir.resolve("Vendite.json"), """
                {"editors": [{"title": "bozza", "text": "SELECT 741;", "file": "", "unsaved": true}, null, {}],
                 "selected": 0, "connections": [null], "others": [null]}
                """);
        WorkspaceState state = new JsonFileStore<>(file, WorkspaceState.class).read().orElseThrow();
        assertEquals(List.of("SELECT 741;", ""), state.editors().stream().map(WorkspaceState.Editor::text).toList());
        assertEquals("", state.editors().getLast().title());
        assertEquals(List.of(), state.connections());
        assertEquals(List.of(), state.others());
    }

    @Test
    void unaSessioneSenzaElencoDiEditorEVuota() throws IOException {
        Path file = Files.writeString(dir.resolve("session.json"), "{\"selected\": 0}");
        assertEquals(WorkspaceState.empty(), new JsonFileStore<>(file, WorkspaceState.class).read().orElseThrow());
    }

    @Test
    void unsavedSiSalvaESiRilegge() throws IOException {
        var store = new JsonFileStore<>(dir.resolve("session.json"), WorkspaceState.class);
        store.write(new WorkspaceState(List.of(
                new WorkspaceState.Editor("a.sql", "", "select 1", "a.sql", "", true)), 0));
        assertTrue(store.read().orElseThrow().editors().getFirst().unsaved());
    }
}
