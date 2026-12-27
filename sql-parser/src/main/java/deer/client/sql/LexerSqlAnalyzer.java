package deer.client.sql;

import java.util.List;

/**
 * L'analizzatore dei dialetti senza grammatica: trova l'istruzione e la
 * classifica con il lexer scritto a mano, e lascia il contesto al cursore
 * al chiamante ({@link CompletionContext#UNKNOWN}).
 */
final class LexerSqlAnalyzer implements SqlAnalyzer {
    private final SqlScriptSplitter splitter;
    private final SqlFlavor flavor;

    LexerSqlAnalyzer(SqlFlavor flavor) {
        this.splitter = new SqlScriptSplitter(flavor);
        this.flavor = flavor;
    }

    @Override
    public ScriptFacts facts(String script) {
        return new LexerFacts(flavor).collect(script);
    }

    @Override
    public SqlAnalysis analyze(String script, int caret) {
        if (caret < 0 || caret > script.length()) {
            throw new IllegalArgumentException("Cursore fuori dal testo: " + caret);
        }
        SqlStatement statement = splitter.statementAt(script, caret).orElse(new SqlStatement("", caret, caret));
        StatementKind kind = statement.text().isEmpty() ? StatementKind.OTHER : statement.kind();
        return new SqlAnalysis(statement, kind, List.of(), CompletionContext.UNKNOWN, List.of());
    }

    @Override
    public boolean hasGrammar() {
        return false;
    }
}
