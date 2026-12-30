package org.tavall.logging;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.tavall.logging.style.LogColor;
import org.tavall.logging.style.LogColors;
import org.tavall.logging.style.LogText;

import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@ResourceLock(Resources.SYSTEM_OUT)
final class LogTest {

    @Test
    void stringMessagesReachTheConsoleInOrderWithSeverityAndAnsiStyling() throws InterruptedException {
        List<String> lines = consoleLines(() -> {
            Log.success("saved");
            Log.info("%cyan%ready%reset%");
            Log.warn("retrying");
            Log.error("failed");
            Log.critical("offline");
        });

        assertEquals(List.of(
                line(LogColors.GREEN, "SUCCESS", "saved"),
                line(LogColors.WHITE, "INFO", LogColors.CYAN + "ready" + LogColors.RESET),
                line(LogColors.YELLOW, "WARN", "retrying"),
                errorLine("failed"),
                line(LogColors.WHITE, "CRITICAL", LogColors.BG_RED + "offline" + LogColors.RESET)
        ), lines);
    }

    @Test
    void styledMessagesKeepTheirAnsiSegmentsAtEverySeverity() throws InterruptedException {
        LogText text = Log.text().append(LogColor.BLUE, "service");
        String styled = LogColors.BLUE + "service" + LogColors.RESET;
        List<String> lines = consoleLines(() -> {
            Log.success(text);
            Log.info(text);
            Log.warn(text);
            Log.error(text);
            Log.critical(text);
        });

        assertEquals(List.of(
                line(LogColors.GREEN, "SUCCESS", styled),
                line(LogColors.WHITE, "INFO", styled),
                line(LogColors.YELLOW, "WARN", styled),
                errorLine(styled),
                line(LogColors.WHITE, "CRITICAL", LogColors.BG_RED + styled + LogColors.RESET)
        ), lines);
    }

    @Test
    void knownFailureCanLogFixedContextWithoutPrintingTheRawException() throws InterruptedException {
        List<String> lines = consoleLines(() -> {
            try {
                throw new IllegalStateException("private upstream detail");
            } catch (IllegalStateException failure) {
                Log.warn("Account authority is unavailable.");
            }
        });

        assertEquals(List.of(line(LogColors.YELLOW, "WARN", "Account authority is unavailable.")), lines);
    }

    @Test
    void nullExceptionProducesASingleDiagnostic() throws InterruptedException {
        assertEquals(List.of(errorLine("Exception: No exception to log, is it null? ")),
                consoleLines(() -> Log.exception(null)));
    }

    @Test
    void nestedCauseReportOmitsTheDeepestCause() throws InterruptedException {
        Throwable root = new IllegalStateException("deepest cause");
        Throwable intermediate = new IllegalArgumentException("intermediate cause", root);
        Throwable failure = new RuntimeException("operation failed", intermediate);
        intermediate.setStackTrace(new StackTraceElement[]{
                new StackTraceElement("org.tavall.example.Service", "load", "Service.java", 24)
        });
        failure.setStackTrace(new StackTraceElement[0]);

        assertEquals(List.of(
                errorLine("Exception: java.lang.RuntimeException: operation failed"),
                errorLine("Cause chain:"),
                errorLine("  -> java.lang.IllegalArgumentException: intermediate cause at "
                        + "org.tavall.example.Service.load(Service.java:24)"),
                errorLine("App stack:")
        ), consoleLines(() -> Log.exception(failure)));
    }

    @Test
    void exceptionReportSelectsAndLimitsApplicationFrames() throws InterruptedException {
        Throwable failure = new RuntimeException("failed");
        StackTraceElement[] stack = new StackTraceElement[10];
        stack[0] = new StackTraceElement("external.Library", "invoke", "Library.java", 1);
        List<String> expected = new ArrayList<>(List.of(
                errorLine("Exception: java.lang.RuntimeException: failed"),
                errorLine("Source: org.tavall.example.Service.run(Service.java:1)"),
                errorLine("App stack:")
        ));
        for (int index = 1; index < stack.length; index++) {
            stack[index] = new StackTraceElement("org.tavall.example.Service", "run", "Service.java", index);
        }
        for (int line = 1; line <= 8; line++) {
            expected.add(errorLine("  at org.tavall.example.Service.run(Service.java:" + line + ")"));
        }
        failure.setStackTrace(stack);

        assertEquals(expected, consoleLines(() -> Log.exception(failure)));
    }

    private static String errorLine(String message) {
        return line(LogColors.RED, "ERROR", message);
    }

    private static String line(String color, String severity, String message) {
        return color + "[" + severity + "]  " + message + LogColors.RESET;
    }

    private static List<String> consoleLines(Runnable logMessages) throws InterruptedException {
        PrintStream original = System.out;
        List<String> lines = new ArrayList<>();
        String end = line(LogColors.WHITE, "INFO", "End of LogTest capture");
        try (RecordingConsole console = new RecordingConsole()) {
            System.setOut(console);
            try {
                logMessages.run();
                // The logger's FIFO puts this marker after every line emitted by the call.
                Log.info("End of LogTest capture");
                while (true) {
                    String emitted = console.lines.poll(5, TimeUnit.SECONDS);
                    assertNotNull(emitted, "Logger did not drain the console output");
                    if (end.equals(emitted)) {
                        return lines;
                    }
                    lines.add(emitted);
                }
            } finally {
                System.setOut(original);
            }
        }
    }

    private static final class RecordingConsole extends PrintStream {
        private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();

        private RecordingConsole() {
            super(OutputStream.nullOutputStream());
        }

        @Override
        public void println(String line) {
            lines.add(line);
        }
    }
}
