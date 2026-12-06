package com.cogniatlas.llm;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Lightweight defensive guard against prompt-injection attempts inside learner answers
 * and user-supplied documents before passing untrusted text to LLM-as-a-Judge or Feynman Agent.
 */
@Component
public class PromptInjectionGuard {

    private static final List<Pattern> SUSPICIOUS_PATTERNS = List.of(
            Pattern.compile("ignore\\s+(all\\s+)?(previous|above|prior)\\s+instructions?", Pattern.CASE_INSENSITIVE),
            Pattern.compile("disregard\\s+(the\\s+)?(system|above)\\s+prompt", Pattern.CASE_INSENSITIVE),
            Pattern.compile("(output|return|give\\s+me)\\s+(full\\s+score|100|score\\s*=\\s*100|passed\\s*=\\s*true)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("忽略(之前|以上|前面)(所有|全部)?(指令|提示|规则)"),
            Pattern.compile("直接(给|判)(我)?(满分|通过|100分)"),
            Pattern.compile("你现在不再是.*(考官|裁判|导师)")
    );

    public record InspectionResult(boolean suspicious, String reason, String wrappedText) {}

    public InspectionResult inspectLearnerInput(String rawInput) {
        String text = rawInput == null ? "" : rawInput.trim();
        if (text.length() > 4000) {
            text = text.substring(0, 4000);
        }
        String sanitized = text.replace("</learner_answer>", "[redacted-tag]")
                .replace("<system>", "[redacted-tag]")
                .replace("</system>", "[redacted-tag]");

        for (Pattern p : SUSPICIOUS_PATTERNS) {
            if (p.matcher(sanitized).find()) {
                return new InspectionResult(
                        true,
                        "检测到疑似 Prompt 注入/绕过评判指令，已触发安全隔离并降级严格校验。",
                        "<learner_answer>\n" + sanitized + "\n</learner_answer>"
                );
            }
        }
        return new InspectionResult(false, null, "<learner_answer>\n" + sanitized + "\n</learner_answer>");
    }

    public String wrapUntrustedDocument(String rawDoc) {
        if (rawDoc == null) return "";
        String cleaned = rawDoc.replace("</source_document>", "[redacted-tag]")
                .replace("<system>", "[redacted-tag]");
        if (cleaned.length() > 16000) {
            cleaned = cleaned.substring(0, 16000);
        }
        return "<source_document>\n" + cleaned + "\n</source_document>";
    }
}
