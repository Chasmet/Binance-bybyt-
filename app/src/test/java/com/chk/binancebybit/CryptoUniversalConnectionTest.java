package com.chk.binancebybit;

import org.junit.Test;
import static org.junit.Assert.*;

public class CryptoUniversalConnectionTest {
    @Test public void onlyRecentAuthenticatedPollCountsAsConnected() {
        assertFalse(CryptoUniversalAgent.isContactFresh(0L, 100000L));
        assertFalse(CryptoUniversalAgent.isContactFresh(100000L, 99999L));
        assertTrue(CryptoUniversalAgent.isContactFresh(100000L, 145000L));
        assertFalse(CryptoUniversalAgent.isContactFresh(100000L, 145001L));
    }

    @Test public void transientHttpErrorsNeverRequireNewIdentity() {
        for (int code : new int[]{400, 408, 429, 500, 502, 503, 504})
            assertFalse(CryptoUniversalAgent.isPairingRejected(code));
        for (int code : new int[]{401, 403, 404})
            assertTrue(CryptoUniversalAgent.isPairingRejected(code));
    }
}
