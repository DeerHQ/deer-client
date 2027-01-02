package deer.client.app.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class NetworkEntriesTest {
    @Test
    void cambiaUnaVoceSolaEElencaLeInclusioni() {
        String text = "# nota\nA =\n  (DESCRIPTION=(ADDRESS=(HOST=h)(PORT=1521)))\nIFILE=/x/altro.ora\nB=(HOST=k)\n";
        var entries = NetworkEntries.of(text);
        assertEquals(List.of("A", "IFILE", "B"), entries.stream().map(NetworkEntries.Entry::name).toList());
        assertEquals(List.of("/x/altro.ora"), NetworkEntries.includes(text));
        var a = entries.getFirst();
        assertEquals(java.util.Optional.of("z"), NetworkEntries.value(
                NetworkEntries.with(text.substring(a.start(), a.end()), "HOST", "z"), "HOST"));
        assertEquals("@@ 2 @@\n- b\n+ c\n", LineDiff.of("a\nb\nd", "a\nc\nd"));
    }
}
