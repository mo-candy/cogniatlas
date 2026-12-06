package com.cogniatlas.engine;

import com.cogniatlas.domain.FeynmanModels.*;
import com.cogniatlas.domain.KnowledgeModels.QuestionDef;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * L1 deterministic fast grader:
 * Combines keyword coverage, reference character-bigram semantic overlap,
 * causal connector cues, and answer depth.
 * Serves both zero-cost offline mode and automatic circuit-breaker fallback.
 */
@Component
public class LocalGrader {

    private static final List<String> CAUSAL_CUES = List.of(
            "因为", "所以", "导致", "从而", "避免", "防止", "边界", "如果", "否则", "权衡", "核心",
            "because", "therefore", "prevents", "causes", "tradeoff", "boundary", "unless"
    );

    public QuestionGrade gradeOne(QuestionDef question, String userAnswer, String tierLabel) {
        String ans = userAnswer == null ? "" : userAnswer.trim();
        String lower = ans.toLowerCase(Locale.ROOT);
        List<String> kws = question.answerKeywords() == null ? List.of() : question.answerKeywords();

        List<String> matched = new ArrayList<>();
        List<String> missed = new ArrayList<>();
        for (String kw : kws) {
            if (kw != null && !kw.isBlank() && lower.contains(kw.toLowerCase(Locale.ROOT))) {
                matched.add(kw);
            } else if (kw != null && !kw.isBlank()) {
                missed.add(kw);
            }
        }

        double kwRatio = kws.isEmpty() ? 0.5 : (double) matched.size() / kws.size();
        double bigramOverlap = bigramSimilarity(ans, question.reference() == null ? "" : question.reference());
        double lengthFactor = Math.min(1.0, ans.length() / 90.0);
        long causalHits = CAUSAL_CUES.stream().filter(lower::contains).count();
        double causalFactor = Math.min(1.0, causalHits / 2.0);

        double accuracy = Math.min(100.0, Math.round((kwRatio * 0.65 + bigramOverlap * 0.35) * 100.0));
        double causality = Math.min(100.0, Math.round((causalFactor * 0.55 + lengthFactor * 0.45) * 100.0));
        double boundary = "counter".equals(question.kind())
                ? Math.min(100.0, Math.round((causalFactor * 0.6 + bigramOverlap * 0.4) * 100.0))
                : Math.min(100.0, Math.round((lengthFactor * 0.5 + bigramOverlap * 0.5) * 100.0));

        double overall = Math.round(accuracy * 0.50 + causality * 0.30 + boundary * 0.20);
        if (ans.length() < 12) {
            overall = Math.min(overall, 30.0);
        }
        boolean passed = overall >= 60.0;

        String feedback;
        String blindConcept = null;
        String blindMisconception = null;
        String blindRemediation = null;

        if (!passed) {
            if (ans.length() < 18) {
                feedback = "回答过短：至少用 1~2 句完整因果说明核心机制与适用边界。";
            } else if (!missed.isEmpty()) {
                feedback = "核心概念覆盖不足，缺少关键锚点：" + String.join("、", missed) + "。建议先对照参考要点补齐因果逻辑。";
            } else {
                feedback = "表达仍偏泛泛，建议补充具体的因果链条或失效反例。";
            }
            blindConcept = !missed.isEmpty() ? missed.get(0) : question.kind() + " 表达深度";
            blindMisconception = "未能完整建立「" + String.join(" / ", missed.isEmpty() ? kws : missed) + "」之间的因果联系。";
            blindRemediation = "合上参考答案，尝试围绕 " + String.join("、", kws) + " 举一个具体失效反例后再复述一遍。";
        } else if (overall >= 85.0) {
            feedback = "精准命中核心机制且因果链条完整，具备迁移应用能力。";
        } else {
            feedback = missed.isEmpty()
                    ? "方向正确、逻辑清晰，若能再补一个边界反例会更扎实。"
                    : "主干理解正确，建议把「" + String.join("、", missed) + "」也纳入表达中提高术语精度。";
        }

        return new QuestionGrade(
                question.kind(),
                passed,
                overall,
                tierLabel,
                new RubricScore(accuracy, causality, boundary, overall),
                matched,
                missed,
                feedback,
                blindConcept,
                blindMisconception,
                blindRemediation,
                question.reference()
        );
    }

    private double bigramSimilarity(String a, String b) {
        Set<String> sa = bigrams(a);
        Set<String> sb = bigrams(b);
        if (sa.isEmpty() || sb.isEmpty()) return 0.0;
        int inter = 0;
        for (String g : sa) {
            if (sb.contains(g)) inter++;
        }
        return Math.min(1.0, (double) inter / Math.max(1, Math.min(sa.size(), sb.size())) * 1.4);
    }

    private Set<String> bigrams(String text) {
        if (text == null) return Set.of();
        String cleaned = text.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}，。、；：“”‘’（）()【】《》]+", "");
        if (cleaned.length() < 2) return Set.of();
        Set<String> set = new HashSet<>();
        for (int i = 0; i < cleaned.length() - 1; i++) {
            set.add(cleaned.substring(i, i + 2));
        }
        return set;
    }
}
