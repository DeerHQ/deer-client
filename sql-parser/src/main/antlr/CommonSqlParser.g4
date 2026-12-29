// Parser comune ai dialetti con una grammatica. Opera originale di Deer Client.
//
// Copre ciò che serve all'autocompletamento e all'analisi: query con join,
// sottoquery, CTE e operazioni insiemistiche; INSERT, UPDATE, DELETE, MERGE;
// CREATE/ALTER/DROP di tabelle, viste e indici. Il resto delle istruzioni si
// accetta come sequenza di token, così un'istruzione sconosciuta non rompe
// l'analisi di quelle che seguono.
//
// Le grammatiche dei dialetti importano questa e ridefiniscono le regole
// dialect*: qui valgono DIALECT_NONE, un token che il lexer non emette mai.
//
// Le regole che nominano qualcosa (tableName, columnRef, columnName,
// functionName, aliasName, newName...) sono quelle che l'analizzatore guarda
// per capire che cosa si sta scrivendo al cursore: vanno tenute separate.
parser grammar CommonSqlParser;

// --- Script e istruzioni -------------------------------------------------------

script
    : statementEnd* (statement (statementEnd+ statement)* statementEnd*)? EOF
    ;

statementEnd
    : SEMI
    | SLASH_TERMINATOR
    ;

statement
    : dialectStatement
    | queryStatement
    | insertStatement
    | updateStatement
    | deleteStatement
    | mergeStatement
    | createStatement
    | alterStatement
    | dropStatement
    | truncateStatement
    | explainStatement
    | transactionStatement
    | otherStatement
    ;

dialectStatement
    : DIALECT_NONE
    ;

// Un'istruzione che la grammatica non descrive: si legge fino al terminatore.
otherStatement
    : ~(SELECT | WITH | INSERT | UPDATE | DELETE | MERGE | CREATE | ALTER | DROP | TRUNCATE | EXPLAIN | BEGIN
        | DECLARE | COMMIT | ROLLBACK | SAVEPOINT | RELEASE | START | END | PRAGMA | REPLACE | DO | VALUES | LPAREN
        | SEMI | SLASH_TERMINATOR | DIALECT_NONE)
      anyToken*
    ;

anyToken
    : ~(SEMI | SLASH_TERMINATOR)
    ;

queryStatement
    : query
    ;

// --- Query ---------------------------------------------------------------------

query
    : withClause? queryExpression orderByClause? limitClause? forUpdateClause?
    ;

withClause
    : WITH RECURSIVE? cte (COMMA cte)*
    ;

cte
    : cteName columnAliasList? AS (NOT? MATERIALIZED)? LPAREN cteBody RPAREN
    ;

cteName
    : identifier
    ;

cteBody
    : query
    | insertStatement
    | updateStatement
    | deleteStatement
    ;

columnAliasList
    : LPAREN newName (COMMA newName)* RPAREN
    ;

queryExpression
    : queryTerm (setOperator queryTerm)*
    ;

setOperator
    : UNION (ALL | DISTINCT)?
    | INTERSECT (ALL | DISTINCT)?
    | EXCEPT (ALL | DISTINCT)?
    | MINUS
    ;

queryTerm
    : querySpecification
    | LPAREN query RPAREN
    | valuesClause
    ;

querySpecification
    : SELECT setQuantifier? selectList intoClause? fromClause? whereClause? hierarchicalClause? groupByClause?
      havingClause? windowClause?
    ;

setQuantifier
    : DISTINCT (ON LPAREN expr (COMMA expr)* RPAREN)?
    | ALL
    | UNIQUE
    ;

selectList
    : selectItem (COMMA selectItem)*
    ;

selectItem
    : STAR
    | qualifiedName DOT STAR
    | expr (AS? aliasName)?
    ;

intoClause
    : (BULK COLLECT)? INTO intoTarget (COMMA intoTarget)*
    ;

intoTarget
    : (qualifiedName | PARAMETER) (DOT identifier)*
    ;

fromClause
    : FROM tableSource (COMMA tableSource)*
    ;

