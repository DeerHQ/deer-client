-- Corpus di istruzioni realistiche nel dialetto, scritto per i test.
SELECT c.id, c.nome, count(o.id) AS ordini
FROM clienti c
LEFT JOIN ordini o ON o.cliente_id = c.id
WHERE c.attivo AND c.nome ILIKE 'a%'
GROUP BY c.id, c.nome
HAVING count(o.id) > 2
ORDER BY ordini DESC NULLS LAST
LIMIT 10 OFFSET 20;

WITH RECURSIVE albero (id, padre, livello) AS (
    SELECT id, padre_id, 1 FROM categorie WHERE padre_id IS NULL
    UNION ALL
    SELECT c.id, c.padre_id, a.livello + 1 FROM categorie c JOIN albero a ON c.padre_id = a.id
)
SELECT * FROM albero ORDER BY livello;

SELECT o.totale::numeric(10, 2), o.dati->>'nota', o.tag[1], ARRAY[1, 2, 3], '{a,b}'::text[]
FROM vendite.ordini AS o
WHERE o.creato_il >= now() - interval '7 days' AND o.stato = ANY(ARRAY['nuovo', 'pagato']);

SELECT DISTINCT ON (cliente_id) cliente_id, totale
FROM ordini
ORDER BY cliente_id, creato_il DESC;

SELECT x.n FROM generate_series(1, 10) AS x(n) CROSS JOIN LATERAL (SELECT x.n * 2 AS doppio) d;

SELECT nome, rank() OVER (PARTITION BY reparto ORDER BY stipendio DESC) AS posizione,
       sum(stipendio) FILTER (WHERE attivo) OVER w
FROM dipendenti
WINDOW w AS (PARTITION BY reparto);

SELECT id FROM a UNION SELECT id FROM b INTERSECT SELECT id FROM c EXCEPT SELECT id FROM d;

SELECT * FROM ordini WHERE cliente_id IN (SELECT id FROM clienti WHERE citta = 'Roma')
  AND EXISTS (SELECT 1 FROM righe r WHERE r.ordine_id = ordini.id);

SELECT CASE WHEN totale > 100 THEN 'alto' ELSE 'basso' END, CAST(totale AS integer),
       coalesce(nota, ''), extract(year FROM creato_il), substring(nome FROM 1 FOR 3)
FROM ordini;

INSERT INTO clienti (nome, email) VALUES ('Anna', 'anna@example.com'), ('Bruno', NULL)
ON CONFLICT (email) DO UPDATE SET nome = EXCLUDED.nome
RETURNING id, nome;

INSERT INTO archivio SELECT * FROM ordini WHERE creato_il < '2020-01-01' ON CONFLICT DO NOTHING;

UPDATE ordini o SET totale = r.somma
FROM (SELECT ordine_id, sum(importo) AS somma FROM righe GROUP BY ordine_id) r
WHERE r.ordine_id = o.id
RETURNING o.id;

DELETE FROM sessioni s USING utenti u WHERE s.utente_id = u.id AND u.bloccato RETURNING s.id;

MERGE INTO magazzino m
USING arrivi a ON m.prodotto_id = a.prodotto_id
WHEN MATCHED THEN UPDATE SET quantita = m.quantita + a.quantita
WHEN NOT MATCHED THEN INSERT (prodotto_id, quantita) VALUES (a.prodotto_id, a.quantita);

CREATE TABLE IF NOT EXISTS vendite.fatture (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    numero text NOT NULL UNIQUE,
    cliente_id integer REFERENCES clienti (id) ON DELETE CASCADE,
    importo numeric(12, 2) DEFAULT 0 CHECK (importo >= 0),
    emessa timestamp with time zone DEFAULT now(),
    righe jsonb,
    CONSTRAINT fatture_numero_ck CHECK (length(numero) > 3)
);

CREATE OR REPLACE VIEW v_totali AS SELECT cliente_id, sum(totale) AS totale FROM ordini GROUP BY cliente_id;

CREATE MATERIALIZED VIEW mv_mesi AS SELECT date_trunc('month', creato_il) AS mese, count(*) FROM ordini GROUP BY 1;

CREATE UNIQUE INDEX CONCURRENTLY IF NOT EXISTS ordini_cliente_idx ON ordini USING btree (cliente_id, creato_il DESC) WHERE stato <> 'annullato';

ALTER TABLE ordini ADD COLUMN nota text, DROP COLUMN IF EXISTS vecchia, RENAME COLUMN totale TO importo;

ALTER TABLE ordini ADD CONSTRAINT ordini_cliente_fk FOREIGN KEY (cliente_id) REFERENCES clienti (id);

DROP TABLE IF EXISTS temporanea, altra CASCADE;

DROP INDEX IF EXISTS ordini_cliente_idx;

TRUNCATE TABLE log_eventi;

CREATE FUNCTION totale_cliente(id integer) RETURNS numeric AS $$
    SELECT sum(totale) FROM ordini WHERE cliente_id = id;
$$ LANGUAGE sql;

DO $body$
BEGIN
    RAISE NOTICE 'ciao';
END
$body$;

BEGIN;

COMMIT;

EXPLAIN ANALYZE SELECT * FROM ordini WHERE id = $1;

GRANT SELECT ON ordini TO lettore;

SET search_path TO vendite, public;

SELECT nome FROM clienti WHERE nome SIMILAR TO '(a|b)%' AND email !~* 'test' AND dati @> '{"vip": true}';
