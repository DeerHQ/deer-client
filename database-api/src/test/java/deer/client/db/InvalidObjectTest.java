package deer.client.db;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class InvalidObjectTest {
    @Test
    void primaCioCheGliAltriUsano() {
        var ordered = InvalidObject.inDependencyOrder(List.of(oggetto("C", "S.B"), oggetto("B", "S.A"),
                oggetto("A")));
        assertEquals(List.of("A", "B", "C"), ordered.stream().map(o -> o.node().name()).toList());
    }

    private static InvalidObject oggetto(String nome, String... usa) {
        return new InvalidObject(new MetaNode(MetaKind.VIEW, nome, null, "S", null, null, "", true), List.of(usa));
    }
}
