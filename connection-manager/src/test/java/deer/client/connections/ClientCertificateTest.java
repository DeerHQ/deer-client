package deer.client.connections;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ClientCertificateTest {

    @Test
    void senza_chiave_o_certificato_si_rifiuta() {
        assertThrows(IllegalArgumentException.class, () -> ClientCertificate.fromPem("niente"));
    }
}
