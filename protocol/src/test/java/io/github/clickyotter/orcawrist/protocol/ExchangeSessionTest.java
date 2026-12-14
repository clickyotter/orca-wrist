package io.github.clickyotter.orcawrist.protocol;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public final class ExchangeSessionTest {
    private final AtomicInteger codes = new AtomicInteger(12);

    @Test public void retransmissionReusesOriginalReplyEvenAfterAnotherRequest() {
        ExchangeSession session = connection();
        Peer peer = new Peer();
        byte[] first = {1};
        session.write(false, true, 0, first, peer);
        first[0] = 7;
        assertEquals(Integer.valueOf(12), session.read(0, peer));
        assertArrayEquals(new byte[]{1, 12}, peer.value);

        session.write(false, true, 0, new byte[]{2}, peer);
        assertEquals(Integer.valueOf(13), session.read(0, peer));
        session.write(false, true, 0, new byte[]{1}, peer);
        assertNull(session.read(0, peer));
        assertArrayEquals(new byte[]{1, 12}, peer.value);
        assertEquals(14, codes.get());
    }

    @Test public void separateConnectionsAndReconnectStartWithoutAReply() {
        ExchangeSession first = connection();
        ExchangeSession second = connection();
        Peer peer = new Peer();
        first.write(false, true, 0, new byte[]{1}, peer);

        assertNull(second.read(0, peer));
        assertEquals(ExchangeSession.Status.NOT_READY, peer.status);
        second.write(false, true, 0, new byte[]{1}, peer);
        assertEquals(Integer.valueOf(13), second.read(0, peer));
        assertEquals(Integer.valueOf(12), first.read(0, peer));

        ExchangeSession reconnected = connection();
        assertNull(reconnected.read(0, peer));
        assertEquals(ExchangeSession.Status.NOT_READY, peer.status);
        reconnected.write(false, true, 0, new byte[]{1}, peer);
        assertEquals(Integer.valueOf(14), reconnected.read(0, peer));
    }

    @Test public void invalidOperationsDoNotChangeTheSelectedReply() {
        ExchangeSession session = connection();
        Peer peer = new Peer();
        session.write(false, true, 0, new byte[]{1}, peer);

        session.write(true, true, 0, new byte[]{2}, peer);
        assertEquals(ExchangeSession.Status.NOT_SUPPORTED, peer.status);
        session.write(false, true, -1, new byte[]{2}, peer);
        assertEquals(ExchangeSession.Status.INVALID_OFFSET, peer.status);
        session.write(false, true, 1, new byte[]{2}, peer);
        assertEquals(ExchangeSession.Status.INVALID_OFFSET, peer.status);
        session.write(false, true, 0, new byte[0], peer);
        assertEquals(ExchangeSession.Status.INVALID_REQUEST, peer.status);
        session.write(false, true, 0, null, peer);
        assertEquals(ExchangeSession.Status.INVALID_REQUEST, peer.status);
        int responses = peer.responses;
        session.write(false, false, 0, new byte[]{2}, peer);
        assertEquals(responses, peer.responses);

        assertNull(session.read(1, peer));
        assertEquals(ExchangeSession.Status.INVALID_OFFSET, peer.status);
        assertEquals(Integer.valueOf(12), session.read(0, peer));
        assertArrayEquals(new byte[]{1, 12}, peer.value);
    }

    @Test public void failedResponsesDoNotSelectOrCountAReply() {
        ExchangeSession session = connection();
        Peer peer = new Peer();
        session.write(false, true, 0, new byte[]{1}, peer);
        peer.accept = false;
        session.write(false, true, 0, new byte[]{2}, peer);
        assertNull(session.read(0, peer));
        assertArrayEquals(new byte[]{1, 12}, peer.value);

        peer.accept = true;
        assertEquals(Integer.valueOf(12), session.read(0, peer));
        assertNull(session.read(0, peer));
        session.write(false, true, 0, new byte[]{2}, peer);
        assertEquals(Integer.valueOf(14), session.read(0, peer));
    }

    @Test public void fullConnectionRejectsNewRequestsAndStillAnswersRetries() {
        ExchangeSession session = connection();
        Peer peer = new Peer();
        for (int index = 0; index < ExchangeSession.MAX_REQUESTS; index++) {
            session.write(false, true, 0, request(index), peer);
            assertEquals(ExchangeSession.Status.SUCCESS, peer.status);
        }

        session.write(false, true, 0, request(ExchangeSession.MAX_REQUESTS), peer);
        assertEquals(ExchangeSession.Status.FULL, peer.status);
        session.write(false, true, 0, request(0), peer);
        assertEquals(ExchangeSession.Status.SUCCESS, peer.status);
        assertEquals(Integer.valueOf(12), session.read(0, peer));
    }

    @Test public void wireReplyMatchesTheSharedProbeProtocol() {
        ExchangeSession session = new ExchangeSession(() -> 7);
        Peer peer = new Peer();
        byte[] request = Probe.request();
        session.write(false, true, 0, request, peer);
        assertEquals(ExchangeSession.Status.SUCCESS, peer.status);

        session.write(false, true, 0, new byte[request.length], peer);
        assertEquals(ExchangeSession.Status.INVALID_REQUEST, peer.status);
        assertEquals(Integer.valueOf(7), session.read(0, peer));
        assertEquals("000007", Probe.format(Probe.readCode(request, peer.value)));
    }

    private ExchangeSession connection() {
        return new ExchangeSession(codes::getAndIncrement, (request, code) -> {
            if (request == null || request.length == 0) throw new IllegalArgumentException();
            return new byte[]{request[0], code.byteValue()};
        });
    }

    private static byte[] request(int index) {
        return new byte[]{(byte) (index >> 8), (byte) index};
    }

    private static final class Peer implements ExchangeSession.Responder {
        ExchangeSession.Status status;
        byte[] value;
        boolean accept = true;
        int responses;

        @Override public boolean send(ExchangeSession.Status status, byte[] value) {
            this.status = status;
            this.value = value;
            responses++;
            return accept;
        }
    }
}