tableSource
    : tablePrimary joinClause*
    ;

tablePrimary
    : tableReference
    | derivedTable
    | tableFunction
    | LPAREN tableSource RPAREN tableAlias?
    | dialectTablePrimary
    ;

tableReference
    : tableName dialectTableSuffix? tableAlias?
    ;

derivedTable
    : LATERAL? LPAREN query RPAREN tableAlias?
    ;

tableFunction
    : LATERAL? functionCall tableAlias?
    ;

dialectTablePrimary
    : DIALECT_NONE
    ;

dialectTableSuffix
    : DIALECT_NONE
    ;

tableAlias
    : AS? aliasName columnAliasList?
    ;

joinClause
    : joinType? JOIN tablePrimary joinCondition?
    | CROSS JOIN tablePrimary
    | NATURAL joinType? JOIN tablePrimary
    ;

joinType
    : INNER
    | (LEFT | RIGHT | FULL) OUTER?
    ;

joinCondition
    : ON expr
    | USING LPAREN columnName (COMMA columnName)* RPAREN
    ;

whereClause
    : WHERE expr
    ;

hierarchicalClause
    : DIALECT_NONE
    ;

groupByClause
    : GROUP BY groupingElement (COMMA groupingElement)*
    ;

groupingElement
    : LPAREN RPAREN
    | expr
    ;

havingClause
    : HAVING expr
    ;

windowClause
    : WINDOW windowDefinition (COMMA windowDefinition)*
    ;

windowDefinition
    : newName AS LPAREN windowSpec RPAREN
    ;

orderByClause
    : ORDER SIBLINGS? BY orderItem (COMMA orderItem)*
    ;

orderItem
    : expr (ASC | DESC)? (NULLS (FIRST | LAST))?
    ;

limitClause
    : LIMIT expr ((OFFSET | COMMA) expr)?
    | OFFSET expr (ROW | ROWS)? fetchClause?
    | fetchClause
    ;

fetchClause
    : FETCH (FIRST | NEXT) expr? (ROW | ROWS) (ONLY | WITH TIES)
    ;

forUpdateClause
    : FOR UPDATE (OF columnRef (COMMA columnRef)*)? (NOWAIT | SKIP_ LOCKED)?
    ;

valuesClause
    : VALUES valuesRow (COMMA valuesRow)*
    ;

valuesRow
    : LPAREN valuesItem (COMMA valuesItem)* RPAREN
    ;

valuesItem
    : DEFAULT
    | expr
    ;

// --- Modifiche dei dati ---------------------------------------------------------

insertStatement
    : withClause? INSERT orConflict? INTO tableName tableAlias? insertColumns? insertSource insertConflict?
      returningClause?
    ;

orConflict
    : DIALECT_NONE
    ;

insertColumns
    : LPAREN columnName (COMMA columnName)* RPAREN
    ;

insertSource
    : DEFAULT VALUES
    | query
    ;

insertConflict
    : DIALECT_NONE
    ;

// Usata dai dialetti che hanno l'UPSERT.
onConflictClause
    : ON CONFLICT conflictTarget? DO (NOTHING | UPDATE SET assignment (COMMA assignment)* whereClause?)
    ;

conflictTarget
    : LPAREN indexColumn (COMMA indexColumn)* RPAREN whereClause?
    | ON CONSTRAINT identifier
    ;

returningClause
    : DIALECT_NONE
    ;

updateStatement
    : withClause? UPDATE orConflict? tableName dialectTableSuffix? tableAlias? SET assignment (COMMA assignment)*
      fromClause? whereClause? returningClause?
    ;

assignment
    : columnRef EQ expr
    | LPAREN columnRef (COMMA columnRef)* RPAREN EQ expr
    ;

deleteStatement
    : withClause? DELETE FROM? tableName dialectTableSuffix? tableAlias? (USING tableSource (COMMA tableSource)*)?
      whereClause? returningClause?
    ;

mergeStatement
    : withClause? MERGE INTO tableName tableAlias? USING tablePrimary ON expr mergeAction+
    ;

