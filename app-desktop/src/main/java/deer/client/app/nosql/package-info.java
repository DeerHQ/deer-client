/**
 * Gli spazi di lavoro dei motori non SQL (ADR 0026): archivi di documenti e
 * archivi chiave-valore, aperti dal navigator in una scheda loro. Non
 * nominano nessun motore: parlano con {@link deer.client.db.nosql.DocumentStore}
 * e {@link deer.client.db.nosql.KeyValueStore}.
 */
package deer.client.app.nosql;
