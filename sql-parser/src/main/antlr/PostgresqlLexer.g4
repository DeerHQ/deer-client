// Lexer del dialetto con stringhe $tag$, cast :: e operatori su JSON e
// array. Il resto viene da CommonSqlLexer. Opera originale di Deer Client.
lexer grammar PostgresqlLexer;

options { caseInsensitive = true; }

import CommonSqlLexer;

tokens { DIALECT_NONE, SLASH_TERMINATOR }

@members {
    /** Consuma il corpo di una stringa tra dollari fino al tag di chiusura, o fino alla fine del testo. */
    private void dollarBody() {
        String tag = getText();
        int n = tag.length();
        while (_input.LA(1) != EOF) {
            boolean match = true;
            for (int i = 0; i < n; i++) {
                if (_input.LA(i + 1) != tag.charAt(i)) {
                    match = false;
                    break;
                }
            }
            if (match) {
                for (int i = 0; i < n; i++) {
                    _input.consume();
                }
                return;
            }
            _input.consume();
        }
    }
}

DOLLAR_STRING: '$' ([a-z_\u0080-￾] [a-z_0-9\u0080-￾]*)? '$' { dollarBody(); };
DOUBLE_COLON: '::';
DIALECT_OPERATOR
    : '->>' | '->' | '#>>' | '#>' | '@>' | '<@' | '?|' | '?&' | '&&' | '~*' | '!~*' | '!~' | '@@' | '<->' | '-|-'
    ;