mergeAction
    : WHEN NOT? MATCHED (AND expr)? THEN mergeOperation
    ;

mergeOperation
    : UPDATE SET assignment (COMMA assignment)* whereClause? (DELETE whereClause)?
    | DELETE
    | INSERT insertColumns? VALUES valuesRow whereClause?
    | DO NOTHING
    ;

// --- Schema -----------------------------------------------------------------------

createStatement
    : CREATE (OR REPLACE)? createBody
    ;

createBody
    : createTable
    | createView
    | createIndex
    | dialectCreate
    | createOther
    ;

createTable
    : (GLOBAL | LOCAL)? (TEMP | TEMPORARY)? TABLE (IF NOT EXISTS)? newTableName
      (LPAREN tableElement (COMMA tableElement)* RPAREN)? tableOption* (AS query)?
    ;

tableOption
    : ~(SEMI | SLASH_TERMINATOR | AS)
    ;

tableElement
    : tableConstraint
    | columnDefinition
    ;

columnDefinition
    : newColumnName dataType? columnConstraint*
    ;

columnConstraint
    : CONSTRAINT identifier
    | NOT? NULL
    | PRIMARY KEY (ASC | DESC)?
    | UNIQUE
    | CHECK LPAREN expr RPAREN
    | DEFAULT expr
    | REFERENCES tableName (LPAREN columnName (COMMA columnName)* RPAREN)?
    | COLLATE identifier
    | GENERATED (ALWAYS | BY DEFAULT)? AS (IDENTITY (LPAREN anyInParens* RPAREN)? | LPAREN expr RPAREN)
    | columnOption
    ;

columnOption
    : ~(COMMA | RPAREN | LPAREN | SEMI | SLASH_TERMINATOR)
    ;

anyInParens
    : LPAREN anyInParens* RPAREN
    | ~(LPAREN | RPAREN | SEMI | SLASH_TERMINATOR)
    ;

tableConstraint
    : (CONSTRAINT identifier)?
      ( PRIMARY KEY LPAREN columnName (COMMA columnName)* RPAREN
      | UNIQUE LPAREN columnName (COMMA columnName)* RPAREN
      | CHECK LPAREN expr RPAREN
      | FOREIGN KEY LPAREN columnName (COMMA columnName)* RPAREN
        REFERENCES tableName (LPAREN columnName (COMMA columnName)* RPAREN)?
      )
      columnOption*
    ;

dataType
    : typeName (LPAREN anyInParens* RPAREN)? (LBRACKET NUMBER? RBRACKET)*
    | qualifiedName PERCENT (TYPE | ROWTYPE)
    ;

typeName
    : identifier+
    ;

createView
    : (TEMP | TEMPORARY)? MATERIALIZED? VIEW (IF NOT EXISTS)? newTableName columnAliasList? AS query
      (WITH anyToken*)?
    ;

createIndex
    : UNIQUE? INDEX CONCURRENTLY? (IF NOT EXISTS)? newTableName? ON tableName (USING identifier)?
      LPAREN indexColumn (COMMA indexColumn)* RPAREN indexOption*
    ;

indexColumn
    : expr (COLLATE identifier)? (ASC | DESC)? (NULLS (FIRST | LAST))?
    ;

indexOption
    : whereClause
    | ~(SEMI | SLASH_TERMINATOR | WHERE)
    ;

// Funzioni, procedure, trigger e pacchetti: chi non li descrive li legge come token.
dialectCreate
    : (FUNCTION | PROCEDURE | TRIGGER | PACKAGE) anyToken*
    ;

createOther
    : ~(OR | TABLE | VIEW | INDEX | UNIQUE | TEMP | TEMPORARY | GLOBAL | LOCAL | MATERIALIZED | FUNCTION | PROCEDURE | TRIGGER
        | PACKAGE | SEMI | SLASH_TERMINATOR | DIALECT_NONE)
      anyToken*
    ;

