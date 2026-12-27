package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.grid.CellPath.Cell;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Tab e «Aggiungi riga» nella griglia: quale cella si apre. */
class PercorsoDelleCelleTest {
    /** Le colonne come si vedono: la 1 è nascosta, la 3 è spostata davanti alla 2. */
    private static final List<Integer> VISIBLE = List.of(0, 3, 2);

    private static Optional<Cell> next(int row, int column, boolean forward) {
        return CellPath.next(new Cell(row, column), VISIBLE, 3, forward, (r, c) -> r != 1 && c != 2);
    }

    @Test
    void siSegueLOrdineCheSiVedeSaltandoLeCelleCheNonSiModificano() {
        assertEquals(Optional.of(new Cell(0, 3)), next(0, 0, true));
        assertEquals(Optional.of(new Cell(2, 0)), next(0, 3, true), "la riga 1 è da cancellare, la colonna 2 calcolata");
        assertEquals(Optional.of(new Cell(0, 3)), next(2, 0, false));
    }

    @Test
    void allaFineEAllInizioDellaGrigliaNonCeUnAltraCella() {
        assertEquals(Optional.empty(), next(2, 3, true));
        assertEquals(Optional.empty(), next(0, 0, false));
    }

    @Test
    void unaRigaNuovaParteDallaPrimaColonnaVisibileDaScrivere() {
        assertEquals(OptionalInt.of(3), CellPath.firstToWrite(VISIBLE, Set.of(0, 1, 3), Set.of(0, 2)));
        assertEquals(OptionalInt.empty(), CellPath.firstToWrite(VISIBLE, Set.of(0), Set.of(0)));
    }
}
