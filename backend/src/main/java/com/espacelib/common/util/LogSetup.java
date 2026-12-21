package com.espacelib.common.util;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.logging.ConsoleHandler;
import java.util.logging.Formatter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** One-line console logging that shows the thread name (useful to see concurrency). */
public final class LogSetup {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    private LogSetup() {}

    public static void init(String peerName) {
        Logger root = Logger.getLogger("");
        for (java.util.logging.Handler h : root.getHandlers()) root.removeHandler(h);
        ConsoleHandler h = new ConsoleHandler();
        h.setLevel(Level.ALL);
        h.setFormatter(new Formatter() {
            @Override
            public String format(LogRecord r) {
                String logger = r.getLoggerName() == null ? "" : r.getLoggerName();
                int dot = logger.lastIndexOf('.');
                String shortName = dot >= 0 ? logger.substring(dot + 1) : logger;
                StringBuilder sb = new StringBuilder();
                sb.append(LocalTime.now().format(TIME)).append(' ')
                  .append('[').append(peerName).append("] ")
                  .append(String.format("%-7s", r.getLevel().getName())).append(' ')
                  .append('[').append(Thread.currentThread().getName()).append("] ")
                  .append(shortName).append(": ")
                  .append(formatMessage(r)).append('\n');
                if (r.getThrown() != null) {
                    sb.append("    ").append(r.getThrown()).append('\n');
                }
                return sb.toString();
            }
        });
        root.addHandler(h);
        root.setLevel(Level.INFO);
        // JacORB and the MongoDB driver are chatty; keep them at WARNING.
        Logger.getLogger("org.jacorb").setLevel(Level.WARNING);
        Logger.getLogger("jacorb").setLevel(Level.WARNING);
        Logger.getLogger("org.mongodb").setLevel(Level.WARNING);
    }
}
