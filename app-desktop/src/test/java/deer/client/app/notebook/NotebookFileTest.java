package deer.client.app.notebook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NotebookFileTest {
    @TempDir
    Path dir;

    private static Notebook sample() {
        Notebook.Result result = new Notebook.Result("2026-12-13T10:15:30Z", 3, false, null, null,
                List.of(new Notebook.Column("nome", "TEXT", java.sql.Types.VARCHAR),
                        new Notebook.Column("totale", "REAL", java.sql.Types.DOUBLE)),
                List.of(), List.of(List.of("Ada", "12.5"), Arrays.asList("Grace", null), List.of("Alan", "3")));
        return new Notebook(Notebook.FORMAT, "Vendite", new Notebook.Settings(50, true), List.of(
                new Notebook.Cell("a1", Notebook.Kind.MARKDOWN, null, null, "# Vendite\n\nPer cliente.", null, null),
                new Notebook.Cell("b2", Notebook.Kind.SQL, "top", new Notebook.ConnectionRef("c-1", "Negozio"),
                        "SELECT nome, totale FROM totali", null, result),
                new Notebook.Cell("c3", Notebook.Kind.CHART, null, null, null, new Notebook.ChartSpec("top", "BAR",
                        "nome", List.of("totale"), "SUM"), null)));
    }

    @Test
    void ilNotebookSalvatoERilettoEUguale() throws IOException {
        Path file = dir.resolve("vendite.deernb");
        NotebookFile.write(sample(), file);
        Notebook back = NotebookFile.read(file);
        assertEquals(sample(), back);
        assertEquals(Notebook.Kind.CHART, back.cells().get(2).kind());
        assertNull(back.cells().get(1).result().rows().get(1).get(1));
    }

    @Test
    void ilRisultatoNonSegueLaCellaSuUnAltraConnessione() throws IOException {
        Notebook nb = sample();
        Notebook.Cell cell = nb.cell("top").orElseThrow();
        assertEquals(cell, cell.withConnection(new Notebook.ConnectionRef("c-1", "Negozio")));
        assertNull(cell.withConnection(null).result());
        var other = new Notebook.ConnectionRef("c-2", "Negozio");
        var changed = new Notebook(nb.format(), nb.title(), nb.settings(), List.of(cell.withConnection(other)));
        Path file = dir.resolve("altra.deernb");
        NotebookFile.write(changed, file);
        Notebook.Cell saved = NotebookFile.read(file).withResultsOf(nb).cell("top").orElseThrow();
        assertEquals(other, saved.connection());
        assertEquals(cell.text(), saved.text());
        assertNull(saved.result());
    }

    @Test
    void loStessoNotebookDaSempreGliStessiByte() {
        String a = NotebookFile.toJson(sample());
        String b = NotebookFile.toJson(sample());
        assertEquals(a, b);
        assertFalse(a.contains("\r"), "solo a capo \\n, su ogni sistema");
        assertTrue(a.endsWith("}\n"));
        // L'ordine dei campi è quello del formato, non alfabetico.
        assertTrue(a.indexOf("\"format\"") < a.indexOf("\"title\"") && a.indexOf("\"title\"") < a.indexOf(
                "\"settings\"") && a.indexOf("\"settings\"") < a.indexOf("\"cells\""), a);
        assertTrue(a.indexOf("\"id\" : \"b2\"") < a.indexOf("\"kind\" : \"sql\""), a);
        assertTrue(a.contains("\"kind\" : \"markdown\"") && a.contains("\"kind\" : \"chart\""));
        // I campi vuoti non ci sono: una cella di testo non ha connessione né risultato.
        assertFalse(a.substring(0, a.indexOf("\"b2\"")).contains("\"connection\""));
    }

    @Test
    void cambiareUnaCellaCambiaSoloLeSueRighe() {
        Notebook nb = sample();
        List<Notebook.Cell> cells = new java.util.ArrayList<>(nb.cells());
        cells.set(0, cells.getFirst().withText("# Vendite\n\nPer cliente e mese."));
        Notebook changed = new Notebook(nb.format(), nb.title(), nb.settings(), cells);
        List<String> before = NotebookFile.toJson(nb).lines().toList();
        List<String> after = NotebookFile.toJson(changed).lines().toList();
        assertEquals(before.size(), after.size());
        int diff = 0;
        for (int i = 0; i < before.size(); i++) {
            if (!before.get(i).equals(after.get(i))) {
                diff++;
            }
        }
        assertEquals(1, diff);
    }

    @Test
    void unFileConCelleSenzaIdONomiDoppiSiSistema() throws IOException {
        String json = """
                {"format": 1, "title": "x", "cells": [
                  {"kind": "sql", "label": "q", "text": "SELECT 1"},
                  {"kind": "sql", "label": "Q", "text": "SELECT 2"},
                  {"kind": "sql", "label": "1 non valido", "text": "SELECT 3"},
                  {"kind": "markdown", "label": "via", "text": "ciao", "result": {"rowCount": 1}},
                  {"kind": "chart"}
                ], "campoSconosciuto": true}
                """;
        Notebook nb = NotebookFile.fromJson(json);
        assertEquals(5, nb.cells().size());
        assertEquals("q", nb.cells().get(0).label());
        assertFalse(nb.cells().get(1).label().equalsIgnoreCase("q"));
        assertTrue(Notebook.LABEL.matcher(nb.cells().get(2).label()).matches());
        assertNull(nb.cells().get(3).label());
        assertNull(nb.cells().get(3).result(), "una cella di testo non ha risultati");
        assertTrue(nb.cells().stream().allMatch(c -> c.id() != null && !c.id().isBlank()));
        assertEquals(5, nb.cells().stream().map(Notebook.Cell::id).distinct().count());
        assertEquals(Notebook.DEFAULT_SAVED_ROWS, nb.settings().savedRows());
    }

    @Test
    void unFormatoPiuNuovoOUnFileRottoNonSiAprono() throws IOException {
        IOException newer = assertThrows(IOException.class, () -> NotebookFile.fromJson("{\"format\": 99}"));
        assertTrue(newer.getMessage().contains("più nuova"));
        assertThrows(IOException.class, () -> NotebookFile.fromJson("{non è json"));
        Path broken = dir.resolve("rotto.deernb");
        Files.writeString(broken, "[]", StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> NotebookFile.read(broken));
    }

    @Test
    void lEstensioneRiconosceINotebook() {
        assertTrue(NotebookFile.isNotebook(Path.of("a", "Report.DEERNB")));
        assertFalse(NotebookFile.isNotebook(Path.of("a", "report.sql")));
    }

    @Test
    void leRigheSalvateHannoUnLimite() {
        assertEquals(Notebook.MAX_SAVED_ROWS, new Notebook.Settings(1_000_000, false).savedRows());
        assertEquals(0, new Notebook.Settings(-5, false).savedRows());
    }

    /** Il limite vale per i risultati già nel notebook, senza rieseguire; il conteggio resta. */
    @Test
    void nelFileRestanoAlPiuLeRigheDelleImpostazioni() throws IOException {
        for (int limit : new int[] {0, 1, 3, 100}) {
            Notebook nb = new Notebook(Notebook.FORMAT, "Vendite", new Notebook.Settings(limit, false),
                    sample().cells());
            Notebook.Result back = NotebookFile.fromJson(NotebookFile.toJson(nb)).cells().get(1).result();
            assertEquals(Math.min(3, limit), back.rows().size());
            assertEquals(3, back.rowCount());
            assertEquals(limit < 3, back.truncated());
        }
    }

    @Test
    void unRisultatoDiUnTestoCambiatoSiRiconosceAncheDopoLaRilettura() throws IOException {
        Notebook.Cell cell = sample().cells().get(1);
        assertFalse(cell.outdated(), "un file di prima non dice quale testo ha eseguito");
        Notebook.Cell ran = cell.withResult(cell.result().ranBy(cell.text()));
        assertFalse(ran.withText(cell.text() + "\n").outdated());
        Notebook nb = new Notebook(Notebook.FORMAT, "Vendite", Notebook.Settings.DEFAULT,
                List.of(ran.withText("SELECT 42 AS prova;")));
        Notebook.Cell back = NotebookFile.fromJson(NotebookFile.toJson(nb)).cells().getFirst();
        assertTrue(back.outdated());
        assertFalse(back.withText(cell.text()).outdated());
    }
}
