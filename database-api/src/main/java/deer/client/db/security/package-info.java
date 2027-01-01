/**
 * Cifratura dei database, chiavi e certificati. Il contratto è
 * {@link deer.client.db.security.KeyVault}, che un plugin restituisce da
 * {@link deer.client.db.DatabasePlugin#keyVault()}; l'SQL sta nei driver.
 */
package deer.client.db.security;
