package com.crm.ai;

import java.util.ArrayList;
import java.util.List;

/** AI 抽取的需求候选与库内已有需求去重，避免同一件事反复入库。 */
public final class RequirementDedupe {

    /** 判定「互相包含」时的最短长度，避免「库存」吃掉「库存台账」。 */
    private static final int MIN_CONTAIN_LEN = 6;

    private RequirementDedupe() {
    }

    public record Candidate(String title, String detail, String priority, String reqType, String nextStep) {
    }

    public static List<Candidate> filter(List<String> existingTitles, List<Candidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        List<String> pool = new ArrayList<>();
        if (existingTitles != null) {
            for (String t : existingTitles) {
                String n = normalize(t);
                if (!n.isEmpty()) pool.add(n);
            }
        }
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : candidates) {
            if (c == null) continue;
            String n = normalize(c.title());
            if (n.isEmpty()) continue;
            boolean dup = false;
            for (String p : pool) {
                if (isDup(p, n)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                out.add(c);
                pool.add(n);
            }
        }
        return out;
    }

    static boolean isDup(String a, String b) {
        if (a.equals(b)) return true;
        if (Math.min(a.length(), b.length()) < MIN_CONTAIN_LEN) return false;
        return a.contains(b) || b.contains(a);
    }

    static String normalize(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase()
                .replaceAll("[\\s\\p{Punct}，。；：、（）【】《》「」“”‘’]", "");
    }
}
