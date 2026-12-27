package deer.client.app;

import com.sun.glass.ui.Timer;
import java.util.concurrent.locks.LockSupport;

/**
 * Il timer dei fotogrammi di JavaFX su Windows, rifatto su un altro sistema: un colpo ogni {@code periodo} ms
 * esatti, senza recuperare lo schermo. Quello di GTK batte a 16,7 ms e nasconde il difetto. Con
 * {@code scripts/finto-schermo.c}, che ferma il disegno al ritmo di uno schermo,
 * rifà su Linux i fotogrammi saltati su Windows.
 */
final class TimerDiWindows extends Timer {
    private volatile Thread beat;
    private final Runnable run;

    TimerDiWindows(Runnable run) {
        super(run);
        this.run = run;
    }

    @Override
    protected long _start(Runnable ignored) {
        throw new UnsupportedOperationException();
    }

    @Override
    protected long _start(Runnable ignored, int period) {
        Thread t = new Thread(() -> {
            long next = System.nanoTime();
            while (beat == Thread.currentThread()) {
                next += period * 1_000_000L;
                for (long left; (left = next - System.nanoTime()) > 0; ) {
                    LockSupport.parkNanos(left);
                }
                run.run();
            }
        }, "timer-di-windows");
        t.setDaemon(true);
        t.setPriority(Thread.MAX_PRIORITY);
        beat = t;
        t.start();
        return 1;
    }

    @Override
    protected void _stop(long timer) {
        beat = null;
    }

    // Come WinTimer: non si ferma mai, e non prende il lucchetto di stop().
    @Override
    protected void _pause(long timer) {}

    @Override
    protected void _resume(long timer) {}

    @Override
    public void pause() {}

    @Override
    public void resume() {}
}
