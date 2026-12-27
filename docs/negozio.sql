-- Database di prova per i test d'integrazione PostgreSQL (BUILD.md).
CREATE TABLE clienti (id serial PRIMARY KEY, nome text NOT NULL, citta text, credito numeric(10,2) DEFAULT 0);
CREATE TABLE ordini (id serial PRIMARY KEY, cliente_id int REFERENCES clienti(id), importo numeric(12,2), creato timestamptz);
CREATE INDEX ordini_cliente ON ordini(cliente_id);
CREATE VIEW totali AS SELECT c.nome, SUM(o.importo) totale FROM clienti c JOIN ordini o ON o.cliente_id = c.id GROUP BY c.nome;
INSERT INTO clienti (nome, citta, credito) VALUES ('Ada','Londra',12),('Grace','New York',30),('Alan','Manchester',NULL);
INSERT INTO ordini (cliente_id, importo, creato)
SELECT (i % 3) + 1, i * 1.5, timestamptz '2026-01-01' + i * interval '1 hour' FROM generate_series(1, 1000) i;
