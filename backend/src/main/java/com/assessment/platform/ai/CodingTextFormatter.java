package com.assessment.platform.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalizes LLM-generated prose and format specifications so coding problem statements
 * render as clean, readable university text without raw LaTeX delimiters ({@code $N$})
 * or unresolved template placeholders ({@code <sum_value>}), while preserving Java
 * fenced code blocks, Java generics ({@code List<String>}), and starter/reference code verbatim.
 */
public final class CodingTextFormatter {

    private static final Pattern FENCED_CODE_BLOCK = Pattern.compile("```[\\s\\S]*?```");
    private static final Pattern INLINE_CODE_SPAN = Pattern.compile("`[^`]+`");
    private static final Pattern INLINE_DOLLAR_MATH = Pattern.compile("(?<!\\\\)\\$([^$\\r\\n]{1,120})(?<!\\\\)\\$");
    private static final Pattern DECIMAL_PLACEHOLDER =
            Pattern.compile("<([a-z][a-z0-9_]*)_with_(2|two)_decimal_places>");
    private static final Pattern SNAKE_CASE_PLACEHOLDER =
            Pattern.compile("<([a-z][a-z0-9_]{1,60})>");
    private static final Pattern BR_TAG = Pattern.compile("<br\\s*/?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern RAW_HTML_INLINE_TAG =
            Pattern.compile("</?(?:p|div|span|script|style|iframe|object|embed|b|i|em|strong)\\b[^>]*>", Pattern.CASE_INSENSITIVE);

    private static final Pattern LATEX_TEXT_CMD =
            Pattern.compile("\\\\(?:text|mathrm|mathbf|mathit|operatorname)\\{([^{}]*)\\}");
    private static final Pattern LATEX_FRAC_CMD =
            Pattern.compile("\\\\frac\\{([^{}]+)\\}\\{([^{}]+)\\}");
    private static final Pattern LATEX_SQRT_CMD =
            Pattern.compile("\\\\sqrt\\{([^{}]+)\\}");

    private CodingTextFormatter() {
    }

    /**
     * Normalizes markdown/prose text while preserving fenced {@code ```...```} code blocks verbatim.
     */
    public static String formatProse(String raw) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        List<String> preservedBlocks = new ArrayList<>();
        Matcher fenced = FENCED_CODE_BLOCK.matcher(raw);
        StringBuilder withPlaceholders = new StringBuilder();
        while (fenced.find()) {
            int idx = preservedBlocks.size();
            preservedBlocks.add(fenced.group());
            fenced.appendReplacement(withPlaceholders, Matcher.quoteReplacement("\u0000CODEBLOCK" + idx + "\u0000"));
        }
        fenced.appendTail(withPlaceholders);

        String formatted = formatNonFencedSegment(withPlaceholders.toString());

        for (int i = 0; i < preservedBlocks.size(); i++) {
            formatted = formatted.replace("\u0000CODEBLOCK" + i + "\u0000", preservedBlocks.get(i));
        }
        return formatted;
    }

    private static String formatNonFencedSegment(String text) {
        List<String> inlineCodes = new ArrayList<>();
        Matcher inlineMatcher = INLINE_CODE_SPAN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (inlineMatcher.find()) {
            int idx = inlineCodes.size();
            String codeSpan = inlineMatcher.group();
            // Clean unresolved snake_case output placeholders like `Characters: <count>` if present,
            // while leaving Java code/generics like `List<String>` or `System.out.printf(...)` intact.
            String cleanedSpan = replaceTemplatePlaceholders(codeSpan);
            inlineCodes.add(cleanedSpan);
            inlineMatcher.appendReplacement(sb, Matcher.quoteReplacement("\u0000INLINECODE" + idx + "\u0000"));
        }
        inlineMatcher.appendTail(sb);

        String prose = sb.toString();
        prose = BR_TAG.matcher(prose).replaceAll("\n");
        prose = RAW_HTML_INLINE_TAG.matcher(prose).replaceAll("");
        prose = replaceInlineLatexMath(prose);
        prose = replaceTemplatePlaceholders(prose);

        for (int i = 0; i < inlineCodes.size(); i++) {
            prose = prose.replace("\u0000INLINECODE" + i + "\u0000", inlineCodes.get(i));
        }
        return prose;
    }

    private static String replaceInlineLatexMath(String text) {
        Matcher m = INLINE_DOLLAR_MATH.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String inner = m.group(1);
            // Leave currency values like "$5 and $10" alone when opening looks like currency
            if (!looksLikeLatexOrVariable(inner)) {
                m.appendReplacement(out, Matcher.quoteReplacement(m.group(0)));
                continue;
            }
            String readable = normalizeMathBody(inner);
            m.appendReplacement(out, Matcher.quoteReplacement(readable));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static boolean looksLikeLatexOrVariable(String inner) {
        if (inner == null || inner.isBlank()) {
            return false;
        }
        String trimmed = inner.trim();
        // Pure currency amount like "50" or "12.99" should not be treated as LaTeX math
        if (trimmed.matches("\\d+(?:\\.\\d+)?(?:\\s*(?:and|to|or|[-+]).*)?")) {
            return trimmed.contains("\\") || trimmed.contains("<=") || trimmed.contains(">=");
        }
        return trimmed.matches("[A-Za-z][A-Za-z0-9_]*")
                || trimmed.contains("\\")
                || trimmed.contains("^")
                || trimmed.contains("_")
                || trimmed.contains("<=")
                || trimmed.contains(">=")
                || trimmed.contains("=");
    }

    private static String normalizeMathBody(String expr) {
        String s = expr.trim();
        s = LATEX_FRAC_CMD.matcher(s).replaceAll("$1/$2");
        s = LATEX_SQRT_CMD.matcher(s).replaceAll("sqrt($1)");
        String prev;
        do {
            prev = s;
            s = LATEX_TEXT_CMD.matcher(s).replaceAll("$1");
        } while (!s.equals(prev));

        s = s.replace("\\times", "×")
                .replace("\\cdot", "·")
                .replace("\\div", "÷")
                .replace("\\pm", "±")
                .replace("\\pi", "π")
                .replace("\\leq", "≤")
                .replace("\\le", "≤")
                .replace("\\geq", "≥")
                .replace("\\ge", "≥")
                .replace("\\neq", "≠")
                .replace("\\ne", "≠")
                .replace("\\_", "_")
                .replace("^{2}", "²")
                .replace("^2", "²")
                .replace("^{3}", "³")
                .replace("^3", "³");
        return s.replaceAll("\\s{2,}", " ").trim();
    }

    private static String replaceTemplatePlaceholders(String text) {
        String s = DECIMAL_PLACEHOLDER.matcher(text)
                .replaceAll("$1 (formatted to two decimal places)");
        s = SNAKE_CASE_PLACEHOLDER.matcher(s).replaceAll("$1");
        return s;
    }
}
