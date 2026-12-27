package deer.client.updater;

import java.time.LocalDate;

/**
 * Un aggiornamento trovato in un manifesto con firma valida.
 *
 * @param current la versione installata
 * @param version la versione nuova
 * @param date la data di rilascio
 * @param notes le note di rilascio
 * @param platform la piattaforma del pacchetto
 * @param kind portatile o installer
 * @param entry il pacchetto: indirizzo, dimensione e SHA-256 firmati
 */
public record Update(Version current, Version version, LocalDate date, String notes, PlatformId platform,
        PackageKind kind, Manifest.PackageEntry entry) {}
