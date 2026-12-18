package com.crm.ai;

import com.crm.entity.Client;

import java.util.regex.Pattern;

/**
 * 公共代码库脱敏：客户名称、简称、编号一律换成行业化标签。
 * 只做「替换」不做「删除」，保留句子可读性。
 */
public final class MaskingService {

    /** 客户编号的通用形态，例如 CUS-202611-0001。 */
    private static final Pattern CLIENT_CODE = Pattern.compile("[A-Z]{2,4}-\\d{6}-\\d{4}");

    private MaskingService() {
    }

    /** 脱敏标签，如「某环保设备客户」。 */
    public static String label(Client client) {
        if (client == null) return "某客户";
        String industry = client.getIndustry();
        if (industry == null || industry.isBlank()) return "某客户";
        String t = industry.trim().replaceAll("\\s+", "").replaceAll("行业$", "");
        if (t.length() > 6) t = t.substring(0, 6);
        return t.isEmpty() ? "某客户" : "某" + t + "客户";
    }

    public static String mask(String text, Client client) {
        if (text == null) return null;
        if (client == null) return text;
        return mask(text, client.getName(), client.getShortName(), client.getCode(), label(client));
    }

    public static String mask(String text, String name, String shortName, String code, String labelValue) {
        if (text == null) return null;
        if (text.isEmpty()) return "";
        String label = (labelValue == null || labelValue.isBlank()) ? "某客户" : labelValue;
        String out = text;
        if (name != null && name.trim().length() >= 2) out = out.replace(name.trim(), label);
        if (shortName != null && shortName.trim().length() >= 2) out = out.replace(shortName.trim(), label);
        if (code != null && code.trim().length() >= 3) out = out.replace(code.trim(), "客户编号");
        out = CLIENT_CODE.matcher(out).replaceAll("客户编号");

        // 全称替换后简称可能再命中一次，出现「某客户某客户」「某客户的某客户」，收敛成一个
        String doubled = label + label;
        String withDe = label + "的" + label;
        while (out.contains(doubled) || out.contains(withDe)) {
            out = out.replace(withDe, label).replace(doubled, label);
        }
        return out;
    }
}
