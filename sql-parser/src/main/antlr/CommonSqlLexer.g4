// Lexer comune ai dialetti con una grammatica: parole chiave, letterali,
// identificatori, commenti e punteggiatura. Lo importano le grammatiche dei
// dialetti, che aggiungono le proprie regole prima di queste (a parità di
// lunghezza vince la regola che viene prima). Opera originale di Deer Client.
//
// Le parole chiave sono l'unione di quelle che servono ai tre dialetti: la
// grammatica del parser le accetta come nomi dove non sono riservate
// (regola nonReserved). Ogni token che il parser non conosce diventa
// ERROR_CHAR invece di fermare il lexer: il testo che si sta scrivendo è
// spesso incompleto.
lexer grammar CommonSqlLexer;

options { caseInsensitive = true; }

ABORT: 'abort';
ADD: 'add';
AFTER: 'after';
ALL: 'all';
ALTER: 'alter';
ALWAYS: 'always';
ANALYZE: 'analyze';
AND: 'and';
ANY: 'any';
ARRAY: 'array';
AS: 'as';
ASC: 'asc';
AUTHORIZATION: 'authorization';
BEFORE: 'before';
BEGIN: 'begin';
BETWEEN: 'between';
BODY: 'body';
BULK: 'bulk';
BY: 'by';
CALL: 'call';
CASCADE: 'cascade';
CASE: 'case';
CAST: 'cast';
CHECK: 'check';
CLOSE: 'close';
COLLATE: 'collate';
COLLECT: 'collect';
COLUMN: 'column';
COMMENT: 'comment';
COMMIT: 'commit';
CONCURRENTLY: 'concurrently';
CONFLICT: 'conflict';
CONNECT: 'connect';
CONSTANT: 'constant';
CONSTRAINT: 'constraint';
CONTINUE: 'continue';
CREATE: 'create';
CROSS: 'cross';
CURRENT: 'current';
CURSOR: 'cursor';
DECLARE: 'declare';
DEFAULT: 'default';
DEFERRED: 'deferred';
DELETE: 'delete';
DESC: 'desc';
DETERMINISTIC: 'deterministic';
DISTINCT: 'distinct';
DO: 'do';
DROP: 'drop';
EACH: 'each';
ELSE: 'else';
ELSIF: 'elsif';
END: 'end';
ESCAPE: 'escape';
EXCEPT: 'except';
EXCEPTION: 'exception';
EXCLUSIVE: 'exclusive';
EXECUTE: 'execute';
EXISTS: 'exists';
EXIT: 'exit';
EXPLAIN: 'explain';
FAIL: 'fail';
FALSE: 'false';
FETCH: 'fetch';
FILTER: 'filter';
FIRST: 'first';
FOLLOWING: 'following';
FOR: 'for';
FORALL: 'forall';
FOREIGN: 'foreign';
FROM: 'from';
FULL: 'full';
FUNCTION: 'function';
GENERATED: 'generated';
GLOB: 'glob';
GLOBAL: 'global';
GOTO: 'goto';
GROUP: 'group';
HAVING: 'having';
IDENTITY: 'identity';
IF: 'if';
IGNORE: 'ignore';
ILIKE: 'ilike';
IMMEDIATE: 'immediate';
IN: 'in';
INDEX: 'index';
INNER: 'inner';
INSERT: 'insert';
INSTEAD: 'instead';
INTERSECT: 'intersect';
INTO: 'into';
IS: 'is';
JOIN: 'join';
KEY: 'key';
LANGUAGE: 'language';
LAST: 'last';
LATERAL: 'lateral';
LEFT: 'left';
LIKE: 'like';
LIMIT: 'limit';
LOCAL: 'local';
LOCKED: 'locked';
LOOP: 'loop';
MATCH: 'match';
MATCHED: 'matched';
MATERIALIZED: 'materialized';
MERGE: 'merge';
MINUS: 'minus';
MODIFY: 'modify';
NATURAL: 'natural';
NEXT: 'next';
NO: 'no';
NOCOPY: 'nocopy';
NOCYCLE: 'nocycle';
NOT: 'not';
NOTHING: 'nothing';
NOWAIT: 'nowait';
NULL: 'null';
NULLS: 'nulls';
OF: 'of';
OFFSET: 'offset';
ON: 'on';
ONLY: 'only';
OPEN: 'open';
OR: 'or';
ORDER: 'order';
OTHERS: 'others';
OUT: 'out';
OUTER: 'outer';
OVER: 'over';
PACKAGE: 'package';
PARTITION: 'partition';
PIPELINED: 'pipelined';
PLAN: 'plan';
PRAGMA: 'pragma';
PRECEDING: 'preceding';
PRIMARY: 'primary';
PRIOR: 'prior';
PROCEDURE: 'procedure';
PURGE: 'purge';
QUERY: 'query';
RAISE: 'raise';
RANGE: 'range';
RECORD: 'record';
RECURSIVE: 'recursive';
REFERENCES: 'references';
REGEXP: 'regexp';
RELEASE: 'release';
RENAME: 'rename';
REPLACE: 'replace';
RESTRICT: 'restrict';
RETURN: 'return';
RETURNING: 'returning';
REVERSE: 'reverse';
RIGHT: 'right';
ROLLBACK: 'rollback';
ROW: 'row';
ROWID: 'rowid';
ROWS: 'rows';
ROWTYPE: 'rowtype';
SAVEPOINT: 'savepoint';
SCHEMA: 'schema';
SELECT: 'select';
SEQUENCE: 'sequence';
SET: 'set';
SIBLINGS: 'siblings';
SIMILAR: 'similar';
SKIP_: 'skip';
START: 'start';
STRICT: 'strict';
TABLE: 'table';
TEMP: 'temp';
TEMPORARY: 'temporary';
THEN: 'then';
TIES: 'ties';
TO: 'to';
TRANSACTION: 'transaction';
TRIGGER: 'trigger';
TRUE: 'true';
TRUNCATE: 'truncate';
TYPE: 'type';
UNBOUNDED: 'unbounded';
UNION: 'union';
UNIQUE: 'unique';
UPDATE: 'update';
USING: 'using';
VACUUM: 'vacuum';
VALUES: 'values';
VERBOSE: 'verbose';
VIEW: 'view';
WHEN: 'when';
WHERE: 'where';
WHILE: 'while';
WINDOW: 'window';
WITH: 'with';
WITHIN: 'within';
WITHOUT: 'without';
WORK: 'work';

