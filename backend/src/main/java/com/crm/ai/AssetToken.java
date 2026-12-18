package com.crm.ai;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * 附件直链签名与 HTTP Range 解析。
 *
 * &lt;img&gt;/&lt;video&gt; 无法带 Authorization 头，所以附件走短时效签名 URL：
 *   /api/assets/{id}?e={expiresAt}&amp;t={hmac(id + "." + expiresAt)}
 */
public final class AssetToken {

    private static final String ALG = "HmacSHA256";

    private AssetToken() {
    }

    public static String sign(Long assetId, long expiresAtMillis, String secret) {
        String payload = assetId + "." + expiresAtMillis;
        try {
            Mac mac = Mac.getInstance(ALG);
            mac.init(new SecretKeySpec((secret == null ? "" : secret).getBytes(StandardCharsets.UTF_8), ALG));
            byte[] raw = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("签名失败", e);
        }
    }

    public static boolean verify(Long assetId, long expiresAtMillis, String sig, String secret) {
        return verify(assetId, expiresAtMillis, sig, secret, System.currentTimeMillis());
    }

    public static boolean verify(Long assetId, long expiresAtMillis, String sig, String secret, long nowMillis) {
        if (assetId == null || sig == null || sig.isBlank()) return false;
        if (nowMillis > expiresAtMillis) return false;
        String expect = sign(assetId, expiresAtMillis, secret);
        return MessageDigest.isEqual(
                expect.getBytes(StandardCharsets.UTF_8), sig.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 解析单段 Range：返回 [start, end]（含两端）；不合法或多段返回 null（走整文件 200）。
     */
    public static long[] parseRange(String header, long size) {
        if (header == null || size <= 0) return null;
        String h = header.trim();
        if (!h.startsWith("bytes=")) return null;
        String spec = h.substring("bytes=".length()).trim();
        if (spec.isEmpty() || spec.contains(",")) return null;
        int dash = spec.indexOf('-');
        if (dash < 0) return null;
        String startStr = spec.substring(0, dash).trim();
        String endStr = spec.substring(dash + 1).trim();
        long start;
        long end;
        try {
            if (startStr.isEmpty()) {
                if (endStr.isEmpty()) return null;
                long suffix = Long.parseLong(endStr);
                if (suffix <= 0) return null;
                start = Math.max(0, size - suffix);
                end = size - 1;
            } else {
                start = Long.parseLong(startStr);
                if (start < 0 || start >= size) return null;
                end = endStr.isEmpty() ? size - 1 : Math.min(Long.parseLong(endStr), size - 1);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        if (end < start) return null;
        return new long[]{start, end};
    }
}
