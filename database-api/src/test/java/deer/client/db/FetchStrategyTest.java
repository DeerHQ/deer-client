package deer.client.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.FetchStrategy.ServerCursors;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** La strategia di lettura predefinita, quella di un driver di cui non si sa niente. */
class FetchStrategyTest {
    private final FetchStrategy strategy = FetchStrategy.DEFAULT;

    @Test
    void ilPrimoViaggioPortaUnaPaginaPiuLaRigaCheDiceSeCeNeSonoAltre() {
        assertEquals(201, strategy.initialFetchSize(200));
        assertEquals(2, strategy.initialFetchSize(1));
        assertEquals(2, strategy.initialFetchSize(0), "una pagina ha almeno una riga");
    }

    @Test
    void iViaggiSuccessiviRaddoppianoFinoAlTetto() {
        int max = strategy.maxFetchSize(200, 500);
        assertEquals(2000, max, "dieci pagine");
        int size = strategy.initialFetchSize(200);
        int[] expected = {402, 804, 1608, 2000, 2000};
        for (int e : expected) {
            size = strategy.nextFetchSize(200, size, max);
            assertEquals(e, size);
        }
    }

    @Test
    void ilTettoSegueLeRighePerViaggioDellUtenteSenzaSuperareIlLimite() {
        assertEquals(5000, strategy.maxFetchSize(200, 5000), "la scelta dell'utente, se è più di dieci pagine");
        assertEquals(FetchStrategy.DEFAULT_MAX_FETCH_SIZE, strategy.maxFetchSize(200, 1_000_000));
        assertEquals(FetchStrategy.DEFAULT_MAX_FETCH_SIZE, strategy.maxFetchSize(5000, 500));
        assertEquals(50_001, strategy.maxFetchSize(50_000, 500), "mai meno di una pagina e una riga");
        assertEquals(Integer.MAX_VALUE, strategy.nextFetchSize(Integer.MAX_VALUE, Integer.MAX_VALUE,
                Integer.MAX_VALUE), "nessun overflow");
    }

    /** Le righe dei primi cinque viaggi dopo il primo, con pagine da 200 e le preferenze predefinite. */
    private List<Integer> trips(int columns) {
        int max = strategy.maxFetchSize(200, 500, columns);
        int size = strategy.initialFetchSize(200);
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            size = strategy.nextFetchSize(200, size, max);
            out.add(size);
        }
        return out;
    }

    @Test
    void conRigheStretteIViaggiSonoQuelliDiPrima() {
        for (int columns : new int[] {0, 1, 5, 20, 50}) {
            assertEquals(List.of(402, 804, 1608, 2000, 2000), trips(columns), columns + " colonne");
        }
    }

    @Test
    void conRigheLargheIlViaggioSiFermaAlleCelleDelTetto() {
        assertEquals(List.of(402, 804, 1000, 1000, 1000), trips(100));
        assertEquals(List.of(402, 500, 500, 500, 500), trips(200));
    }

    @Test
    void ilTettoDelleCelleNonScendeSottoUnaPaginaPiuUnaRiga() {
        assertEquals(List.of(201, 201, 201, 201, 201), trips(500));
        assertEquals(201, strategy.maxFetchSize(200, 500, Integer.MAX_VALUE));
        assertEquals(50_001, strategy.maxFetchSize(50_000, 500, 500));
    }

    @Test
    void ilTettoDelleCelleValeAncheSeLUtenteVuolePiuRighePerViaggio() {
        assertEquals(5000, strategy.maxFetchSize(200, 5000, 20));
        assertEquals(1000, strategy.maxFetchSize(200, 5000, 100));
    }

    @Test
    void unPluginCheRidefinisceSoloIlTettoInRigheRestaValido() {
        FetchStrategy small = new FetchStrategy() {
            @Override
            public int maxFetchSize(int pageSize, int preferred) {
                return 25;
            }
        };
        assertEquals(25, small.maxFetchSize(200, 500, 5));
        assertEquals(25, small.maxFetchSize(200, 500, 500), "le colonne non alzano il tetto del plugin");
    }

    @Test
    void unValoreSpecialeDelDriverNonCambiaConLeColonne() {
        int max = strategy.maxFetchSize(200, 500, 500);
        assertEquals(Integer.MIN_VALUE, strategy.nextFetchSize(200, Integer.MIN_VALUE, max));
        assertEquals(0, strategy.nextFetchSize(200, 0, max));
    }

    @Test
    void unValoreSpecialeDelDriverNonCresce() {
        assertEquals(Integer.MIN_VALUE, strategy.nextFetchSize(200, Integer.MIN_VALUE, 2000));
        assertEquals(0, strategy.nextFetchSize(200, 0, 2000), "0 vuol dire: decida il driver");
    }

    @Test
    void laLetturaInteraUsaLeRighePerViaggioDellUtente() {
        assertEquals(500, strategy.streamFetchSize(500));
    }

    @Test
    void laStrategiaPredefinitaNonAggiungeProprietaENonContaSuiCursori() {
        assertTrue(strategy.driverProperties().isEmpty());
        assertEquals(ServerCursors.UNKNOWN, strategy.serverCursors());
        assertFalse(strategy.serverCursors().active(true));
        assertFalse(strategy.serverCursors().active(false));
    }

    @Test
    void iCursoriLegatiAllAutoCommitValgonoSoloConLAutoCommitSpento() {
        assertFalse(ServerCursors.WITHOUT_AUTOCOMMIT.active(true));
        assertTrue(ServerCursors.WITHOUT_AUTOCOMMIT.active(false));
        assertTrue(ServerCursors.ALWAYS.active(true));
        assertTrue(ServerCursors.ALWAYS.active(false));
        assertFalse(ServerCursors.NEVER.active(false));
    }
}
