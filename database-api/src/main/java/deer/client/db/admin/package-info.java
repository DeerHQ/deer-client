/**
 * Amministrazione del database: utenti e ruoli, privilegi, manutenzione,
 * partizioni, oggetti del server, analisi degli indici e query lente. Il
 * contratto è {@link deer.client.db.admin.AdminDialect}, che un plugin
 * restituisce da {@link deer.client.db.DatabasePlugin#admin()}; tutto l'SQL
 * dei motori sta nei driver.
 */
package deer.client.db.admin;
