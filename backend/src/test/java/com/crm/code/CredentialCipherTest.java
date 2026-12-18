package com.crm.code;

import com.crm.common.BizException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CredentialCipherTest {

    private final CredentialCipher cipher = new CredentialCipher("unit-test-secret-key", "jwt");

    @Test
    void 加密后能解回原文() {
        String plain = "ghp_abcdefghijklmnopqrstuvwxyz0123456789";
        String enc = cipher.encrypt(plain);
        assertNotNull(enc);
        assertNotEquals(plain, enc);
        assertEquals(plain, cipher.decrypt(enc));
    }

    @Test
    void 同一明文两次加密结果不同_因为IV随机() {
        String a = cipher.encrypt("same-plain-text");
        String b = cipher.encrypt("same-plain-text");
        assertNotEquals(a, b, "固定 IV 会让相同凭据产生相同密文，泄露「两个仓库用同一 token」");
        assertEquals(cipher.decrypt(a), cipher.decrypt(b));
    }

    @Test
    void 换密钥后无法解密_必须报业务异常而不是返回乱码() {
        String enc = cipher.encrypt("secret-value");
        CredentialCipher other = new CredentialCipher("a-totally-different-key", "jwt");
        assertThrows(BizException.class, () -> other.decrypt(enc));
    }

    @Test
    void 空值加密返回null_用于清除凭据() {
        assertNull(cipher.encrypt(null));
        assertNull(cipher.encrypt(""));
        assertNull(cipher.decrypt(null));
    }

    @Test
    void 提示只暴露尾四位() {
        String hint = CredentialCipher.hint("ghp_0123456789abcdef9f2c");
        assertEquals("\u2022\u2022\u2022\u20229f2c", hint);
        assertFalse(hint.contains("abcdef"), "提示里不能带出可还原的中段");
    }
}
