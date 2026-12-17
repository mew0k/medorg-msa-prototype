package ru.nir.medorg.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EntryFilterTest {

    @Test
    void requestWithoutTokenIsRejected() {
        assertFalse(EntryFilter.isAuthorized(null, "secret"));
        assertFalse(EntryFilter.isAuthorized(" ", "secret"));
        assertFalse(EntryFilter.isAuthorized("other", "secret"));
    }

    @Test
    void requestWithValidTokenPasses() {
        assertTrue(EntryFilter.isAuthorized("secret", "secret"));
    }

    @Test
    void traceIdIsKeptOrGenerated() {
        assertEquals("abc", EntryFilter.traceId("abc"));
        assertEquals(36, EntryFilter.traceId(null).length());
    }
}
