package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.app.Settings;
import deer.client.core.JsonFileStore;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SettingsShellTest {
    private static final ObjectMapper MAPPER = JsonFileStore.newMapper();

    @Test
    void unFileDellaVersionePrecedenteRiceveIValoriPredefiniti() throws Exception {
        String old = "{\"theme\":\"dark\",\"language\":\"it\",\"fetchSize\":300,\"pageSize\":100,"
                + "\"campoTolto\":\"x\",\"showSystemObjects\":true,\"width\":1000,"
                + "\"height\":700,\"maximized\":false,\"navigatorDivider\":0.3}";
        Settings s = MAPPER.readValue(old, Settings.class).normalized();
        assertEquals("dark", s.theme());
        assertEquals(300, s.fetchSize());
        assertEquals(List.of(), s.recentFiles());
        assertEquals("", s.scriptsFolder());
        assertEquals(Settings.Editor.defaults(), s.editor());
        assertEquals(Settings.Format.defaults(), s.format());
        assertEquals(Settings.Results.defaults(), s.results());
        assertEquals(Settings.Layout.defaults(), s.layout());
        assertTrue(s.editor().autoCompletion());
    }

    @Test
    void leImpostazioniNuoveSopravvivonoAlFile() throws Exception {
        Settings s = Settings.defaults().withRecentFiles(List.of("/a.sql", "/b.sql")).withScriptsFolder("/s")
                .withEditor(new Settings.Editor("Menlo", 15, "", 12, 60, false))
                .withFormat(new Settings.Format(false, 2, true))
                .withResults(new Settings.Results("dd/MM/yyyy", "dd/MM/yyyy HH:mm", 500))
                .withLayout(new Settings.Layout(false, true, false)).normalized();
        Settings back = MAPPER.readValue(MAPPER.writeValueAsString(s), Settings.class).normalized();
        assertEquals(s, back);
        assertEquals(2, back.format().options().indent());
        assertEquals(false, back.format().options().uppercaseKeywords());
    }

    @Test
    void iValoriFuoriScalaTornanoAiPredefiniti() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            many.add("/f" + i + ".sql");
        }
        Settings s = Settings.defaults().withRecentFiles(many)
                .withEditor(new Settings.Editor(null, 500, null, -1, -5, null))
                .withFormat(new Settings.Format(null, 12, false))
                .withResults(new Settings.Results("nonvalido{", "", 0)).normalized();
        assertEquals(Settings.MAX_RECENT, s.recentFiles().size());
        assertEquals(0, s.editor().fontSize());
        assertEquals(0, s.editor().autoSaveSeconds());
        assertTrue(s.editor().autoCompletion());
        assertEquals(4, s.format().indent());
        assertEquals(Settings.Results.defaults(), s.results());
    }
}
