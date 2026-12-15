package com.kjhaveri.scheduler.application;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Captures the lines {@link RunService} logs while attached. */
final class LogCapture {

    private final Logger logger = (Logger) LoggerFactory.getLogger(RunService.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    static LogCapture attach() {
        LogCapture capture = new LogCapture();
        capture.appender.start();
        capture.logger.addAppender(capture.appender);
        return capture;
    }

    void detach() {
        logger.detachAppender(appender);
    }

    List<String> lines() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }
}
