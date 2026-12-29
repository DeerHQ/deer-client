// Lexer del dialetto con identificatori [tra quadre] e `tra apici inversi`,
// parametri $nome, numeri esadecimali e gli operatori ==, -> e ->>. Il resto
// viene da CommonSqlLexer. Opera originale di Deer Client.
lexer grammar SqliteLexer;

options { caseInsensitive = true; }

import CommonSqlLexer;

tokens { DIALECT_NONE, SLASH_TERMINATOR }

BRACKET_IDENTIFIER: '[' ~[\]\r\n]* ']';
BACKTICK_IDENTIFIER: '`' ( ~'`' | '``' )* '`'?;
DOLLAR_PARAMETER: '$' [a-z_] [a-z_0-9]*;
DOUBLE_EQ: '==';
JSON_ARROW: '->>' | '->';
HEX_NUMBER: '0x' [0-9a-f] ('_'? [0-9a-f])* -> type(NUMBER);
// Come il numero comune, con le cifre separate da _ come in 1_000_000.
NUMBER
    : DIGITS ('.' DIGITS)? SQLITE_EXPONENT?
    | '.' DIGITS SQLITE_EXPONENT?
    ;
fragment DIGITS: [0-9] ('_'? [0-9])*;
fragment SQLITE_EXPONENT: 'e' [+-]? DIGITS;
