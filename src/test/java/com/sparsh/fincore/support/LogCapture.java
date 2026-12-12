package com.sparsh.fincore.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.slf4j.LoggerFactory;

/**
 * Collects everything the whole application logs (it listens on the root logger, so Spring, Tomcat and
 * Hibernate are included, not only our own classes). Used to prove that bad client input writes no ERROR
 * line and no stack trace. Open it after the test's set-up and close it when the test ends.
 */
public final class LogCapture implements AutoCloseable {

    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    public LogCapture() {
        appender.start();
        root.addAppender(appender);
    }

    /** A copy, because other threads may still be logging. */
    public List<ILoggingEvent> events() {
        return List.copyOf(appender.list);
    }

    public List<ILoggingEvent> errors() {
        return events().stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.ERROR)).toList();
    }

    /** Events at any level that carry an exception, which is what prints a stack trace. */
    public List<ILoggingEvent> withStackTrace() {
        return events().stream().filter(e -> e.getThrowableProxy() != null).toList();
    }

    /** Every formatted message, for checking that nothing a client sent was written to the log. */
    public List<String> messages() {
        return events().stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    public void clear() {
        appender.list.clear();
    }

    @Override
    public void close() {
        root.detachAppender(appender);
        appender.stop();
    }
}
