package deer.client.db.restore;

/**
 * Un file contenuto in un backup (o di un database).
 *
 * @param logical nome logico
 * @param physical percorso visto dal server
 * @param log vero per un file di log
 * @param filegroup gruppo di file, vuoto per il log
 * @param size byte occupati dopo il ripristino
 */
public record BackupFileInfo(String logical, String physical, boolean log, String filegroup, long size) {}
