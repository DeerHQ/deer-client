package deer.client.app.shell;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;
import java.time.Instant;

/**
 * Il collegamento tra logback e {@link ErrorLog}: ogni evento di livello
 * {@code WARN} o più alto entra nell'elenco della sessione. Si dichiara in
 * {@code logback.xml}.
 */
public final class ErrorLogAppender extends AppenderBase<ILoggingEvent> {
    @Override
    protected void append(ILoggingEvent e) {
        if (!e.getLevel().isGreaterOrEqual(Level.WARN)) {
            return;
        }
        IThrowableProxy t = e.getThrowableProxy();
        ErrorLog.add(new ErrorLog.Event(Instant.ofEpochMilli(e.getTimeStamp()), e.getLevel().toString(),
                e.getLoggerName(), e.getThreadName(), e.getFormattedMessage(),
                t == null ? "" : ThrowableProxyUtil.asString(t)));
    }
}
