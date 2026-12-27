package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import org.junit.jupiter.api.Test;

/** I nomi dei workspace con la cartella ferma: le letture partono solo quando la prova le fa finire. */
class WorkspaceNamesTest {
    private List<String> folder = List.of("Analisi", "Vendite");
    private final Queue<Runnable> readings = new ArrayDeque<>();
    private final List<List<String>> shown = new ArrayList<>();
    private final WorkspaceNames names = new WorkspaceNames(() -> folder, readings::add, Runnable::run);

    WorkspaceNamesTest() {
        names.load();
        names.onChange(() -> shown.add(names.all()));
    }

    @Test
    void ilMenuHaSubitoINomiEAvvisaSoloSeCambiano() {
        names.refresh();
        assertEquals(List.of("Analisi", "Vendite"), names.all(), "senza aspettare la cartella");
        readings.remove().run();
        assertTrue(shown.isEmpty());
        folder = List.of("Analisi");
        names.refresh();
        readings.remove().run();
        assertEquals(List.of(List.of("Analisi")), shown);
        assertTrue(names.contains(" ANALISI ") && !names.contains("Vendite"));
    }

    @Test
    void senzaLaLetturaDellAvvioINomiArrivanoAppenaQualcunoLiMostra() {
        WorkspaceNames late = new WorkspaceNames(() -> folder, readings::add, Runnable::run);
        late.onChange(() -> shown.add(late.all()));
        assertTrue(late.all().isEmpty() && shown.isEmpty());
        readings.remove().run();
        assertEquals(List.of(folder), shown);
        assertTrue(readings.isEmpty());
    }

    @Test
    void unaCartellaFermaHaUnaLetturaSolaEUnaDopo() {
        names.refresh();
        names.refresh();
        names.refresh();
        assertEquals(1, readings.size());
        readings.remove().run();
        assertEquals(1, readings.size(), "chi ha chiesto durante la lettura ne ottiene una dopo");
        readings.remove().run();
        assertTrue(readings.isEmpty());
    }

    @Test
    void unaLetturaCominciataPrimaDiUnaModificaNonLaCancella() {
        names.refresh();
        names.added("Magazzino");
        assertEquals(List.of("Analisi", "Magazzino", "Vendite"), names.all());
        readings.remove().run();
        assertTrue(names.contains("Magazzino"), "l'elenco di prima non lo aveva ancora");
        folder = names.all();
        readings.remove().run();
        assertEquals(List.of("Analisi", "Magazzino", "Vendite"), names.all());
    }

    @Test
    void unoCheSiStaEliminandoNonSiVedePiuETornaSeNonRiesce() {
        names.removing("Vendite");
        assertEquals(List.of("Analisi"), names.all());
        names.refresh();
        readings.remove().run();
        assertFalse(names.contains("Vendite"), "il file c'è ancora, ma è in coda per sparire");
        names.removed("Vendite");
        readings.remove().run();
        assertTrue(names.contains("Vendite"), "l'eliminazione non è riuscita: decide la cartella");
    }
}
