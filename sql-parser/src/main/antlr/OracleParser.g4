// Parser del dialetto: blocchi procedurali DECLARE/BEGIN ... END chiusi da /,
// pacchetti, procedure, funzioni e trigger, CONNECT BY e PRIOR, join esterni
// con (+), link a database con @ e stringhe q'[...]'. Il resto viene da
// CommonSqlParser. Opera originale di Deer Client.
parser grammar OracleParser;

options { tokenVocab = OracleLexer; }

import CommonSqlParser;

dialectStatement
    : proceduralBlock
    ;

// BEGIN ed END qui aprono e chiudono blocchi, non transazioni.
transactionStatement
    : COMMIT anyToken*
    | ROLLBACK anyToken*
    | SAVEPOINT identifier
    | SET TRANSACTION anyToken*
    ;

hierarchicalClause
    : START WITH expr CONNECT BY NOCYCLE? expr
    | CONNECT BY NOCYCLE? expr (START WITH expr)?
    ;

dialectPrimary
    : PRIOR primary
    ;

dialectPostfix
    : LPAREN PLUS RPAREN
    ;

dialectTableSuffix
    : PARAMETER
    ;

dialectLiteral
    : Q_STRING
    | INTERVAL STRING intervalField (TO intervalField)?
    ;

// DAY, SECOND(3), DAY(2), SECOND(2, 3)...
intervalField
    : identifier (LPAREN NUMBER (COMMA NUMBER)? RPAREN)?
    ;

dialectIdentifier
    : INTERVAL
    ;

returningClause
    : (RETURNING | RETURN) expr (COMMA expr)* (BULK COLLECT)? INTO intoTarget (COMMA intoTarget)*
    ;

dialectCreate
    : PACKAGE BODY? qualifiedName (IS | AS) declareItem* (BEGIN proceduralStatement+)? END identifier? SEMI?
    | PROCEDURE qualifiedName parameterList? (IS | AS) routineBody
    | FUNCTION qualifiedName parameterList? RETURN dataType routineOption* (IS | AS) routineBody
    | TRIGGER qualifiedName triggerClause* (DECLARE declareItem*)? proceduralBody
    | TYPE anyToken*
    ;

triggerClause
    : ~(DECLARE | BEGIN | SEMI | SLASH_TERMINATOR)
    ;

// --- Blocchi procedurali -------------------------------------------------------------

proceduralBlock
    : (DECLARE declareItem*)? proceduralBody
    ;

proceduralBody
    : BEGIN proceduralStatement* (EXCEPTION exceptionHandler+)? END identifier? SEMI?
    ;

exceptionHandler
    : WHEN qualifiedName (OR qualifiedName)* THEN proceduralStatement+
    ;

declareItem
    : CURSOR newName parameterList? (RETURN dataType)? IS query SEMI
    | TYPE newName IS anyToken* SEMI
    | PRAGMA anyToken* SEMI
    | newName EXCEPTION SEMI
    | procedureDeclaration
    | functionDeclaration
    | newName CONSTANT? dataType (NOT NULL)? ((ASSIGN | DEFAULT) expr)? SEMI
    ;

procedureDeclaration
    : PROCEDURE newName parameterList? ((IS | AS) routineBody | SEMI)
    ;

functionDeclaration
    : FUNCTION newName parameterList? RETURN dataType routineOption* ((IS | AS) routineBody | SEMI)
    ;

routineOption
    : DETERMINISTIC
    | PIPELINED
    ;

routineBody
    : declareItem* proceduralBody
    ;

parameterList
    : LPAREN parameterDeclaration (COMMA parameterDeclaration)* RPAREN
    ;

parameterDeclaration
    : newName (IN | OUT | NOCOPY)* dataType ((ASSIGN | DEFAULT) expr)?
    ;

proceduralStatement
    : (SHIFT identifier SHIFT)? proceduralStatementBody
    ;

proceduralStatementBody
    : proceduralBlock
    | ifStatement
    | loopStatement
    | caseStatement
    | assignmentStatement
    | EXIT identifier? (WHEN expr)? SEMI
    | CONTINUE identifier? (WHEN expr)? SEMI
    | RETURN expr? SEMI
    | RAISE qualifiedName? SEMI
    | NULL SEMI
    | GOTO identifier SEMI
    | EXECUTE IMMEDIATE expr intoClause? (USING usingArgument (COMMA usingArgument)*)? SEMI
    | OPEN qualifiedName (LPAREN (expr (COMMA expr)*)? RPAREN)? (FOR (query | expr))? SEMI
    | FETCH qualifiedName intoClause (LIMIT expr)? SEMI
    | CLOSE qualifiedName SEMI
    | FORALL identifier IN expr DOUBLE_DOT expr sqlInBlock SEMI
    | sqlInBlock SEMI
    | procedureCall SEMI
    ;

usingArgument
    : (IN | OUT)* expr
    ;

sqlInBlock
    : queryStatement
    | insertStatement
    | updateStatement
    | deleteStatement
    | mergeStatement
    | transactionStatement
    ;

ifStatement
    : IF expr THEN proceduralStatement+ (ELSIF expr THEN proceduralStatement+)* (ELSE proceduralStatement+)? END IF SEMI
    ;

loopStatement
    : (WHILE expr | FOR newName IN REVERSE? forRange)? LOOP proceduralStatement+ END LOOP identifier? SEMI
    ;

forRange
    : expr DOUBLE_DOT expr
    | LPAREN query RPAREN
    | qualifiedName (LPAREN (expr (COMMA expr)*)? RPAREN)?
    ;

caseStatement
    : CASE expr? (WHEN expr THEN proceduralStatement+)+ (ELSE proceduralStatement+)? END CASE SEMI
    ;

assignmentStatement
    : (qualifiedName | PARAMETER) (LPAREN expr RPAREN)? (DOT identifier)* ASSIGN expr SEMI
    ;

procedureCall
    : qualifiedName (LPAREN (functionArg (COMMA functionArg)*)? RPAREN)?
    ;
