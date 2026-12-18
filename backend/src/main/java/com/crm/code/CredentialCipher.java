package com.crm.code;

import com.crm.common.BizException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 仓库凭据的加解密。明文只存在于内存与出站 git 子进程环境里，从不落库、从不进接口。
 *
 * 密钥来源：crm.security.secret-key（环境变量 CRM_SECRET_KEY）；
 * 未配置时退回 crm.jwt.secret —— 这会让「轮换 JWT 密钥」同时作废已存凭据，
 * 所以生产环境应显式配置 CRM_SECRET_KEY。
 *
 * 格式：base64(iv(12B) || ciphertext || tag(16B))，AES-256/GCM。
 */
@Component
public class CredentialCipher {

    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public CredentialCipher(
            @Value("${crm.security.secret-key:}") String secretKey,
            @Value("${crm.jwt.secret:}") String jwtSecret) {
        String material = (secretKey != null && !secretKey.isBlank()) ? secretKey : jwtSecret;
        if (material == null || material.isBlank()) {
            throw new IllegalStateException("缺少 CRM_SECRET_KEY（或 CRM_JWT_SECRET），无法加密仓库凭据");
        }
        this.key = new SecretKeySpec(sha256(material), "AES");
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 加密。空输入返回 null（表示清除凭据）。 */
    public String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) return null;
        try {
            byte[] iv = new byte[IV_LEN];
            random.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ct, 0, out, iv.length, ct.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("凭据加密失败", e);
        }
    }

    /** 解密。密文损坏或密钥变更时抛业务异常，由调用方翻译成「凭据无法解密，请重新填写」。 */
    public String decrypt(String cipherText) {
        if (cipherText == null || cipherText.isEmpty()) return null;
        try {
            byte[] all = Base64.getDecoder().decode(cipherText);
            if (all.length <= IV_LEN) throw new IllegalArgumentException("密文过短");
            byte[] iv = new byte[IV_LEN];
            System.arraycopy(all, 0, iv, 0, IV_LEN);
            byte[] ct = new byte[all.length - IV_LEN];
            System.arraycopy(all, IV_LEN, ct, 0, ct.length);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new BizException("仓库凭据无法解密，请重新填写凭据");
        }
    }

    /** 界面确认用提示：只保留尾 4 位，永不含可还原的信息。 */
    public static String hint(String plain) {
        if (plain == null || plain.isEmpty()) return null;
        String tail = plain.length() <= 4 ? plain : plain.substring(plain.length() - 4);
        return "\u2022\u2022\u2022\u2022" + tail;
    }
}
