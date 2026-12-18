package com.crm.ai;

import com.crm.common.BizException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaptureServiceTest {

    @Test
    void acceptsHttpAndHttps() {
        assertEquals("http://127.0.0.1:8124/", CaptureService.validateUrl("http://127.0.0.1:8124/"));
        assertEquals("https://crm.040518.xyz/", CaptureService.validateUrl(" https://crm.040518.xyz/ "));
    }

    @Test
    void rejectsOtherSchemes() {
        assertThrows(BizException.class, () -> CaptureService.validateUrl("file:///etc/passwd"));
        assertThrows(BizException.class, () -> CaptureService.validateUrl("javascript:alert(1)"));
        assertThrows(BizException.class, () -> CaptureService.validateUrl(""));
        assertThrows(BizException.class, () -> CaptureService.validateUrl(null));
    }

    @Test
    void rejectsCloudMetadataAddress() {
        assertThrows(BizException.class, () -> CaptureService.validateUrl("http://169.254.169.254/latest/meta-data/"));
    }

    @Test
    void rejectsMalformedHost() {
        assertThrows(BizException.class, () -> CaptureService.validateUrl("http:// bad host/"));
    }
}
