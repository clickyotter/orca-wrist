package io.github.clickyotter.orcawrist.protocol;

import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.UUID;

/** Synthetic BLE round trip only. Correlation is not authentication. */
public final class Probe {
    public static final UUID SERVICE = UUID.fromString("6ac4d4bf-2e77-4517-a65a-f163fb109159");
    public static final UUID EXCHANGE = UUID.fromString("18f83668-99c6-41eb-812c-291a0275c94b");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int REQUEST_SIZE = 16;
    private static final byte REQUEST = 0x11;
    private static final byte RESPONSE = 0x12;

    private Probe() {}

    public static byte[] request() {
        byte[] packet = new byte[REQUEST_SIZE];
        RANDOM.nextBytes(packet);
        packet[0] = REQUEST;
        return packet;
    }

    public static byte[] reply(byte[] request, int code) {
        checkRequest(request);
        checkCode(code);
        // 1 type + 15 random bytes + 4 code bytes fits an unnegotiated ATT payload.
        return ByteBuffer.allocate(REQUEST_SIZE + 4).put(request).put(0, RESPONSE).putInt(code).array();
    }

    public static int readCode(byte[] request, byte[] response) {
        checkRequest(request);
        if (response == null || response.length != REQUEST_SIZE + 4 || response[0] != RESPONSE) {
            throw new IllegalArgumentException("Invalid response");
        }
        for (int i = 1; i < REQUEST_SIZE; i++) {
            if (request[i] != response[i]) throw new IllegalArgumentException("Mismatched response");
        }
        int code = ByteBuffer.wrap(response).getInt(REQUEST_SIZE);
        checkCode(code);
        return code;
    }

    public static String format(int code) {
        checkCode(code);
        return String.format(Locale.ROOT, "%06d", code);
    }

    private static void checkRequest(byte[] packet) {
        if (packet == null || packet.length != REQUEST_SIZE || packet[0] != REQUEST) {
            throw new IllegalArgumentException("Invalid request");
        }
    }

    private static void checkCode(int code) {
        if (code < 0 || code > 999999) throw new IllegalArgumentException("Invalid code");
    }
}
