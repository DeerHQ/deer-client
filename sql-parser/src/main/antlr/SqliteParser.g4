// Parser del dialetto: UPSERT (ON CONFLICT), INSERT OR REPLACE e REPLACE
// INTO, PRAGMA, trigger con BEGIN ... END, GLOB e REGEXP. Il resto viene da
// CommonSqlParser. Opera originale di Deer Client.
parser grammar SqliteParser;

options { tokenVocab = SqliteLexer; }

import CommonSqlParser;

dialectStatement
    : PRAGMA qualifiedName (EQ pragmaValue | LPAREN pragmaValue RPAREN)?
    | VACUUM anyToken*
    ;

pragmaValue
    : (PLUS | MINUS_SIGN)? ~(SEMI | RPAREN | SLASH_TERMINATOR | PLUS | MINUS_SIGN)
    ;

insertStatement
    : withClause? (INSERT orConflict? | REPLACE) INTO tableName tableAlias? insertColumns? insertSource
      insertConflict? returningClause?
    ;

orConflict
    : OR (ROLLBACK | ABORT | REPLACE | FAIL | IGNORE)
    ;

insertConflict
    : onConflictClause+
    ;

returningClause
    : RETURNING selectList
    ;

dialectLike
    : GLOB
    | REGEXP
    | MATCH
    ;

dialectOperator
    : DOUBLE_EQ
    | JSON_ARROW
    ;

dialectIdentifier
    : BRACKET_IDENTIFIER
    | BACKTICK_IDENTIFIER
    ;

primary
    : literal
    | (PARAMETER | DOLLAR_PARAMETER) (DOT identifier)*
    | LPAREN query RPAREN
    | LPAREN expr (COMMA expr)* RPAREN
    | EXISTS LPAREN query RPAREN
    | caseExpression
    | CAST LPAREN expr AS dataType RPAREN
    | functionCall
    | columnRef
    ;

dialectCreate
    : sqliteTrigger
    ;

sqliteTrigger
    : (TEMP | TEMPORARY)? TRIGGER (IF NOT EXISTS)? newTableName (BEFORE | AFTER | INSTEAD OF)?
      triggerEvent ON tableName triggerClause* BEGIN (triggerStatement SEMI)+ END
    ;

triggerEvent
    : INSERT
    | DELETE
    | UPDATE (OF columnName (COMMA columnName)*)?
    ;

triggerClause
    : ~(BEGIN | SEMI)
    ;

triggerStatement
    : insertStatement
    | updateStatement
    | deleteStatement
    | queryStatement
    ;

// Una tabella temporanea o un trigger temporaneo.
createOther
    : ~(OR | TABLE | VIEW | INDEX | UNIQUE | TEMP | TEMPORARY | GLOBAL | LOCAL | MATERIALIZED | TRIGGER | SEMI
        | SLASH_TERMINATOR | DIALECT_NONE)
      anyToken*
    ;
