package deer.client.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DetectionTest {
    @Test
    void riconosceISistemiOperativi() {
        assertEquals(OperatingSystem.WINDOWS, OperatingSystem.fromName("Windows 11"));
        assertEquals(OperatingSystem.MACOS, OperatingSystem.fromName("Mac OS X"));
        assertEquals(OperatingSystem.LINUX, OperatingSystem.fromName("Linux"));
        assertEquals(OperatingSystem.OTHER, OperatingSystem.fromName("FreeBSD"));
    }

    @Test
    void riconosceLeArchitetture() {
        assertEquals(Architecture.X64, Architecture.fromName("amd64"));
        assertEquals(Architecture.X64, Architecture.fromName("x86_64"));
        assertEquals(Architecture.ARM64, Architecture.fromName("aarch64"));
        assertEquals(Architecture.OTHER, Architecture.fromName("riscv64"));
    }
}
