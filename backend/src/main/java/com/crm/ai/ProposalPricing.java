package com.crm.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.Set;

/**
 * 方案报价确定性计算引擎（纯函数，后端权威汇总，防止前端浮点误差或金额不同步）。
 *
 * 支持三大收费大类分列汇总：
 * - SOFTWARE：软件定制开发
 * - HARDWARE：硬件设备与外设集成
 * - SERVICE：实施部署、培训与运维服务
 *
 * 每项收费项支持两种定价模式：
 * 1) 自动计算：finalAmount = quantity × unitPrice × (discountRate / 100)
 * 2) 手动调价（manualOverride = true）：finalAmount = adjustedAmount（保留 listAmount 便于展示调价前后差异）
 */
public final class ProposalPricing {

    public static final String COST_SOFTWARE = "SOFTWARE";
    public static final String COST_HARDWARE = "HARDWARE";
    public static final String COST_SERVICE = "SERVICE";

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final Set<String> DAY_UNITS = Set.of("人日", "人天", "天", "工作日", "day", "days");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ProposalPricing() {
    }

    public record Totals(ArrayNode normalizedItems,
                         BigDecimal softwareSubtotal,
                         BigDecimal hardwareSubtotal,
                         BigDecimal serviceSubtotal,
                         BigDecimal subtotalAmount,
                         BigDecimal discountAmount,
                         BigDecimal taxableAmount,
                         BigDecimal taxRate,
                         BigDecimal taxAmount,
                         BigDecimal totalAmount,
                         BigDecimal totalDays) {
    }

