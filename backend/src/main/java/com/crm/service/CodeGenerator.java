package com.crm.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * 单号生成：前缀-年月-4位序号。
 * 用 MAX 而非 COUNT，避免删除后重号；并发下靠调用方事务 + 唯一约束兜底。
 */
@Service
public class CodeGenerator {

    private static final DateTimeFormatter YM = DateTimeFormatter.ofPattern("yyyyMM");

    private final JdbcTemplate jdbc;

    public CodeGenerator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String nextClientCode() {
        String prefix = "CUS-" + LocalDate.now().format(YM) + "-";
        Integer max = jdbc.queryForObject(
                "SELECT COALESCE(MAX(CAST(SUBSTRING(code FROM '[0-9]+$') AS INTEGER)), 0) "
                        + "FROM crm_client WHERE code LIKE ?",
                Integer.class, prefix + "%");
        return prefix + String.format("%04d", (max == null ? 0 : max) + 1);
    }

    public String nextContractCode() {
        String prefix = "CON-" + LocalDate.now().format(YM) + "-";
        Integer max = jdbc.queryForObject(
                "SELECT COALESCE(MAX(CAST(SUBSTRING(code FROM '[0-9]+$') AS INTEGER)), 0) "
                        + "FROM crm_contract WHERE code LIKE ?",
                Integer.class, prefix + "%");
        return prefix + String.format("%04d", (max == null ? 0 : max) + 1);
    }
}
