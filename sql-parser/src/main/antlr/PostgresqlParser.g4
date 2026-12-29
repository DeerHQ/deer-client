// Parser del dialetto: cast ::, stringhe $tag$, RETURNING, ON CONFLICT,
// ILIKE e SIMILAR TO, array, WITH ORDINALITY e blocchi DO. Il resto viene da CommonSqlParser.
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
    // Il ? di jsonb: per il lexer è un parametro, e tra due espressioni un parametro non sta.
    | {_input.LT(1).getText().equals("?")}? PARAMETER
    ;

dialectLike
    : ILIKE
    | SIMILAR TO
    ;

dialectPrimary
    : ARRAY LBRACKET (expr (COMMA expr)*)? RBRACKET
    | ARRAY LPAREN query RPAREN
    ;

dialectFunctionArg
    : qualifiedName DOT STAR
    ;

dialectLiteral
    : DOLLAR_STRING
    ;

dialectIdentifier
    : ORDINALITY
    ;

tableFunction
    : LATERAL? functionCall (WITH ORDINALITY)? tableAlias?
    ;

insertConflict
    : onConflictClause
    ;

returningClause
    : RETURNING selectList
    ;
