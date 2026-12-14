package io.github.clickyotter.orcawrist.protocol;

import static org.junit.Assert.*;

import java.util.Arrays;
import org.junit.Test;

public class ProbeTest {
    @Test public void roundTripsWithoutNegotiatingMtuOrMutatingInput() {
        for (int i = 0; i < 100; i++) {
            byte[] request = Probe.request();
            byte[] copy = request.clone();
            byte[] response = Probe.reply(request, i);
            assertTrue(request.length <= 20 && response.length <= 20);
            assertArrayEquals(copy, request);
            assertArrayEquals(response, Probe.reply(request, i));
            assertEquals(i, Probe.readCode(copy, response));
        }
        assertNotEquals(Probe.SERVICE, Probe.EXCHANGE);
    }

    @Test public void rejectsStaleAndReflectedPackets() {
        byte[] a = Probe.request();
        byte[] b = Probe.request();
        assertFalse(Arrays.equals(a, b));
        byte[] response = Probe.reply(a, 999999);
        assertThrows(IllegalArgumentException.class, () -> Probe.readCode(b, response));
        assertThrows(IllegalArgumentException.class, () -> Probe.readCode(a, a));
        assertThrows(IllegalArgumentException.class, () -> Probe.reply(response, 1));
        response[0] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> Probe.readCode(a, response));
        a[0] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> Probe.reply(a, 42));
    }

    @Test public void refusesNullOversizedAndTruncatedFrames() {
        byte[] request = Probe.request();
        byte[] response = Probe.reply(request, 123);
        for (byte[] bad : new byte[][] {null, {}, new byte[21], Arrays.copyOf(request, request.length - 1),
                Arrays.copyOf(response, response.length - 1)}) {
            assertThrows(IllegalArgumentException.class, () -> Probe.reply(bad, 0));
            assertThrows(IllegalArgumentException.class, () -> Probe.readCode(request, bad));
            assertThrows(IllegalArgumentException.class, () -> Probe.readCode(bad, response));
        }
    }

    @Test public void comparisonCodeHasSixAsciiDigitsAndBounds() {
        assertEquals("000000", Probe.format(0));
        assertEquals("000042", Probe.format(42));
        assertEquals("999999", Probe.format(999999));
        byte[] request = Probe.request();
        for (int bad : new int[]{-1, 1000000}) {
            assertThrows(IllegalArgumentException.class, () -> Probe.format(bad));
            assertThrows(IllegalArgumentException.class, () -> Probe.reply(request, bad));
        }
        byte[] response = Probe.reply(request, 0);
        Arrays.fill(response, response.length - 4, response.length, (byte) 0xff);
        assertThrows(IllegalArgumentException.class, () -> Probe.readCode(request, response));
    }
}
