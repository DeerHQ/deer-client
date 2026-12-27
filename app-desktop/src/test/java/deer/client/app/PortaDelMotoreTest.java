package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Nuova connessione: la porta segue il motore, se non è stata scritta a mano. */
class PortaDelMotoreTest {
    @Test
    void laPortaPredefinitaSegueIlMotoreEQuellaScrittaAManoResta() {
        assertEquals(3306, ConnectionDialog.followingPort(0, 0, 3306));
        assertEquals(5432, ConnectionDialog.followingPort(3306, 3306, 5432));
        assertEquals(6000, ConnectionDialog.followingPort(6000, 3306, 5432));
    }
}
