package deer.client.platform;

import java.util.Locale;

/** Architettura del processore su cui gira la JVM. */
public enum Architecture {
    X64, ARM64, OTHER;

    /** L'architettura corrente, da {@code os.arch}. */
    public static Architecture current() {
        return fromName(System.getProperty("os.arch", ""));
    }

    static Architecture fromName(String arch) {
        return switch (arch.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64", "x64" -> X64;
            case "aarch64", "arm64" -> ARM64;
            default -> OTHER;
        };
    }
}