// --- Letterali ---------------------------------------------------------------

// Le stringhe e gli identificatori tra virgolette non chiusi arrivano fino alla
// fine del testo, come nel lexer scritto a mano.
STRING: [en]? '\'' ( ~'\'' | '\'\'' )* '\''?;
NUMBER
    : [0-9]+ ('.' [0-9]+)? EXPONENT?
    | '.' [0-9]+ EXPONENT?
    ;
fragment EXPONENT: 'e' [+-]? [0-9]+;

// --- Nomi --------------------------------------------------------------------

IDENTIFIER: [a-z_\u0080-￾] [a-z_0-9$#\u0080-￾]*;
QUOTED_IDENTIFIER: '"' ( ~'"' | '""' )* '"'?;

// Parametri: ?, ?1, :nome, :1, @nome, $1.
PARAMETER
    : '?' [0-9]*
    | ':' [a-z_0-9] [a-z_0-9$#]*
    | '@' [a-z_] [a-z_0-9$#]*
    | '$' [0-9]+
    ;

// --- Punteggiatura e operatori ----------------------------------------------

LPAREN: '(';
RPAREN: ')';
LBRACKET: '[';
RBRACKET: ']';
COMMA: ',';
DOT: '.';
SEMI: ';';
STAR: '*';
PLUS: '+';
MINUS_SIGN: '-';
SLASH: '/';
PERCENT: '%';
CONCAT: '||';
EQ: '=';
NEQ: '<>' | '!=';
LT: '<';
LTE: '<=';
GT: '>';
GTE: '>=';
ARROW: '=>';
COLON: ':';
AMP: '&';
PIPE: '|';
CARET: '^';
TILDE: '~';
SHIFT: '<<' | '>>';

// --- Spazi e commenti --------------------------------------------------------

LINE_COMMENT: '--' ~[\r\n]* -> channel(HIDDEN);
BLOCK_COMMENT: '/*' .*? ( '*/' | EOF ) -> channel(HIDDEN);
WHITESPACE: [ \t\r\n\f  -​　]+ -> channel(HIDDEN);

// Ultima: un carattere che nessuna regola riconosce.
ERROR_CHAR: .;
