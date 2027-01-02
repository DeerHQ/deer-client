package deer.client.db.admin;

/**
 * Un file di dati, di log o temporaneo, con il contenitore a cui appartiene
 * (tablespace o gruppo di file).
 *
 * @param container il tablespace o il gruppo di file; {@code LOG} per il log
 * @param name il nome con cui il server lo modifica
 * @param path dove sta sul server
 * @param kind che cosa contiene
 * @param sizeBytes la dimensione attuale
 * @param freeBytes lo spazio libero dentro il file, -1 se non si sa
 * @param autogrow vero se cresce da sé
 * @param growth di quanto cresce: byte, o percentuale se {@code percent}
 * @param percent vero se la crescita è in percentuale
 * @param maxBytes il massimo, -1 se senza limite
 * @param state lo stato dichiarato dal server
 */
public record SpaceFile(String container, String name, String path, Kind kind, long sizeBytes, long freeBytes,
        boolean autogrow, long growth, boolean percent, long maxBytes, String state) {
    /** Che cosa contiene un file. */
    public enum Kind {
        /** Dati. */
        DATA,
        /** Log delle transazioni. */
        LOG,
        /** Spazio temporaneo. */
        TEMP,
        /** Undo. */
        UNDO,
        /** Cartella FILESTREAM. */
        FILESTREAM,
        /** Tabelle in memoria. */
        MEMORY
    }

    /** I byte occupati di ogni contenitore di dati: il log e il temporaneo vanno e vengono. */
    public static java.util.Map<String, Long> usedByContainer(java.util.List<SpaceFile> files) {
        return files.stream().filter(f -> f.kind() == Kind.DATA && f.usedBytes() >= 0)
                .collect(java.util.stream.Collectors.groupingBy(SpaceFile::container, java.util.LinkedHashMap::new,
                        java.util.stream.Collectors.summingLong(SpaceFile::usedBytes)));
    }

    /** I byte occupati, -1 se non si sanno. */
    public long usedBytes() {
        return freeBytes < 0 ? -1 : sizeBytes - freeBytes;
    }

    /** Fin dove può arrivare senza intervenire: -1 se senza limite. */
    public long capacityBytes() {
        if (!autogrow) {
            return sizeBytes;
        }
        return maxBytes < 0 ? -1 : Math.max(maxBytes, sizeBytes);
    }
}
