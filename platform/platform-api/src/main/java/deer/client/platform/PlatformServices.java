package deer.client.platform;

/**
 * I servizi del sistema operativo, raccolti in un punto: è l'unico oggetto che
 * il resto dell'applicazione riceve per parlare con il sistema.
 */
public record PlatformServices(
        OperatingSystem os,
        Architecture architecture,
        AppDirectories directories,
        CredentialStore credentials,
        DesktopIntegration desktop) {}
