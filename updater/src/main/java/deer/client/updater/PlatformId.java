package deer.client.updater;

import deer.client.platform.Architecture;
import deer.client.platform.OperatingSystem;
import java.util.List;
import java.util.Optional;

/**
 * Le piattaforme per cui si pubblicano pacchetti, con il nome usato nel
 * manifesto ({@code linux-x64}, {@code macos-aarch64}…). Windows ARM64 usa la
 * build x64 in emulazione (ADR 0004), che si presenta alla JVM come x64.
 */
public enum PlatformId {
    LINUX_X64("linux-x64", OperatingSystem.LINUX),
    LINUX_AARCH64("linux-aarch64", OperatingSystem.LINUX),
    MACOS_X64("macos-x64", OperatingSystem.MACOS),
    MACOS_AARCH64("macos-aarch64", OperatingSystem.MACOS),
    WINDOWS_X64("windows-x64", OperatingSystem.WINDOWS);

    private final String id;
    private final OperatingSystem os;

    PlatformId(String id, OperatingSystem os) {
        this.id = id;
        this.os = os;
    }

    /** Il nome nel manifesto. */
    public String id() {
        return id;
    }

    /** Il sistema operativo. */
    public OperatingSystem os() {
        return os;
    }

    /** La piattaforma su cui gira il client, se ha pacchetti. */
    public static Optional<PlatformId> current() {
        return of(OperatingSystem.current(), Architecture.current());
    }

    /** La piattaforma di un sistema e di un'architettura, se ha pacchetti. */
    public static Optional<PlatformId> of(OperatingSystem os, Architecture arch) {
        return switch (os) {
            case LINUX -> arch == Architecture.X64 ? Optional.of(LINUX_X64)
                    : arch == Architecture.ARM64 ? Optional.of(LINUX_AARCH64) : Optional.empty();
            case MACOS -> arch == Architecture.X64 ? Optional.of(MACOS_X64)
                    : arch == Architecture.ARM64 ? Optional.of(MACOS_AARCH64) : Optional.empty();
            case WINDOWS -> arch == Architecture.X64 ? Optional.of(WINDOWS_X64) : Optional.empty();
            case OTHER -> Optional.empty();
        };
    }

    /** La piattaforma con questo nome del manifesto. */
    public static Optional<PlatformId> byId(String id) {
        return List.of(values()).stream().filter(p -> p.id.equals(id)).findFirst();
    }

    @Override
    public String toString() {
        return id;
    }
}
