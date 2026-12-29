package deer.client.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Secret;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Le parti dell'assistente che non parlano con un provider. */
class AiHelpersTest {

    @Test
    void ilLettoreSseConsegnaGliEventiAllaRigaVuota() {
        List<String> got = new ArrayList<>();
        SseParser p = new SseParser((e, d) -> got.add(e + "|" + d));
        for (String l : List.of(": commento", "event: a", "data: uno", "data: due", "", "data: {\"x\":1}\r", "",
                "id: 3", "data: senza-fine")) {
            p.line(l);
        }
        p.end();
        assertEquals(List.of("a|uno\ndue", "|{\"x\":1}", "|senza-fine"), got);
    }

    @Test
    void iBlocchiSqlSiSeparanoDalTesto() {
        String reply = "Ecco la query:\n```sql\nSELECT *\n  FROM t;\n```\nE poi:\n```\nselect 2\n```\n```python\nx\n```"
                + "\nFine\n```sql\nselect 3";
        List<MarkdownBlocks.Block> blocks = MarkdownBlocks.parse(reply);
        assertEquals(7, blocks.size());
        assertFalse(blocks.get(0).code());
        assertEquals("SELECT *\n  FROM t;", blocks.get(1).text());
        assertTrue(blocks.get(1).sql());
        assertTrue(blocks.get(3).sql(), "un blocco senza lingua che comincia con select è SQL");
        assertFalse(blocks.get(4).sql());
        assertFalse(blocks.get(6).closed());
        assertEquals(List.of("SELECT *\n  FROM t;", "select 2", "select 3"), MarkdownBlocks.sqlBlocks(reply));
    }

    @Test
    void laRichiestaAiSiTrovaSullaRigaOSopra() {
        String text = "select 1;\n\n-- @ai clienti di Milano\n  \n";
        int caret = text.indexOf("Milano");
        InlineRequest r = InlineRequest.find(text, caret).orElseThrow();
        assertEquals("clienti di Milano", r.request());
        assertEquals(text.indexOf("-- @ai"), r.lineStart());
        assertEquals(text.indexOf("\n", caret) + 1, r.insertAt());

        String below = "-- @ai: totale ordini\nselect";
        assertEquals("totale ordini", InlineRequest.find(below, below.length()).orElseThrow().request());
        assertTrue(InlineRequest.find("select 1\n\nselect 2", 15).isEmpty());
        assertTrue(InlineRequest.find("-- @ai   ", 3).isEmpty(), "una richiesta vuota non vale");
        assertTrue(InlineRequest.find("-- @airone", 3).isEmpty());
        String end = "-- @ai conta";
        InlineRequest atEnd = InlineRequest.find(end, end.length()).orElseThrow();
        assertEquals(end.length(), atEnd.insertAt());
        assertEquals("\nselect 1\n", atEnd.insertion(" select 1 ", true));
    }

    @Test
    void iPromptSalvatiRiempionoLeVariabili() {
        PromptTemplate t = new PromptTemplate(" Ottimizza ", "In {dialect}: {selection} su {table} e {altro}");
        assertEquals("Ottimizza", t.name());
        assertEquals(List.of("dialect", "selection", "table"), t.variables());
        assertEquals("In SQLite: select $1 su  e {altro}", t.expand(Map.of("dialect", "SQLite",
                "selection", "select $1")));
    }

    @Test
    void ilConfrontoMostraRigheTolteEAggiunte() {
        List<LineDiff.Line> d = LineDiff.diff("select a\nfrom t\nwhere x = 1", "select a\nfrom t2\nwhere x = 1");
        assertEquals(List.of("  select a", "- from t", "+ from t2", "  where x = 1"),
                d.stream().map(LineDiff.Line::toString).toList());
        assertTrue(LineDiff.same("a\nb\n", "a\nb"));
        assertEquals(List.of("+ x"), LineDiff.diff("", "x").stream().map(LineDiff.Line::toString).toList());
    }

