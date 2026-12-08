package com.featureiq.util;

import java.util.logging.ConsoleHandler;
import java.util.logging.Formatter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Centralized logging utility for FeatureIQ backend, serial bridge, JDBC, and dashboard.
 */
public final class FeatureIQLogger {

    private static volatile boolean initialized = false;

    private FeatureIQLogger() {
    }

    public static synchronized Logger getLogger(Class<?> clazz) {
        if (!initialized) {
            Logger root = Logger.getLogger("com.featureiq");
            root.setUseParentHandlers(false);
            ConsoleHandler handler = new ConsoleHandler();
            handler.setLevel(Level.ALL);
            handler.setFormatter(new Formatter() {
                @Override
                public String format(LogRecord record) {
                    return String.format("%1$tF %1$tT [%2$s] %3$s - %4$s%n",
                            record.getMillis(),
                            record.getLevel().getName(),
                            record.getLoggerName(),
                            formatMessage(record));
                }
            });
            root.addHandler(handler);
            root.setLevel(Level.INFO);
            initialized = true;
        }
        return Logger.getLogger(clazz.getName());
    }
}
