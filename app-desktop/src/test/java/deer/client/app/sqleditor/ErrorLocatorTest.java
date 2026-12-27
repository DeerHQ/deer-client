package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ErrorLocatorTest {
    private static final String SQL = "select *\nform clienti";

    @Test
    void laPosizioneDiPostgresqlContaDaUno() {
        var at = ErrorLocator.locate("ERROR: syntax error at or near \"form\"\n  Position: 10", SQL).orElseThrow();
        assertEquals(9, at.offset());
        assertEquals(4, at.length());
    }

    @Test
    void laPosizioneValeAncheInItaliano() {
        assertEquals(9, ErrorLocator.locate("ERRORE: errore di sintassi\n  Posizione: 10", SQL).orElseThrow().offset());
    }

    @Test
    void rigaEColonna() {
        assertEquals(9, ErrorLocator.locate("error at line 2, column 1", SQL).orElseThrow().offset());
        assertEquals(9, ErrorLocator.locate("line 2:0 mismatched input 'form'", SQL).orElseThrow().offset());
    }

    @Test
    void ilSegnoDiH2() {
        String msg = "Syntax error in SQL statement \"select *\nform[*] clienti\"; expected \"FROM\"; SQL statement:";
        var at = ErrorLocator.locate(msg, SQL).orElseThrow();
        assertEquals(13, at.offset());
    }

    @Test
    void laFrecciaSottoLaRiga() {
        String msg = "Parser Error: syntax error at or near \"form\"\nLINE 2: form clienti\n        ^";
        assertEquals(9, ErrorLocator.locate(msg, SQL).orElseThrow().offset());
    }

    @Test
    void laParolaIndicataDaNear() {
        var at = ErrorLocator.locate("[SQLITE_ERROR] SQL error or missing database (near \"form\": syntax error)", SQL)
                .orElseThrow();
        assertEquals(9, at.offset());
        assertEquals(4, at.length());
    }

    @Test
    void senzaIndicazioniNonTrovaNulla() {
        assertTrue(ErrorLocator.locate("ORA-00942: table or view does not exist", SQL).isEmpty());
        assertTrue(ErrorLocator.locate("Position: 999", SQL).isEmpty());
    }
}
