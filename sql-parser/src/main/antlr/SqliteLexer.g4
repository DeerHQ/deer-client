// Lexer del dialetto con identificatori [tra quadre] e `tra apici inversi`,
// parametri $nome e l'operatore ==. Il resto viene da CommonSqlLexer.
// Opera originale di Deer Client.
lexer grammar SqliteLexer;

options { caseInsensitive = true; }

import CommonSqlLexer;

tokens { DIALECT_NONE, SLASH_TERMINATOR }

BRACKET_IDENTIFIER: '[' ~[\]\r\n]* ']';
BACKTICK_IDENTIFIER: '`' ( ~'`' | '``' )* '`'?;
DOLLAR_PARAMETER: '$' [a-z_] [a-z_0-9]*;
DOUBLE_EQ: '==';
