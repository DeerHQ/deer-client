package deer.client.db;

/**
 * Una funzione che c'è solo da una certa versione.
 *
 * @param name il costrutto, come lo scrive il motore
 * @param regex come si riconosce nel DDL, fuori da stringhe, commenti e nomi tra virgolette
 */
public record VersionFeature(String name, String regex, VersionTarget since) {}
