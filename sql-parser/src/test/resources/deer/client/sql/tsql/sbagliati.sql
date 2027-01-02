==== 1
SELECT a + FROM t
==== 2
SELECT a,
 b + FROM t
==== 1
SELECT a FROM t WHERE a = AND b = 1
==== 2
SELECT a FROM t
WHERE a =
==== 1
SELECT a FROM t WHERE (a = 1 AND ) AND b = 2
==== 2
SELECT a
FROM t JOIN u WHERE u.id = 1
==== 1
SELECT a FROM t LEFT JOIN u ORDER BY a
==== 2
SELECT a
FROM t INNER JOIN u;
==== 3
SELECT a
FROM t
JOIN u ON
==== 1
SELECT CASE a THEN 1 END FROM t
==== 2
SELECT
 CASE WHEN a = 1 'x' END FROM t
==== 2
SELECT a,
 CASE WHEN a = 1 THEN 2 FROM t
==== 1
SELECT a FROM t WHERE a IN 1
==== 2
SELECT a FROM t
WHERE a IS 5
==== 1
SELECT a FROM t WHERE a BETWEEN 1 ORDER BY a
==== 2
SELECT a FROM t
WHERE a LIKE ORDER BY a
==== 1
SELECT CAST(a) FROM t
==== 1
SELECT COALESCE(a, ) FROM t
==== 2
SELECT a
FROM t GROUP BY HAVING COUNT(*) > 1
==== 1
SELECT a FROM t GROUP BY a HAVING ORDER BY a
==== 2
SELECT a FROM t
ORDER BY a, ;
==== 1
SELECT a FROM t UNION ;
==== 1
SELECT * FROM (SELECT a FROM t;
==== 2
SELECT a
FROM t WHERE a = (1 + 2;
==== 1
INSERT INTO t (a) VALUES 1
==== 2
INSERT INTO t (a)
VALUES (1, );
==== 1
INSERT INTO t (a);
==== 1
UPDATE t WHERE a = 1
==== 2
UPDATE t
SET a 1
==== 2
UPDATE t
SET a = WHERE id = 1
==== 1
UPDATE t SET a = 1, b = ;
==== 1
DELETE FROM t WHERE ;
==== 2
MERGE t USING u
WHEN MATCHED THEN DELETE;
==== 1
MERGE t USING u ON t.id = u.id;
==== 2
MERGE t USING u ON t.id = u.id
WHEN MATCHED DELETE;
==== 1
MERGE t USING u ON t.id = u.id WHEN MATCHED THEN ;
==== 1
WITH c (SELECT 1) SELECT * FROM c
==== 2
WITH c AS
SELECT 1
==== 1
CREATE TABLE t (a int, , b int)
==== 2
CREATE TABLE t (a int,
 b int;
==== 1
CREATE VIEW v SELECT 1
==== 2
CREATE PROCEDURE p @a int
SELECT @a
==== 1
CREATE INDEX i t (a)
==== 1
IF 1 = 1
==== 1
WHILE 1 = 1 ;
==== 3
DECLARE @a int
IF @a = 1
 SET @a 2
==== 1
DECLARE @a = 1
==== 2
DECLARE @a int =
;
==== 2
DECLARE @a int
SET @a = * 2
==== 1
DECLARE c CURSOR SELECT 1
==== 2
SELECT 1
PRINT ;
==== 1
SELECT a FROM t WHERE EXISTS (SELECT 1 FROM u WHERE )
==== 1
SELECT a, FROM t
==== 2
SELECT a
FROM t,
==== 2
BEGIN
  SELECT 1
==== 2
SELECT 1
END
==== 2
SELECT 1
SELECT 'aperta
==== 1
SELECT 1)
==== 3
SELECT 1
GO
SELECT a FROM t WHERE a = ORDER BY a
==== 2
DECLARE @a int
SELECT @b
==== 4
BEGIN TRY
  SELECT 1
END TRY
SELECT 2
==== 2
SELECT a FROM t
WHERE a = 1 AND
==== 1
SELECT TOP FROM t
==== 2
SELECT a
FROM WHERE a = 1
==== 1
SELECT a AS FROM t
