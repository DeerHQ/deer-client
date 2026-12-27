-- Corpus di istruzioni realistiche nel dialetto, scritto per i test.
SELECT e.empno, e.ename, d.dname
FROM emp e, dept d
WHERE e.deptno = d.deptno(+)
ORDER BY e.ename;

SELECT LEVEL, empno, ename, mgr
FROM emp
START WITH mgr IS NULL
CONNECT BY NOCYCLE PRIOR empno = mgr
ORDER SIBLINGS BY ename;

SELECT q'[l'apostrofo non chiude]', nq'{nazionale}', 'semplice'
FROM dual;

SELECT * FROM ordini@remoto o WHERE o.totale > 100
FETCH FIRST 10 ROWS ONLY;

SELECT deptno, LISTAGG(ename, ', ') WITHIN GROUP (ORDER BY ename) AS nomi
FROM emp GROUP BY deptno;

SELECT id FROM a MINUS SELECT id FROM b;

WITH recenti AS (SELECT * FROM ordini WHERE data > SYSDATE - 7)
SELECT r.id, c.nome FROM recenti r JOIN clienti c ON c.id = r.cliente_id;

INSERT INTO clienti (id, nome) VALUES (clienti_seq.NEXTVAL, 'Anna');

UPDATE ordini SET stato = 'chiuso' WHERE data < ADD_MONTHS(SYSDATE, -12);

DELETE FROM sessioni WHERE scadenza < SYSTIMESTAMP;

MERGE INTO magazzino m
USING (SELECT prodotto_id, SUM(qta) qta FROM arrivi GROUP BY prodotto_id) a
ON (m.prodotto_id = a.prodotto_id)
WHEN MATCHED THEN UPDATE SET m.qta = m.qta + a.qta DELETE WHERE m.qta = 0
WHEN NOT MATCHED THEN INSERT (prodotto_id, qta) VALUES (a.prodotto_id, a.qta);

CREATE TABLE fatture (
    id NUMBER(10) CONSTRAINT fatture_pk PRIMARY KEY,
    numero VARCHAR2(20 CHAR) NOT NULL,
    importo NUMBER(12, 2) DEFAULT 0,
    cliente_id NUMBER REFERENCES clienti (id)
);

CREATE GLOBAL TEMPORARY TABLE appoggio (id NUMBER) ON COMMIT DELETE ROWS;

CREATE OR REPLACE VIEW v_attivi AS SELECT * FROM clienti WHERE attivo = 1 WITH READ ONLY;

CREATE INDEX fatture_cliente_idx ON fatture (cliente_id);

ALTER TABLE fatture ADD (nota VARCHAR2(200), scadenza DATE);

ALTER TABLE fatture MODIFY (nota VARCHAR2(400));

ALTER TABLE fatture DROP COLUMN nota;

DROP TABLE appoggio PURGE;

DECLARE
    v_totale NUMBER := 0;
    v_nome   clienti.nome%TYPE;
    CURSOR c_ordini (p_cliente NUMBER) IS
        SELECT id, totale FROM ordini WHERE cliente_id = p_cliente;
    nessun_cliente EXCEPTION;
BEGIN
    SELECT nome INTO v_nome FROM clienti WHERE id = 1;
    FOR r IN c_ordini(1) LOOP
        v_totale := v_totale + r.totale;
    END LOOP;
    FOR i IN 1..10 LOOP
        NULL;
    END LOOP;
    IF v_totale > 1000 THEN
        UPDATE clienti SET vip = 1 WHERE id = 1;
    ELSIF v_totale > 100 THEN
        dbms_output.put_line('medio');
    ELSE
        RAISE nessun_cliente;
    END IF;
    EXECUTE IMMEDIATE 'TRUNCATE TABLE appoggio';
    COMMIT;
EXCEPTION
    WHEN nessun_cliente OR NO_DATA_FOUND THEN
        ROLLBACK;
    WHEN OTHERS THEN
        RAISE;
END;
/

CREATE OR REPLACE PACKAGE vendite_pkg AS
    PROCEDURE chiudi (p_id IN NUMBER);
    FUNCTION totale (p_cliente NUMBER) RETURN NUMBER;
END vendite_pkg;
/

CREATE OR REPLACE PACKAGE BODY vendite_pkg AS
    PROCEDURE chiudi (p_id IN NUMBER) IS
    BEGIN
        UPDATE ordini SET stato = 'chiuso' WHERE id = p_id;
    END chiudi;

    FUNCTION totale (p_cliente NUMBER) RETURN NUMBER IS
        v NUMBER;
    BEGIN
        SELECT SUM(totale) INTO v FROM ordini WHERE cliente_id = p_cliente;
        RETURN NVL(v, 0);
    END totale;
END vendite_pkg;
/

CREATE OR REPLACE PROCEDURE pulisci (p_giorni IN NUMBER DEFAULT 30) AS
BEGIN
    DELETE FROM log_eventi WHERE data < SYSDATE - p_giorni;
    COMMIT;
END;
/

CREATE OR REPLACE TRIGGER ordini_bi
BEFORE INSERT ON ordini
FOR EACH ROW
BEGIN
    :NEW.creato_il := SYSDATE;
END;
/

BEGIN
    pulisci(7);
END;
/