    @Test
    void ilModelloRestaLegatoAllaSingolaRispostaAncheRiaprendoLaConversazione() throws Exception {
        ChatConversation c = ChatConversation.fromJson("""
                {"format":1,"messages":[{"role":"ASSISTANT","parts":[{"type":"text","text":"Prima"}]}]}
                """);
        c.add(ChatMessage.user("Una query"));
        c.add(ChatMessage.assistant("Prima proposta").withSource("modello-A"));
        c.add(ChatMessage.user("Un'altra"));
        var call = new ChatPart.ToolCall("p1", AgentTools.PROPOSE_QUERY, "{}");
        c.add(new ChatReply("", List.of(call), "").message().withSource("modello-B"));

        ChatConversation back = ChatConversation.fromJson(c.copy().toJson());
        assertEquals(List.of("", "", "modello-A", "", "modello-B"),
                back.messages().stream().map(ChatMessage::source).toList());
        assertEquals(List.of(call), back.pendingToolCalls());
        ChatRequest request = back.request(new PromptBuilder("Italian"), "SQLite", true);
        assertTrue(request.messages().stream().allMatch(m -> m.source().isEmpty()));
        assertFalse(request.preview().contains("modello-"));
    }

    @Test
    void laConversazioneSiSalvaSenzaImmaginiESiRilegge() throws Exception {
        ChatConversation c = new ChatConversation();
        c.addContext(new ContextItem(ContextItem.Kind.FILE, "note.txt", "ciao"));
        c.addContext(ContextItem.table("X", PromptBuilderTest.CLIENTI));
        c.addContext(new ContextItem(ContextItem.Kind.FILE, "note.txt", "ciao 2"));
        assertEquals(2, c.context().size(), "lo stesso file si sostituisce");
        c.add(new ChatMessage(ChatMessage.Role.USER, List.of(new ChatPart.Text("guarda"),
                new ChatPart.Image("image/png", "QUJD", "schermo.png"))));
        c.add(new ChatMessage(ChatMessage.Role.ASSISTANT, List.of(new ChatPart.Text("vedo"),
                new ChatPart.ToolCall("t1", AgentTools.DESCRIBE_TABLE, "{\"table\":\"clienti\"}"))));
        assertEquals(1, c.pendingToolCalls().size());
        c.closePendingTools("rifiutato");
        assertTrue(c.pendingToolCalls().isEmpty());
        String json = c.toJson();
        assertFalse(json.contains("QUJD"), "le immagini non si salvano");
        ChatConversation back = ChatConversation.fromJson(json);
        assertEquals(3, back.messages().size());
        assertEquals("ciao 2", back.context().stream().filter(i -> i.kind() == ContextItem.Kind.FILE)
                .findFirst().orElseThrow().text());
        assertEquals("t1", back.messages().get(1).toolCalls().getFirst().id());
        ChatPart.ToolResult r = (ChatPart.ToolResult) back.messages().get(2).parts().getFirst();
        assertTrue(r.error());

        ChatRequest req = back.request(new PromptBuilder("Italian"), "DialettoX", true);
        assertTrue(req.system().contains("DialettoX"));
        assertTrue(req.system().contains("TABLE vendite.clienti"));
        assertTrue(req.system().contains("File note.txt"));
        assertEquals(3, req.tools().size());
        assertTrue(req.preview().contains("[tools]"));
        assertTrue(back.request(new PromptBuilder("Italian"), "X", false).tools().isEmpty());
    }

    @Test
    void unFileDaUnMegabytePartePerIntero() {
        String text = "123456789\n".repeat((1 << 20) / 10 - 2) + "ultima-riga";
        ContextItem file = new ContextItem(ContextItem.Kind.FILE, "prova.txt", text);
        assertEquals(text, file.text());
        assertTrue(ContextItem.render(List.of(file)).endsWith("\nultima-riga\n```"));
    }

    @Test
    void unFileTroppoLungoSiTronca() {
        ContextItem big = new ContextItem(ContextItem.Kind.FILE, "f", "x".repeat(ContextItem.MAX_FILE_CHARS + 10));
        assertTrue(big.text().length() < ContextItem.MAX_FILE_CHARS + 30);
        assertTrue(big.text().endsWith("truncated]"));
    }

