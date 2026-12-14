package io.github.clickyotter.orcawrist.bridge;

// Accessed only from the main thread. Test results live for this process only.
final class BridgeStatus {
    static int message = R.string.status_stopped;
    static boolean active;
    static int lastCode;
    static long count;
    static long answeredAt;
    static Runnable observer;

    private BridgeStatus() {}

    static void set(int message, boolean active) {
        if (message == R.string.status_starting && !BridgeStatus.active) {
            lastCode = 0;
            count = 0;
            answeredAt = 0;
        }
        BridgeStatus.message = message;
        BridgeStatus.active = active;
        render();
    }

    static void answered(int code) {
        lastCode = code;
        count++;
        answeredAt = System.currentTimeMillis();
        render();
    }

    private static void render() {
        if (observer != null) observer.run();
    }
}
