import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class ScheduledJobSample {
    private static final String SERVICE = "java-scheduled-job-sample";
    private static final String JOB = "inventory-reconcile-demo";
    private static final String USAGE = "用法：java ScheduledJobSample [执行次数] [间隔毫秒]";
    private static final int DEFAULT_RUNS = 6;
    private static final int DEFAULT_INTERVAL_MS = 500;
    private static final int SCENARIO_COUNT = 3;
    private static final int NORMAL_WORK_MS = 25;
    private static final int SLOW_WORK_MS = 1_200;
    private static final int STOP_WAIT_MS = 2_000;
    private static final int RUNTIME_ERROR = 1;
    private static final int ARGUMENT_ERROR = 2;

    private ScheduledJobSample() {
    }

    public static void main(String[] args) {
        if (args.length == 1 && "--help".equals(args[0])) {
            System.out.println(USAGE);
            return;
        }
        try {
            if (args.length > 2) {
                throw new IllegalArgumentException("最多接受两个参数");
            }
            int runs = positiveArg(args, 0, DEFAULT_RUNS, "执行次数");
            int intervalMs = positiveArg(args, 1, DEFAULT_INTERVAL_MS, "间隔毫秒");
            scheduleRuns(runs, intervalMs);
        } catch (IllegalArgumentException exception) {
            System.err.println(exception.getMessage());
            System.err.println(USAGE);
            System.exit(ARGUMENT_ERROR);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            System.err.println("调度线程已中断");
            System.exit(RUNTIME_ERROR);
        } catch (ExecutionException exception) {
            System.err.println("样例执行异常：" + exception.getCause());
            System.exit(RUNTIME_ERROR);
        }
    }

    private static int positiveArg(String[] args, int index, int fallback, String label) {
        if (index >= args.length) {
            return fallback;
        }
        int value;
        try {
            value = Integer.parseInt(args[index]);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(label + "必须是 1 到 " + Integer.MAX_VALUE + " 的整数", exception);
        }
        if (value <= 0) {
            throw new IllegalArgumentException(label + "必须大于 0");
        }
        return value;
    }

    private static void scheduleRuns(int runs, int intervalMs) throws InterruptedException, ExecutionException {
        ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1);
        // 信号停止时取消还在等待间隔的任务，仅给正在运行的任务留出收尾时间。
        worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> stop(worker), "scheduled-job-stop"));
            for (int index = 0; index < runs; index++) {
                int sequence = index + 1;
                int delayMs = index == 0 ? 0 : intervalMs;
                worker.schedule(() -> {
                    runJob(sequence);
                    return null;
                }, delayMs, TimeUnit.MILLISECONDS).get();
            }
        } catch (CancellationException | RejectedExecutionException exception) {
            if (!worker.isShutdown()) {
                throw exception;
            }
        } finally {
            worker.shutdownNow();
        }
    }

    private static void stop(ScheduledExecutorService worker) {
        worker.shutdown();
        try {
            worker.awaitTermination(STOP_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static void runJob(int sequence) throws InterruptedException {
        String executionId = "job-run-" + UUID.randomUUID();
        log(sequence, executionId, Event.STARTED, null);
        long startedNanos = System.nanoTime();
        Event event;
        try {
            event = simulateWork(sequence);
        } catch (TimeoutException exception) {
            event = Event.FAILED;
        }
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        log(sequence, executionId, event, durationMs);
    }

    private static Event simulateWork(int sequence) throws InterruptedException, TimeoutException {
        switch ((sequence - 1) % SCENARIO_COUNT) {
            case 0:
                Thread.sleep(NORMAL_WORK_MS);
                return Event.NORMAL;
            case 1:
                Thread.sleep(SLOW_WORK_MS);
                return Event.SLOW;
            default:
                throw new TimeoutException(Event.FAILED.message);
        }
    }

    private static void log(int sequence, String executionId, Event event, Long durationMs) {
        // 字符串值只来自固定文案、时间和程序生成的 ID，不拼接外部输入。
        System.out.printf(Locale.ROOT,
                "{\"@timestamp\":\"%s\",\"service\":\"%s\",\"job\":\"%s\",\"executionId\":\"%s\","
                        + "\"sequence\":%d,\"event\":\"%s\",\"level\":\"%s\",\"durationMs\":%s,"
                        + "\"synthetic\":true,\"message\":\"%s\"}%n",
                Instant.now(), SERVICE, JOB, executionId, sequence, event, event.level, durationMs, event.message);
    }

    private enum Event {
        STARTED("INFO", "synthetic scheduled job started"),
        NORMAL("INFO", "synthetic scheduled job completed"),
        SLOW("WARN", "synthetic scheduled job completed slowly"),
        FAILED("ERROR", "synthetic scheduled job timeout");

        private final String level;
        private final String message;

        Event(String level, String message) {
            this.level = level;
            this.message = message;
        }
    }
}
