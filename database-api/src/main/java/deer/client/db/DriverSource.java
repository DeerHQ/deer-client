package deer.client.db;

/** Da dove arriva la classe del driver JDBC. */
public sealed interface DriverSource {

    /** Il driver che il driver JDBC registra con {@link java.sql.Driver}. */
    String driverClass();

    /** Distribuito con l'applicazione. */
    record Bundled(String driverClass) implements DriverSource {}

    /** Scaricato su richiesta e caricato in un class loader isolato. */
    record Download(MavenArtifact artifact, String driverClass) implements DriverSource {}

    /**
     * JAR scelti dall'utente sul proprio disco (driver personalizzato),
     * caricati in un class loader isolato come quelli scaricati.
     *
     * @param jars percorsi dei file JAR
     * @param driverClass la classe che implementa {@link java.sql.Driver}
     */
    record LocalJars(java.util.List<String> jars, String driverClass) implements DriverSource {
        public LocalJars {
            jars = jars == null ? java.util.List.of() : java.util.List.copyOf(jars);
            driverClass = driverClass == null ? "" : driverClass.strip();
        }
    }
}
