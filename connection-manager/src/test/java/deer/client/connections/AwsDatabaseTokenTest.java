package deer.client.connections;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AwsDatabaseTokenTest {
    @Test
    void laFirmaCoincideConLEsempioPubblicato() {
        // L'esempio di indirizzo firmato nella documentazione di Signature Version 4.
        String query = AwsDatabaseToken.signed("s3", "examplebucket.s3.amazonaws.com", "/test.txt", "us-east-1",
                new AwsDatabaseToken.Keys("AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY", ""),
                Instant.parse("2013-05-24T00:00:00Z"), 86400, Map.of(), "UNSIGNED-PAYLOAD");
        assertTrue(query.endsWith(
                "X-Amz-Signature=aeeed9bbccd4d02ee5c0109b86d86835f995330da4c265957d157751f604d404"), query);
    }
}
