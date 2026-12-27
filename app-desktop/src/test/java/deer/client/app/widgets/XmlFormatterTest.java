package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class XmlFormatterTest {
    @Test
    void indentaGliElementi() {
        String out = XmlFormatter.format("<a><b x=\"1\">testo</b>  <c/></a>", 2);
        assertEquals("<a>\n  <b x=\"1\">testo</b>\n  <c/>\n</a>", out);
    }

    @Test
    void tieneLaDichiarazioneSoloSeCera() {
        String out = XmlFormatter.format("<?xml version=\"1.0\" encoding=\"UTF-8\"?><a><b/></a>", 2);
        assertTrue(out.startsWith("<?xml"), out);
        assertTrue(out.contains("\n<a>"), out);
        assertFalse(XmlFormatter.format("<a/>", 2).startsWith("<?xml"));
    }

    @Test
    void rifiutaLXmlMalformato() {
        assertThrows(IllegalArgumentException.class, () -> XmlFormatter.format("<a><b></a>", 2));
        assertFalse(XmlFormatter.isWellFormed("non xml"));
    }

    @Test
    void nonRisolveEntitaEsterneNeDtd() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE a [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><a>&e;</a>";
        assertThrows(IllegalArgumentException.class, () -> XmlFormatter.format(xxe, 2));
        assertFalse(XmlFormatter.isWellFormed("<!DOCTYPE a><a/>"));
    }
}
