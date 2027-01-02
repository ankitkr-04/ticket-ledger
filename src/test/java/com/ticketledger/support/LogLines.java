package com.ticketledger.support;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;

import com.ticketledger.service.context.LogId;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;

/** Collects what all threads write while it is open. Each statement to the database is a line too. */
public final class LogLines extends AppenderBase<ILoggingEvent> implements AutoCloseable {

    private static final List<String> STATEMENTS =
            List.of("org.hibernate.SQL", "org.springframework.jdbc.core.JdbcTemplate");

    private final List<Line> lines = new CopyOnWriteArrayList<>();
    private final LoggingSystem levels = LoggingSystem.get(LogLines.class.getClassLoader());

    /** @param id empty if the line has none */
    public record Line(String thread, String id, String text) {}

    public LogLines() {
        start();
        for (String name : STATEMENTS) {
            logger(name).setAdditive(false); // Otherwise they fill the console.
            logger(name).addAppender(this);
            levels.setLogLevel(name, LogLevel.DEBUG);
        }
    }

    public List<Line> ofThreads(String prefix) {
        return all().filter(line -> line.thread().startsWith(prefix)).toList();
    }

    public List<Line> withId(String id) {
        return all().filter(line -> line.id().equals(id)).toList();
    }

    private Stream<Line> all() {
        return lines.stream();
    }

    @Override
    protected void append(ILoggingEvent event) {
        Map<String, String> context = event.getMDCPropertyMap();
        lines.add(new Line(event.getThreadName(), context.getOrDefault(LogId.KEY, ""), event.getFormattedMessage()));
    }

    @Override
    public void close() {
        for (String name : STATEMENTS) {
            levels.setLogLevel(name, null);
            logger(name).detachAppender(this);
            logger(name).setAdditive(true);
        }
        stop();
    }

    private static Logger logger(String name) {
        return (Logger) LoggerFactory.getLogger(name);
    }
}