    @Test
    void iPresetDannoIndirizzoChiaveEFunzioni() {
        AiConfig ollama = AiConfig.of(ProviderPreset.OLLAMA, "llama", "");
        assertEquals("http://localhost:11434/v1", ollama.baseUrl());
        assertFalse(ollama.requiresKey());
        assertFalse(ollama.supportsTools());
        AiConfig azure = AiConfig.of(ProviderPreset.AZURE_OPENAI, "gpt", "https://x.openai.azure.com/openai/deployments/d");
        assertEquals(ProviderPreset.DEFAULT_AZURE_API_VERSION, azure.apiVersion());
        assertTrue(azure.requiresKey());
        AiConfig old = new AiConfig(AiProviderKind.OPENAI_COMPATIBLE, "m", "");
        assertEquals(ProviderPreset.CUSTOM, old.normalized().presetOrDefault());
        assertEquals("deer-client-ai:openai-compatible", AiConfig.credentialKey(AiProviderKind.OPENAI_COMPATIBLE));
        assertEquals("deer-client-ai:anthropic", AiConfig.credentialKey(ProviderPreset.ANTHROPIC));
        assertEquals(ProviderPreset.LM_STUDIO, ProviderPreset.byId("LMSTUDIO").orElseThrow());
        AiConfig noVision = new AiConfig(AiProviderKind.ANTHROPIC, "m", "", "anthropic", "", false, null);
        assertFalse(noVision.supportsVision());
        assertTrue(noVision.supportsTools());
        assertTrue(ProviderPreset.byId("copilot").isEmpty(), "GitHub Copilot non c'è");
    }

    @Test
    void lAmbienteDaProviderEChiaveSoloSeServono() {
        AiEnvironment env = new AiEnvironment(Map.of("DEER_AI_PROVIDER", "groq", "DEER_AI_MODEL", "llama-x",
                "GROQ_API_KEY", "k-finta"));
        AiConfig c = env.resolve(AiConfig.none());
        assertEquals(AiProviderKind.OPENAI_COMPATIBLE, c.provider());
        assertEquals("https://api.groq.com/openai/v1", c.baseUrl());
        assertEquals("llama-x", c.model());
        assertTrue(env.fromEnvironment(AiConfig.none()));
        try (Secret k = env.key(ProviderPreset.GROQ).orElseThrow()) {
            assertEquals("k-finta", k.reveal());
        }
        assertEquals("GROQ_API_KEY", env.keyVariable(ProviderPreset.GROQ).orElseThrow());
        assertTrue(env.key(ProviderPreset.OPENAI).isEmpty());
        AiConfig saved = AiConfig.of(ProviderPreset.ANTHROPIC, "", "");
        assertEquals(AiProviderKind.ANTHROPIC, env.resolve(saved).provider(), "le preferenze vincono");
        assertFalse(env.fromEnvironment(saved));
        AiEnvironment generic = new AiEnvironment(Map.of("DEER_AI_API_KEY", "g"));
        assertEquals("DEER_AI_API_KEY", generic.keyVariable(ProviderPreset.MISTRAL).orElseThrow());
        assertTrue(generic.resolve(null).provider() == null);
    }

    @Test
    void iNuoviPromptNominanoDialettoErroreELingua() {
        PromptBuilder b = new PromptBuilder("Italian");
        SchemaContext ctx = new SchemaContext("DialettoX", List.of(PromptBuilderTest.CLIENTI), Map.of(), false);
        AiPrompt fix = b.fixError(ctx, "selec * from clienti", "syntax error near selec");
        assertTrue(fix.system().contains("DialettoX"));
        assertTrue(fix.user().contains("syntax error near selec"));
        assertTrue(fix.user().contains("TABLE vendite.clienti"));
        AiPrompt describe = b.describeObject("DialettoX", "VIEW", "s.v", "create view v as select 1", "usata da s.w");
        assertTrue(describe.user().contains("References:\nusata da s.w"));
        assertTrue(describe.system().contains("Italian"));
        AiPrompt inline = b.inline("DialettoX", "", "conta i clienti");
        assertTrue(inline.user().startsWith("SQL dialect: DialettoX"));
        assertTrue(inline.user().endsWith("conta i clienti"));
    }
}
