package ru.knmiko.tg.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Тонкая обёртка над логгером сервера с поддержкой §-цветов в консоли. */
public final class Log {
    private static final Logger LOGGER = LoggerFactory.getLogger("KnMikoTG");

    private Log() {
    }

    public static void info(String fmt, Object... args) {
        LOGGER.info(format(fmt, args));
    }

    public static void warn(String fmt, Object... args) {
        LOGGER.warn(format(fmt, args));
    }

    public static void error(String fmt, Object... args) {
        LOGGER.error(format(fmt, args));
    }

    private static String format(String fmt, Object... args) {
        try {
            return String.format(fmt, args);
        } catch (RuntimeException e) {
            return fmt;
        }
    }
}
