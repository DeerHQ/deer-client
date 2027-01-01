package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.CompileError;
import org.junit.jupiter.api.Test;

/** La riga di un errore del catalogo nel testo mostrato. */
class OracleErroriDiCompilazioneTest {
    private static CompileError at(String source, String type, int line) {
        return OracleCompilationDiagnostics.placed(source, type, line, 3, "PLS-00103\n");
    }

    @Test
    void siContaDallaParolaDelTipoAncheDopoUnCommento() {
        String source = "-- create procedure finta\nCREATE OR REPLACE\n  EDITIONABLE PROCEDURE \"X\".\"P\" IS\nBEGIN\n  x;\nEND;\n/\n";
        assertEquals(new CompileError(5, 3, "PLS-00103"), at(source, "PROCEDURE", 3));
    }

    @Test
    void ilCorpoDiUnPackageHaLeSueRighe() {
        String source = "CREATE OR REPLACE PACKAGE p IS\n  PROCEDURE a;\nEND;\n/\n\nCREATE OR REPLACE PACKAGE BODY p IS\n"
                + "  PROCEDURE a IS\n  BEGIN\n    x;\n  END;\nEND;\n/\n";
        assertEquals(2, at(source, "PACKAGE", 2).line());
        assertEquals(9, at(source, "PACKAGE BODY", 4).line());
    }

    @Test
    void unTriggerSiContaDalSuoBlocco() {
        String source = "CREATE OR REPLACE TRIGGER t\nBEFORE INSERT ON c\nFOR EACH ROW\nBEGIN\n  x;\nEND;\n/\n";
        assertEquals(5, at(source, "TRIGGER", 2).line());
    }

    @Test
    void senzaPosizioneRestaIlMessaggio() {
        assertEquals(new CompileError(0, 0, "PLS-00103"), at("CREATE VIEW v AS SELECT 1 FROM x", "VIEW", 0));
        assertEquals(0, at("testo qualunque", "PROCEDURE", 4).line());
    }
}
