package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.features.TableDesigner.ColumnRow;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import org.junit.jupiter.api.Test;

/** La lunghezza proposta non resta attaccata a un tipo che non la prende. */
class TypeSizeTest {

    /** La colonna che «Aggiungi colonna» propone. */
    private static ColumnRow proposed() {
        return new ColumnRow(new ColumnSpec(null, "sede", "VARCHAR", 255, 0, false, "", false, false, ""));
    }

    @Test
    void laLunghezzaPropostaValeSoloPerUnTesto() {
        for (String type : new String[] {"INTEGER", "TIMESTAMP", "DATE", "UUID", "TEXT", "BOOLEAN", "DECIMAL",
            "TIMESTAMP WITH TIME ZONE"}) {
            ColumnRow row = proposed();
            row.type.set(type);
            assertEquals(type, row.toSpec().fullType());
        }
        ColumnRow row = proposed();
        row.type.set("VARBINARY");
        assertEquals("VARBINARY(255)", row.toSpec().fullType());
        row.type.set("INTEGER");
        row.type.set("VARCHAR");
        assertEquals("VARCHAR(255)", row.toSpec().fullType(), "tornando indietro torna la proposta");
    }

    @Test
    void laLunghezzaScrittaRestaDoveIlTipoLaPrende() {
        ColumnRow row = proposed();
        row.length.set("10");
        row.scale.set("2");
        // Un tipo scritto un carattere alla volta passa da nomi che non sono tipi.
        for (String typed : new String[] {"D", "DE", "DEC", "DECIMAL"}) {
            row.type.set(typed);
        }
        assertEquals("DECIMAL(10,2)", row.toSpec().fullType());
        row.type.set("VARCHAR");
        assertEquals("VARCHAR(10)", row.toSpec().fullType());
        row.type.set("INTEGER");
        assertEquals("INTEGER", row.toSpec().fullType());
        row.type.set("TIMESTAMP");
        row.length.set("3");
        assertEquals("TIMESTAMP(3)", row.toSpec().fullType(), "una precisione scritta dopo il tipo resta");
    }

    @Test
    void unaColonnaCheCeTieneLaSuaLunghezzaFincheTieneIlTipo() {
        ColumnRow row = new ColumnRow(new ColumnSpec("prezzo", "prezzo", "numeric", 12, 2, false, "", false, false, ""));
        row.type.set("NUMERIC");
        assertEquals("NUMERIC(12,2)", row.toSpec().fullType());
        row.type.set("bigint");
        assertEquals("bigint", row.toSpec().fullType());
        row.type.set("numeric");
        assertEquals("numeric(12,2)", row.toSpec().fullType());
    }

    /** Nel modello precisione e scala stanno in un campo solo. */
    @Test
    void laScalaNelloStessoCampoSiTogliePerUnTesto() {
        StringProperty type = new SimpleStringProperty("DECIMAL");
        StringProperty length = new SimpleStringProperty("");
        TypeSize.follow(type, TypeSize::of, length, null);
        length.set("10,2");
        type.set("VARCHAR");
        assertEquals("10", length.get());
        type.set("DATE");
        assertEquals("", length.get());
        type.set("DECIMAL");
        assertEquals("10,2", length.get());
    }
}
