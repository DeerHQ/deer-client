package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class CompositeTextTest {
    @Test
    void leggeJsonELetteraliEAppiattisce() {
        Object json = CompositeText.parse("[{\"@tipo\":\"S.T\",\"a\":1,\"b\":{\"c\":null}}]").orElseThrow();
        assertEquals(List.of("a", "b.c"), CompositeText.table((List<?>) json).columns());
        assertEquals("[2] 10:00:00, NULL", CompositeText.summary(CompositeText.parse("{10:00:00,NULL}").orElseThrow()));
        assertEquals("{a=x, y}", CompositeText.summary(CompositeText.parse("{'a': 'x, y'}").orElseThrow()));
    }
}
