package io.github.clickyotter.orcawrist;

import org.junit.Test;

import static io.github.clickyotter.orcawrist.ProbeRound.Phase.CONNECTING;
import static io.github.clickyotter.orcawrist.ProbeRound.Phase.DISCOVERING;
import static io.github.clickyotter.orcawrist.ProbeRound.Phase.FINISHED;
import static io.github.clickyotter.orcawrist.ProbeRound.Phase.READING;
import static io.github.clickyotter.orcawrist.ProbeRound.Phase.SCANNING;
import static io.github.clickyotter.orcawrist.ProbeRound.Phase.WRITING;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ProbeRoundTest {
    @Test
    public void advancesThroughOneScanConnectDiscoverWriteAndRead() {
        ProbeRound round = new ProbeRound(100, 1_000);

        assertTrue(round.advance(SCANNING, 110));
        assertTrue(round.advance(CONNECTING, 120));
        assertTrue(round.advance(DISCOVERING, 130));
        assertTrue(round.advance(WRITING, 140));
        assertTrue(round.advance(READING, 150));

        assertEquals(FINISHED, round.phase());
        assertEquals(50, round.elapsed(150));
    }

    @Test
    public void rejectsOutOfOrderAndDuplicateCallbacks() {
        ProbeRound round = new ProbeRound(100, 1_000);

        assertFalse(round.advance(READING, 105));
        assertTrue(round.advance(SCANNING, 110));
        assertFalse(round.advance(SCANNING, 111));

        assertEquals(CONNECTING, round.phase());
    }

    @Test
    public void acceptsCallbackBeforeDeadlineAndRejectsAtDeadline() {
        ProbeRound round = new ProbeRound(1_000, 50);

        assertFalse(round.expired(1_049));
        assertTrue(round.advance(SCANNING, 1_049));
        assertTrue(round.expired(1_050));
        assertFalse(round.advance(CONNECTING, 1_050));

        assertEquals(CONNECTING, round.phase());
    }

    @Test
    public void finishingAnInterruptedRoundRejectsCallbacksWhileNewRoundStartsFresh() {
        ProbeRound oldRound = new ProbeRound(0, 1_000);
        assertTrue(oldRound.advance(SCANNING, 1));

        oldRound.finish();
        oldRound.finish();
        ProbeRound newRound = new ProbeRound(10, 1_000);

        assertFalse(oldRound.advance(CONNECTING, 11));
        assertFalse(oldRound.advance(FINISHED, 11));
        assertEquals(SCANNING, newRound.phase());
        assertTrue(newRound.advance(SCANNING, 11));
    }
}
