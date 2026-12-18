package com.crm.dto;

import java.util.List;

/** 圈定范围的代码亮点扫描：paths 可以是目录也可以是文件。 */
public record ScanRequest(Long codeSourceId, List<String> paths) {
}
