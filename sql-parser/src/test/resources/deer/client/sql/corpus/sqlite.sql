-- Corpus di istruzioni realistiche nel dialetto, scritto per i test.
SELECT [ordini].[id], `clienti`.`nome`, o.totale
FROM [ordini] AS o
JOIN `clienti` ON `clienti`.id = o.cliente_id
WHERE o.nome GLOB 'A*' AND o.totale == 10
LIMIT 5, 10;

INSERT INTO contatori (nome, valore) VALUES ('visite', 1)
ON CONFLICT (nome) DO UPDATE SET valore = valore + 1 WHERE valore < 1000;

INSERT OR REPLACE INTO impostazioni (chiave, valore) VALUES ('tema', 'scuro');

REPLACE INTO impostazioni (chiave, valore) VALUES ('lingua', 'it');

INSERT OR IGNORE INTO tag (nome) SELECT DISTINCT tag FROM appoggio;

UPDATE OR ROLLBACK ordini SET stato = 'chiuso' WHERE id = :id RETURNING id;

DELETE FROM sessioni WHERE scadenza < datetime('now') RETURNING *;

PRAGMA foreign_keys = ON;

PRAGMA main.table_info(ordini);

PRAGMA journal_mode;

CREATE TABLE IF NOT EXISTS note (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    testo TEXT NOT NULL DEFAULT '',
    creata TEXT DEFAULT CURRENT_TIMESTAMP,
    cliente_id INTEGER REFERENCES clienti (id) ON DELETE SET NULL
) WITHOUT ROWID, STRICT;

CREATE TEMP TABLE appoggio AS SELECT * FROM note WHERE 0;

CREATE INDEX IF NOT EXISTS note_cliente ON note (cliente_id) WHERE cliente_id IS NOT NULL;

CREATE VIEW IF NOT EXISTS v_note AS SELECT id, substr(testo, 1, 20) AS anteprima FROM note;

CREATE TRIGGER IF NOT EXISTS note_au AFTER UPDATE ON note
BEGIN
    UPDATE note SET creata = CURRENT_TIMESTAMP WHERE id = NEW.id;
    INSERT INTO log (evento) VALUES ('aggiornata');
END;

ALTER TABLE note ADD COLUMN titolo TEXT;

ALTER TABLE note RENAME TO appunti;

DROP VIEW IF EXISTS v_note;

WITH t(x) AS (VALUES (1), (2), (3)) SELECT sum(x) FROM t;

SELECT id, json_extract(dati, '$.nome') FROM eventi WHERE id IN (SELECT evento_id FROM letture) ORDER BY 1 DESC;

BEGIN IMMEDIATE TRANSACTION;

COMMIT;

VACUUM;

ATTACH DATABASE 'altro.db' AS altro;
