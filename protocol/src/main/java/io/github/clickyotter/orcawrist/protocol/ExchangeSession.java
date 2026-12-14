package io.github.clickyotter.orcawrist.protocol;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.IntSupplier;

public final class ExchangeSession {
    // shortcut: bound per-link history, revisit when tests need more probes without reconnecting.
    static final int MAX_REQUESTS = 1024;

    public enum Status { SUCCESS, INVALID_OFFSET, NOT_SUPPORTED, INVALID_REQUEST, NOT_READY, FULL }

    public interface Responder {
        boolean send(Status status, byte[] value);
    }

    private final IntSupplier codes;
    private final BiFunction<byte[], Integer, byte[]> reply;
    private final Map<ByteBuffer, Reply> replies = new HashMap<>();
    private Reply selected;

    public ExchangeSession(IntSupplier codes) {
        this(codes, Probe::reply);
    }

    ExchangeSession(IntSupplier codes, BiFunction<byte[], Integer, byte[]> reply) {
        this.codes = codes;
        this.reply = reply;
    }

    public void write(boolean prepared, boolean responseNeeded, int offset, byte[] request,
                      Responder responder) {
        if (!responseNeeded) return;
        if (prepared) {
            responder.send(Status.NOT_SUPPORTED, null);
            return;
        }
        if (offset != 0) {
            responder.send(Status.INVALID_OFFSET, null);
            return;
        }
        if (request == null) {
            responder.send(Status.INVALID_REQUEST, null);
            return;
        }

        ByteBuffer key = ByteBuffer.wrap(request);
        Reply candidate = replies.get(key);
        if (candidate == null) {
            if (replies.size() >= MAX_REQUESTS) {
                responder.send(Status.FULL, null);
                return;
            }
            int code = codes.getAsInt();
            try {
                candidate = new Reply(code, reply.apply(request, code));
            } catch (IllegalArgumentException invalid) {
                responder.send(Status.INVALID_REQUEST, null);
                return;
            }
        }
        if (responder.send(Status.SUCCESS, null)) {
            replies.putIfAbsent(ByteBuffer.wrap(request.clone()), candidate);
            selected = candidate;
        }
    }

    public Integer read(int offset, Responder responder) {
        if (offset != 0) {
            responder.send(Status.INVALID_OFFSET, null);
            return null;
        }
        if (selected == null) {
            responder.send(Status.NOT_READY, null);
            return null;
        }
        if (responder.send(Status.SUCCESS, selected.value) && !selected.answered) {
            selected.answered = true;
            return selected.code;
        }
        return null;
    }

    private static final class Reply {
        final int code;
        final byte[] value;
        boolean answered;

        Reply(int code, byte[] value) {
            this.code = code;
            this.value = value;
        }
    }
}
