package deer.client.engine.load;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class LoadParametersTest {
    @Test
    void iValoriDelCsvDiventanoLetterali() {
        var parameters = LoadParameters.fromCsv("Id,nome\n7,O'Brien\n", t -> "'" + t.replace("'", "''") + "'");
        assertEquals("a = 7 AND b = 'O''Brien'", parameters.fill("a = ${id} AND b = ${NOME}", 3));
    }
}
