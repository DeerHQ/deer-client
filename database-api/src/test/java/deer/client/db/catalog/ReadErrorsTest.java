package deer.client.db.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class ReadErrorsTest {
    @Test
    void trovaRigaEColonnaNelleTreForme() {
        assertEquals(List.of(new ReadErrors.At(3, "data")),
                ReadErrors.find("ERROR: invalid input\n  Where: COPY t, line 3, column data: \"x\""));
        assertEquals(List.of(new ReadErrors.At(2, "nome")),
                ReadErrors.find("type mismatch for row 2, column 1 (nome)."));
        assertEquals(List.of(new ReadErrors.At(5, "IMPORTO")),
                ReadErrors.find("KUP-04021: ...\nerror processing column IMPORTO in row 5 for datafile /x"));
    }
}