    public static Totals recalculate(JsonNode itemsNode, BigDecimal rawDiscount, BigDecimal rawTaxRate) {
        ArrayNode out = MAPPER.createArrayNode();
        BigDecimal softwareSubtotal = BigDecimal.ZERO;
        BigDecimal hardwareSubtotal = BigDecimal.ZERO;
        BigDecimal serviceSubtotal = BigDecimal.ZERO;
        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal totalDays = BigDecimal.ZERO;

        if (itemsNode != null && itemsNode.isArray()) {
            int idx = 1;
            for (JsonNode n : itemsNode) {
                if (n == null || !n.isObject()) continue;
                ObjectNode item = MAPPER.createObjectNode();

                String id = nonBlank(n.path("id").asText(""), "item-" + idx);
                String costType = normalizeCostType(n.path("costType").asText(""), n.path("category").asText(""), n.path("itemName").asText(""));
                String category = nonBlank(n.path("category").asText(""), defaultCategoryForCostType(costType));
                String problemPoint = n.path("problemPoint").asText("").trim();
                String itemName = nonBlank(n.path("itemName").asText(""), "收费项 " + idx);
                String deliverables = n.path("deliverables").asText("").trim();
                String unit = nonBlank(n.path("unit").asText(""), COST_HARDWARE.equals(costType) ? "台" : "人日");
                String remark = n.path("remark").asText("").trim();

                BigDecimal qty = clampMin(decimalOf(n.path("quantity"), BigDecimal.ONE), BigDecimal.ZERO);
                BigDecimal unitPrice = clampMin(decimalOf(n.path("unitPrice"), BigDecimal.ZERO), BigDecimal.ZERO);
                BigDecimal discountRate = clamp(decimalOf(n.path("discountRate"), HUNDRED), BigDecimal.ZERO, new BigDecimal("200"));
                boolean manualOverride = n.path("manualOverride").asBoolean(false);

                BigDecimal listAmount = qty.multiply(unitPrice).setScale(2, RoundingMode.HALF_UP);
                BigDecimal computedAmount = listAmount.multiply(discountRate)
                        .divide(HUNDRED, 2, RoundingMode.HALF_UP);
                BigDecimal finalAmount;
                if (manualOverride && !n.path("adjustedAmount").isMissingNode() && !n.path("adjustedAmount").isNull()) {
                    finalAmount = clampMin(decimalOf(n.path("adjustedAmount"), computedAmount), BigDecimal.ZERO)
                            .setScale(2, RoundingMode.HALF_UP);
                } else {
                    finalAmount = computedAmount;
                    manualOverride = false;
                }

                item.put("id", id);
                item.put("costType", costType);
                item.put("category", category);
                item.put("problemPoint", problemPoint);
                item.put("itemName", itemName);
                item.put("deliverables", deliverables);
                item.put("quantity", qty.stripTrailingZeros().scale() < 0 ? qty.setScale(0, RoundingMode.HALF_UP) : qty);
                item.put("unit", unit);
                item.put("unitPrice", unitPrice.setScale(2, RoundingMode.HALF_UP));
                item.put("discountRate", discountRate.setScale(2, RoundingMode.HALF_UP));
                item.put("manualOverride", manualOverride);
                item.put("listAmount", listAmount);
                item.put("adjustedAmount", finalAmount);
                item.put("finalAmount", finalAmount);
                item.put("remark", remark);

                ArrayNode reqIds = item.putArray("requirementIds");
                if (n.path("requirementIds").isArray()) {
                    for (JsonNode rid : n.path("requirementIds")) {
                        if (rid.canConvertToLong()) reqIds.add(rid.asLong());
                    }
                }

                out.add(item);
                subtotal = subtotal.add(finalAmount);
                switch (costType) {
                    case COST_HARDWARE -> hardwareSubtotal = hardwareSubtotal.add(finalAmount);
                    case COST_SERVICE -> serviceSubtotal = serviceSubtotal.add(finalAmount);
                    default -> softwareSubtotal = softwareSubtotal.add(finalAmount);
                }
                if (isDayUnit(unit)) {
                    totalDays = totalDays.add(qty);
                }
                idx++;
            }
        }

        softwareSubtotal = softwareSubtotal.setScale(2, RoundingMode.HALF_UP);
        hardwareSubtotal = hardwareSubtotal.setScale(2, RoundingMode.HALF_UP);
        serviceSubtotal = serviceSubtotal.setScale(2, RoundingMode.HALF_UP);
        subtotal = subtotal.setScale(2, RoundingMode.HALF_UP);
        BigDecimal discount = clamp(rawDiscount == null ? BigDecimal.ZERO : rawDiscount, BigDecimal.ZERO, subtotal)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal taxable = subtotal.subtract(discount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal taxRate = clamp(rawTaxRate == null ? BigDecimal.ZERO : rawTaxRate, BigDecimal.ZERO, new BigDecimal("50"))
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal taxAmount = taxable.multiply(taxRate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
        BigDecimal total = taxable.add(taxAmount).setScale(2, RoundingMode.HALF_UP);
        totalDays = totalDays.setScale(1, RoundingMode.HALF_UP);

        return new Totals(out, softwareSubtotal, hardwareSubtotal, serviceSubtotal,
                subtotal, discount, taxable, taxRate, taxAmount, total, totalDays);
    }

    public static String normalizeCostType(String raw, String categoryHint, String nameHint) {
        String s = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (s.equals(COST_HARDWARE) || s.contains("硬")) return COST_HARDWARE;
        if (s.equals(COST_SERVICE) || s.contains("实施") || s.contains("培训") || s.contains("服务") || s.contains("运维")) {
            return COST_SERVICE;
        }
        if (s.equals(COST_SOFTWARE) || s.contains("软")) return COST_SOFTWARE;
        String hint = ((categoryHint == null ? "" : categoryHint) + " " + (nameHint == null ? "" : nameHint)).toLowerCase(Locale.ROOT);
        if (hint.contains("硬件") || hint.contains("扫码") || hint.contains("pda") || hint.contains("工控") || hint.contains("看板屏") || hint.contains("打印机") || hint.contains("服务器设备")) {
            return COST_HARDWARE;
        }
        if (hint.contains("实施") || hint.contains("部署") || hint.contains("培训") || hint.contains("运维")) {
            return COST_SERVICE;
        }
        return COST_SOFTWARE;
    }

    public static String costTypeLabel(String costType) {
        return switch (costType == null ? "" : costType.toUpperCase(Locale.ROOT)) {
            case COST_HARDWARE -> "硬件设备与集成";
            case COST_SERVICE -> "实施部署与服务";
            default -> "软件定制开发";
        };
    }

    private static String defaultCategoryForCostType(String costType) {
        return switch (costType) {
            case COST_HARDWARE -> "硬件设备";
            case COST_SERVICE -> "实施服务";
            default -> "软件模块";
        };
    }

    private static boolean isDayUnit(String unit) {
        if (unit == null) return false;
        String u = unit.trim().toLowerCase(Locale.ROOT);
        return DAY_UNITS.contains(u) || DAY_UNITS.contains(unit.trim());
    }

    private static BigDecimal decimalOf(JsonNode n, BigDecimal fallback) {
        if (n == null || n.isMissingNode() || n.isNull()) return fallback;
        try {
            if (n.isNumber()) return n.decimalValue();
            String s = n.asText("").trim();
            return s.isEmpty() ? fallback : new BigDecimal(s);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static BigDecimal clampMin(BigDecimal v, BigDecimal min) {
        return v.compareTo(min) < 0 ? min : v;
    }

    private static BigDecimal clamp(BigDecimal v, BigDecimal min, BigDecimal max) {
        if (v.compareTo(min) < 0) return min;
        if (v.compareTo(max) > 0) return max;
        return v;
    }

    private static String nonBlank(String s, String fallback) {
        return (s == null || s.isBlank()) ? fallback : s.trim();
    }
}
