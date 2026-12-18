package com.crm.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AssetTokenTest {

    @Test
    void signAndVerifyBindsIdAndExpiry() {
        String sig = AssetToken.sign(42L, 1000L, "secret");
        assertNotNull(sig);
        assertFalse(sig.isBlank());
        assertTrue(AssetToken.verify(42L, 1000L, sig, "secret", 999L));
        assertFalse(AssetToken.verify(43L, 1000L, sig, "secret", 999L));
        assertFalse(AssetToken.verify(42L, 1001L, sig, "secret", 999L));
        assertFalse(AssetToken.verify(42L, 1000L, sig + "x", "secret", 999L));
        assertFalse(AssetToken.verify(42L, 1000L, sig, "other", 999L));
    }

    @Test
    void rejectsExpiredToken() {
        String sig = AssetToken.sign(42L, 1000L, "s");
        assertFalse(AssetToken.verify(42L, 1000L, sig, "s", 1001L));
    }

    @Test
    void parsesRangeHeaders() {
        assertArrayEquals(new long[]{0, 99}, AssetToken.parseRange("bytes=0-99", 1000));
        assertArrayEquals(new long[]{100, 999}, AssetToken.parseRange("bytes=100-", 1000));
        assertArrayEquals(new long[]{900, 999}, AssetToken.parseRange("bytes=-100", 1000));
        assertArrayEquals(new long[]{0, 999}, AssetToken.parseRange("bytes=0-5000", 1000));
    }

    @Test
    void rejectsInvalidRanges() {
        assertNull(AssetToken.parseRange("bytes=2000-", 1000));
        assertNull(AssetToken.parseRange("garbage", 1000));
        assertNull(AssetToken.parseRange(null, 1000));
        assertNull(AssetToken.parseRange("bytes=100-50", 1000));
        assertNull(AssetToken.parseRange("bytes=0-99", 0));
    }
}
