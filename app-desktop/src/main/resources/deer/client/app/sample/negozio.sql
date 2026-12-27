-- Il database d'esempio di Deer Client: un piccolo negozio con tre clienti e mille ordini.
CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT NOT NULL, citta TEXT, credito REAL DEFAULT 0);
CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti(id), importo REAL, creato TEXT);
CREATE INDEX ordini_cliente ON ordini(cliente_id);
CREATE VIEW totali AS SELECT c.nome, SUM(o.importo) totale FROM clienti c JOIN ordini o ON o.cliente_id = c.id GROUP BY c.nome;
INSERT INTO clienti (nome, citta, credito) VALUES ('Ada', 'Londra', 12), ('Grace', 'New York', 30), ('Alan', 'Manchester', NULL);
