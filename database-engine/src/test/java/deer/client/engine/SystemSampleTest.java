package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SystemSampleTest {
    @Test
    void leggeCpuMemoriaDischiERete() {
        SystemSample s = SystemSample.parse("""
                 r  b   swpd   free   buff  cache   si   so    bi    bo   in   cs us sy id wa st
                 1  0      0    100     10    200    0    0     1     1   10   10  5  5 90  0  0
                Mem:           1000         250         500
                Swap:             0           0           0
                    lo: 9 0 0 0 0 0 0 0 9 0 0 0 0 0 0 0
                  eth0: 100 1 0 0 0 0 0 0 50 1 0 0 0 0 0 0
                /dev/sda1        40G   30G   10G  75% /
                """);
        assertEquals(10, s.cpu());
        assertEquals(25, s.memory());
        assertEquals(75, s.disk());
        assertEquals(100, s.received());
        assertEquals(50, s.sent());
    }
}
