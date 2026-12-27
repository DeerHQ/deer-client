package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.SchemaDocumentation.Model;
import deer.client.app.features.SchemaDocumentation.SourceObject;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.TableInfo;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** I collegamenti della documentazione portano alla tabella giusta. */
class SchemaDocLinkTest {
    private static final Pattern HREF = Pattern.compile("href=\"([^\"]+)\"");
    private static final Pattern ID = Pattern.compile(" id=\"([^\"]+)\"");

    /** Lo schema «vendite». */
    private static Model vendite() {
        return model(List.of(table("vendite", "utenti", "cognome"), table("vendite", "Utenti", "reparto"),
                table("vendite", "ordine", "cliente", key("cliente", "vendite", "utenti")),
                table("vendite", "contratti", "firmatario", key("firmatario", "vendite", "Utenti")),
                table("vendite", "esterni", "titolare", key("titolare", "public", "utenti")),
                table("vendite", "consegne", "sede", key("sede", "public", "sedi"))));
    }

    private static Model model(List<TableInfo> tables) {
        return new Model("vendite", "", tables, List.of(new SourceObject(MetaKind.VIEW, "v", "SELECT 1"),
                new SourceObject(MetaKind.VIEW, "V", "SELECT 2")), List.of(), "<svg/>");
    }

    private static TableInfo table(String schema, String name, String column, ForeignKeyDef... keys) {
        ColumnDef c = Fixtures.varchar(column, 20, true, 1);
        return new TableInfo(Fixtures.table(schema, name), List.of(c), List.of(), List.of(keys), List.of(), "");
    }

    private static ForeignKeyDef key(String column, String schema, String table) {
        return new ForeignKeyDef("", List.of(column), schema, table, List.of("id"), null, null);
    }

    @Test
    void nelSitoOgniCollegamentoPortaAllaSuaPagina() {
        Map<String, String> site = SchemaDocumentation.site(vendite());
        Set<String> onDisk = new HashSet<>();
        site.keySet().forEach(f -> assertTrue(onDisk.add(f.toLowerCase(Locale.ROOT)), f));
        assertEquals(6, site.keySet().stream().filter(f -> f.startsWith("tabelle/")).count());
        site.forEach((file, text) -> {
            if (file.endsWith(".html")) {
                for (String href : all(HREF, text)) {
                    if (href.startsWith("#")) {
                        assertEquals(1, all(ID, text).stream().filter(href.substring(1)::equals).count(), href);
                    } else {
                        String to = Path.of(file).resolveSibling(href).normalize().toString().replace('\\', '/');
                        assertTrue(site.containsKey(to), file + " → " + href);
                    }
                }
            }
        });
        String index = site.get("index.html");
        assertTrue(site.get("tabelle/" + linkOf(index, "utenti")).contains("<code>cognome</code>"));
        assertTrue(site.get("tabelle/" + linkOf(index, "Utenti")).contains("<code>reparto</code>"));
        assertTrue(site.get("tabelle/" + linkOf(site.get("tabelle/ordine.html"), "utenti")).contains("cognome"));
        assertTrue(site.get("tabelle/" + linkOf(site.get("tabelle/contratti.html"), "Utenti")).contains("reparto"));
        assertTrue(site.get("tabelle/esterni.html").contains("<code>titolare</code> → public.utenti ("));
        assertTrue(site.get("tabelle/consegne.html").contains("<code>sede</code> → public.sedi ("));
        String utenti = site.get("tabelle/" + linkOf(index, "utenti"));
        assertTrue(utenti.contains(">ordine</a>"));
        assertFalse(utenti.contains("contratti") || utenti.contains("esterni"), utenti);
    }

    @Test
    void nelFileUnicoOgniAncoraEsisteUnaVolta() {
        String html = SchemaDocumentation.html(vendite());
        List<String> ids = all(ID, html);
        assertEquals(new HashSet<>(ids).size(), ids.size(), ids.toString());
        for (String href : all(HREF, html)) {
            assertTrue(ids.contains(href.substring(1)), href);
        }
    }

    @Test
    void nelMarkdownOgniTabellaHaSoloLeSueChiavi() {
        String[] parts = SchemaDocumentation.markdown(vendite(), null).split("### ");
        for (String part : parts) {
            if (part.startsWith("utenti")) {
                assertTrue(part.contains("- ordine (") && !part.contains("contratti") && !part.contains("esterni"));
            } else if (part.startsWith("Utenti")) {
                assertTrue(part.contains("- contratti (") && !part.contains("ordine") && !part.contains("esterni"));
            } else if (part.startsWith("esterni")) {
                assertTrue(part.contains("→ public.utenti ("), part);
            }
        }
    }

    @Test
    void senzaSchemaLeMaiuscoleDellaChiavePossonoEssereAltre() {
        String html = SchemaDocumentation.html(model(List.of(table(null, "Clienti", "nome"),
                table(null, "ordini", "cliente", key("cliente", null, "clienti")))));
        assertTrue(html.contains("<code>cliente</code> → <a href=\"#t-clienti\">Clienti</a>"), html);
    }

    @Test
    void unNomeFinitoInDueNonPrendeIlPostoDiUnAltro() {
        List<String> names = SchemaDocumentation.uniqueNames(List.of("A", "a", "a-2"));
        assertEquals(3, new HashSet<>(names).size(), names.toString());
    }

    private static String linkOf(String html, String table) {
        Matcher m = Pattern.compile("href=\"(?:tabelle/)?([^\"]+)\">" + table + "</a>").matcher(html);
        assertTrue(m.find(), table);
        return m.group(1);
    }

    private static List<String> all(Pattern p, String text) {
        List<String> out = new ArrayList<>();
        Matcher m = p.matcher(text);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }
}
