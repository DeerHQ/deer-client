package deer.client.platform;

import java.util.Locale;

/** Sistema operativo su cui gira il client. */
public enum OperatingSystem {
    WINDOWS, MACOS, LINUX, OTHER;

    /** Il sistema corrente, da {@code os.name}. */
    public static OperatingSystem current() {
        return fromName(System.getProperty("os.name", ""));
    }

    static OperatingSystem fromName(String osName) {
        String name = osName.toLowerCase(Locale.ROOT);
        if (name.startsWith("windows")) {
            return WINDOWS;
        }
        if (name.startsWith("mac") || name.contains("darwin")) {
            return MACOS;
        }
        if (name.contains("linux")) {
            return LINUX;
        }
        return OTHER;
    }
}
