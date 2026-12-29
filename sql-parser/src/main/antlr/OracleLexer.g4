// Lexer del dialetto con stringhe q'[...]', assegnamento :=, intervalli ..
// e la riga con il solo / che chiude un blocco. Il resto viene da
// CommonSqlLexer. Opera originale di Deer Client.
lexer grammar OracleLexer;

options { caseInsensitive = true; }

import CommonSqlLexer;

tokens { DIALECT_NONE }

@members {
    private char at(int index) {
        return _input.getText(org.antlr.v4.runtime.misc.Interval.of(index, index)).charAt(0);
    }

    /** Vero se il / appena letto è da solo sulla sua riga, a parte gli spazi. */
    private boolean slashAlone() {
        int start = _tokenStartCharIndex;
        for (int i = start - 1; i >= 0; i--) {
            char c = at(i);
            if (c == '\n') {
                break;
            }
            if (c != ' ' && c != '\t' && c != '\r') {
                return false;
            }
        }
        for (int i = start + 1; i < _input.size(); i++) {
            char c = at(i);
            if (c == '\n') {
                break;
            }
            if (c != ' ' && c != '\t' && c != '\r') {
                return false;
            }
        }
        return true;
    }

    /** Consuma il corpo di una stringa q'x...x' fino alla chiusura, o fino alla fine del testo. */
    private void qBody() {
        String text = getText();
        char open = text.charAt(text.length() - 1);
        char close = switch (open) {
            case '[' -> ']';
            case '(' -> ')';
            case '{' -> '}';
            case '<' -> '>';
            default -> open;
        };
        while (_input.LA(1) != EOF) {
            if (_input.LA(1) == close && _input.LA(2) == '\'') {
                _input.consume();
                _input.consume();
                return;
            }
            _input.consume();
        }
    }
}

SLASH_TERMINATOR: '/' { slashAlone() }?;
Q_STRING: 'n'? 'q\'' ~[ \t\r\n] { qBody(); };
ASSIGN: ':=';
INTERVAL: 'interval';
DOUBLE_DOT: '..';
