package deer.client.app.navigator;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.PluginRegistry;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Quali figli prova «Mostra nell'albero» a ogni passo. */
class MostraNellAlberoTest {
    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, "PUBLIC", null, null, "", false);
    }

    private static List<String> last(MetaNode wanted, MetaNode... children) {
        var steps = NavigatorPane.revealPath(PluginRegistry.load().byId("h2").orElseThrow(), wanted);
        return steps.getLast().among(List.of(children), Function.identity()).stream().map(MetaNode::name).toList();
    }

    @Test
    void ilNomeIdenticoVinceSulleMaiuscoleDiverse() {
        assertEquals(List.of("merci"), last(table("merci"), table("MERCI"), table("merci")));
        assertEquals(List.of("MERCI"), last(table("MERCI"), table("MERCI"), table("merci")));
    }

    @Test
    void senzaIlNomeIdenticoValgonoLeMaiuscoleDiverse() {
        assertEquals(List.of("MERCI"), last(table("merci"), table("CLIENTI"), table("MERCI")));
    }

    @Test
    void unaColonnaSiCercaNelleTabelleEPoiNelleViste() {
        MetaNode column = new MetaNode(MetaKind.COLUMN, "codice", null, null, "elenco", null, "", true);
        var folders = Stream.of(MetaKind.TABLE, MetaKind.VIEW, MetaKind.PROCEDURE)
                .map(k -> MetaNode.folder(k, k.name(), null, null, null)).toList();
        var first = NavigatorPane.revealPath(PluginRegistry.load().byId("sqlite").orElseThrow(), column).getFirst();
        assertEquals(folders.subList(0, 2), first.among(folders, Function.identity()));
    }
}
