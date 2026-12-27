// Parser del dialetto: cast ::, stringhe $tag$, RETURNING, ON CONFLICT,
// ILIKE e SIMILAR TO, array e blocchi DO. Il resto viene da CommonSqlParser.
// Opera originale di Deer Client.
parser grammar PostgresqlParser;

options { tokenVocab = PostgresqlLexer; }

import CommonSqlParser;

dialectStatement
    : DO (LANGUAGE identifier)? (DOLLAR_STRING | STRING) (LANGUAGE identifier)?
    ;

dialectPostfix
    : DOUBLE_COLON dataType
    | LBRACKET expr (COLON expr)? RBRACKET
    ;

dialectOperator
    : DIALECT_OPERATOR
    | TILDE
    ;

dialectLike
    : ILIKE
    | SIMILAR TO
    ;

dialectPrimary
    : ARRAY LBRACKET (expr (COMMA expr)*)? RBRACKET
    | ARRAY LPAREN query RPAREN
    ;

dialectLiteral
    : DOLLAR_STRING
    ;

insertConflict
    : onConflictClause
    ;

returningClause
    : RETURNING selectList
    ;