alterStatement
    : ALTER TABLE (IF EXISTS)? ONLY? tableName alterTableAction (COMMA alterTableAction)*
    | ALTER ~(TABLE | SEMI | SLASH_TERMINATOR) anyToken*
    ;

alterTableAction
    : ADD COLUMN? (IF NOT EXISTS)? columnDefinition
    | ADD tableConstraint
    | ADD LPAREN columnDefinition (COMMA columnDefinition)* RPAREN
    | DROP COLUMN? (IF EXISTS)? columnName (CASCADE | RESTRICT)?
    | DROP CONSTRAINT (IF EXISTS)? identifier (CASCADE | RESTRICT)?
    | RENAME COLUMN? columnName TO newColumnName
    | RENAME TO newTableName
    | ALTER COLUMN? columnName alterTail*
    | MODIFY LPAREN? columnName alterTail*
    | ~(ADD | DROP | RENAME | ALTER | MODIFY | COMMA | SEMI | SLASH_TERMINATOR) alterTail*
    ;

alterTail
    : ~(COMMA | SEMI | SLASH_TERMINATOR)
    ;

dropStatement
    : DROP (TABLE | VIEW | MATERIALIZED VIEW) (IF EXISTS)? tableName (COMMA tableName)* dropOption*
    | DROP INDEX CONCURRENTLY? (IF EXISTS)? qualifiedName (COMMA qualifiedName)* dropOption*
    | DROP ~(TABLE | VIEW | MATERIALIZED | INDEX | SEMI | SLASH_TERMINATOR) anyToken*
    ;

dropOption
    : CASCADE
    | RESTRICT
    | PURGE
    | identifier
    ;

truncateStatement
    : TRUNCATE TABLE? ONLY? tableName (COMMA tableName)* anyToken*
    ;

explainStatement
    : EXPLAIN explainOption* statement
    ;

explainOption
    : ANALYZE
    | VERBOSE
    | QUERY PLAN
    | PLAN FOR
    ;

transactionStatement
    : BEGIN anyToken*
    | START TRANSACTION anyToken*
    | END anyToken*
    | COMMIT anyToken*
    | ROLLBACK anyToken*
    | SAVEPOINT identifier
    | RELEASE SAVEPOINT? identifier
    ;

// --- Espressioni ------------------------------------------------------------------

expr
    : primary
    | expr dialectPostfix
    | expr COLLATE identifier
    | (MINUS_SIGN | PLUS | TILDE) expr
    | expr CONCAT expr
    | expr (STAR | SLASH | PERCENT) expr
    | expr (PLUS | MINUS_SIGN) expr
    | expr (AMP | PIPE | CARET | SHIFT) expr
    | expr dialectOperator expr
    | expr (EQ | NEQ | LT | LTE | GT | GTE) expr
    | expr IS NOT? (NULL | TRUE | FALSE)
    | expr IS NOT? DISTINCT FROM expr
    | expr NOT? likeOperator expr
    | expr ESCAPE expr
    | expr NOT? BETWEEN expr AND expr
    | expr NOT? IN LPAREN (query | expr (COMMA expr)*)? RPAREN
    | NOT expr
    | expr AND expr
    | expr OR expr
    ;

dialectPostfix
    : DIALECT_NONE
    ;

dialectOperator
    : DIALECT_NONE
    ;

likeOperator
    : LIKE
    | dialectLike
    ;

dialectLike
    : DIALECT_NONE
    ;

primary
    : literal
    | PARAMETER (DOT identifier)*
    | LPAREN query RPAREN
    | LPAREN expr (COMMA expr)* RPAREN
    | EXISTS LPAREN query RPAREN
    | (ANY | ALL) LPAREN (query | expr) RPAREN
    | caseExpression
    | CAST LPAREN expr AS dataType RPAREN
    | dialectPrimary
    | functionCall
    | columnRef
    ;

dialectPrimary
    : DIALECT_NONE
    ;

literal
    : STRING
    | NUMBER
    | NULL
    | TRUE
    | FALSE
    | identifier STRING
    | dialectLiteral
    ;

