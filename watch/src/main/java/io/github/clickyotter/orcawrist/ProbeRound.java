package io.github.clickyotter.orcawrist;

final class ProbeRound {
    enum Phase { SCANNING, CONNECTING, DISCOVERING, WRITING, READING, FINISHED }

    private final long startedAtMs;
    private final long timeoutMs;
    private Phase phase = Phase.SCANNING;

    ProbeRound(long startedAtMs, long timeoutMs) {
        this.startedAtMs = startedAtMs;
        this.timeoutMs = timeoutMs;
    }

    Phase phase() {
        return phase;
    }

    long elapsed(long nowMs) {
        return nowMs - startedAtMs;
    }

    boolean expired(long nowMs) {
        return elapsed(nowMs) >= timeoutMs;
    }

    boolean advance(Phase expected, long nowMs) {
        if (phase != expected || expired(nowMs)) {
            return false;
        }
        phase = switch (phase) {
            case SCANNING -> Phase.CONNECTING;
            case CONNECTING -> Phase.DISCOVERING;
            case DISCOVERING -> Phase.WRITING;
            case WRITING -> Phase.READING;
            case READING -> Phase.FINISHED;
            case FINISHED -> Phase.FINISHED;
        };
        return expected != Phase.FINISHED;
    }

    void finish() {
        phase = Phase.FINISHED;
    }
}
