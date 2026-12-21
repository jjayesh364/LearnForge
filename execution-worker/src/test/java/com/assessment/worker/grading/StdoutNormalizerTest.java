package com.assessment.worker.grading;

import com.assessment.worker.execution.OutputDiagnosticsStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StdoutNormalizerTest {

    @Test
    void normalizesCrLfTrailingLineSpacesAndTrailingNewlinesWhilePreservingLeadingWhitespace() {
        OutputDiagnosticsStatus ok = new OutputDiagnosticsStatus(false, false, false);

        assertTrue(StdoutNormalizer.outputsMatch("hello   \t\r\nworld\t \r\n\r\n", "hello\nworld", ok));
        assertTrue(StdoutNormalizer.outputsMatch("  indented  \nnext\t\n", "  indented\nnext", ok));
        assertTrue(StdoutNormalizer.outputsMatch("a\n\nb\n", "a\n\nb", ok));

        // Leading whitespace difference must NOT match!
        assertFalse(StdoutNormalizer.outputsMatch("  indented\n", "indented\n", ok));
        // Leading blank line preserved
        assertFalse(StdoutNormalizer.outputsMatch("\nhello\n", "hello\n", ok));
        assertEquals("  x\ny", StdoutNormalizer.normalize("  x  \t\r\ny \r\n\n"));
    }

    @Test
    void matchesFull20KbOutputDespiteDiagnosticExcerptTruncationAndRejectsIncompleteOrOverflowData() {
        String twentyKb = ("line-payload-" + "X".repeat(80) + "\r\n").repeat(220);
        String expected = twentyKb.replace("\r\n", "\n");

        // 20 KB output matches when only the 16 KB diagnostic excerpt was truncated
        OutputDiagnosticsStatus excerptTruncatedOnly = new OutputDiagnosticsStatus(true, false, false);
        assertTrue(StdoutNormalizer.outputsMatch(twentyKb, expected, excerptTruncatedOnly));

        // Raw output limit exceeded or comparison data incomplete must NEVER pass
        OutputDiagnosticsStatus rawOverflow = new OutputDiagnosticsStatus(true, true, true);
        OutputDiagnosticsStatus incomplete = new OutputDiagnosticsStatus(false, false, true);
        assertFalse(StdoutNormalizer.outputsMatch(twentyKb, expected, rawOverflow));
        assertFalse(StdoutNormalizer.outputsMatch(twentyKb, expected, incomplete));
    }
}