dialectLiteral
    : DIALECT_NONE
    ;

caseExpression
    : CASE expr? (WHEN expr THEN expr)+ (ELSE expr)? END
    ;

functionCall
    : functionName LPAREN (setQuantifier? functionArgs)? RPAREN withinGroup? filterClause? overClause?
    ;

functionArgs
    : STAR
    | functionArg (COMMA functionArg)* orderByClause?
    ;

functionArg
    : identifier ARROW expr
    | dialectFunctionArg
    | expr ((FROM | FOR | IN) expr)*
    ;

dialectFunctionArg
    : DIALECT_NONE
    ;

withinGroup
    : WITHIN GROUP LPAREN orderByClause RPAREN
    ;

filterClause
    : FILTER LPAREN WHERE expr RPAREN
    ;

overClause
    : OVER (identifier | LPAREN windowSpec RPAREN)
    ;

windowSpec
    : identifier? (PARTITION BY expr (COMMA expr)*)? orderByClause? frameClause?
    ;

frameClause
    : (ROWS | RANGE) (BETWEEN frameBound AND frameBound | frameBound)
    ;

frameBound
    : UNBOUNDED (PRECEDING | FOLLOWING)
    | CURRENT ROW
    | expr (PRECEDING | FOLLOWING)
    ;

// --- Nomi ---------------------------------------------------------------------------

tableName
    : qualifiedName
    ;

columnRef
    : qualifiedName
    ;

columnName
    : identifier
    ;

functionName
    : qualifiedName
    | LEFT
    | RIGHT
    ;

aliasName
    : identifier
    ;

newName
    : identifier
    ;

newTableName
    : qualifiedName
    ;

newColumnName
    : identifier
    ;

qualifiedName
    : identifier (DOT identifier)*
    ;

identifier
    : IDENTIFIER
    | QUOTED_IDENTIFIER
    | nonReserved
    | dialectIdentifier
    ;

dialectIdentifier
    : DIALECT_NONE
    ;

// Le parole chiave che si possono usare come nomi.
nonReserved
    : ABORT | ADD | AFTER | ALTER | ALWAYS | ANALYZE | ARRAY | AUTHORIZATION
    | BEFORE | BODY | BULK | CALL | CASCADE | CLOSE | COLLECT | COLUMN
    | COMMENT | COMMIT | CONCURRENTLY | CONFLICT | CONNECT | CONSTANT | CONTINUE | CURRENT
    | CURSOR | DEFERRED | DETERMINISTIC | DO | EACH | ESCAPE | EXCLUSIVE | EXECUTE
    | EXIT | EXPLAIN | FAIL | FILTER | FIRST | FOLLOWING | FORALL | FUNCTION
    | GENERATED | GLOB | GLOBAL | GOTO | IDENTITY | IF | IGNORE | IMMEDIATE
    | INDEX | INSTEAD | KEY | LANGUAGE | LAST | LOCAL | LOCKED | MATCH
    | MATCHED | MATERIALIZED | MERGE | MINUS | MODIFY | NEXT | NO | NOCOPY
    | NOCYCLE | NOTHING | NOWAIT | NULLS | OF | ONLY | OPEN | OTHERS
    | OUT | OVER | PACKAGE | PARTITION | PIPELINED | PLAN | PRAGMA | PRECEDING
    | PRIOR | PROCEDURE | PURGE | QUERY | RAISE | RANGE | RECORD | RECURSIVE
    | REGEXP | RELEASE | RENAME | REPLACE | RESTRICT | RETURN | REVERSE | ROLLBACK
    | ROW | ROWID | ROWS | ROWTYPE | SAVEPOINT | SCHEMA | SEQUENCE | SIBLINGS
    | SIMILAR | SKIP_ | START | STRICT | TABLE | TEMP | TEMPORARY | TIES
    | TRANSACTION | TRIGGER | TRUNCATE | TYPE | UNBOUNDED | VACUUM | VERBOSE | VIEW
    | WHILE | WITHIN | WITHOUT | WORK
    ;
