package com.assessment.worker.grading;

import com.assessment.worker.execution.MemoryClassificationReason;
import com.assessment.worker.execution.OutputDiagnosticsStatus;
import com.assessment.worker.grading.WeightedScoreCalculator.WeightedScoreSummary;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeightedScoreCalculatorTest {

    @Test
    void computesExactBigDecimalHalfUpBoundaryPercentagesAndPassingThreshold() {
        // 1,2,3 with earned=3 -> 50%
        WeightedScoreSummary s1 = WeightedScoreCalculator.calculate(50, List.of(
                caseResult("1", 1, true),
                caseResult("2", 2, true),
                caseResult("3", 3, false)
        ));
        assertEquals(50, s1.scorePercent());
        assertTrue(s1.passed());

        // 1,7 with earned=1 -> 12.5% -> HALF_UP = 13%
        WeightedScoreSummary s2 = WeightedScoreCalculator.calculate(14, List.of(
                caseResult("1", 1, true),
                caseResult("2", 7, false)
        ));
        assertEquals(13, s2.scorePercent());
        assertFalse(s2.passed());

        // 1,1,1 -> 33% and 67%
        WeightedScoreSummary oneThird = WeightedScoreCalculator.calculate(34, List.of(
                caseResult("1", 1, true),
                caseResult("2", 1, false),
                caseResult("3", 1, false)
        ));
        assertEquals(33, oneThird.scorePercent());
        assertFalse(oneThird.passed());

        WeightedScoreSummary twoThirds = WeightedScoreCalculator.calculate(67, List.of(
                caseResult("1", 1, true),
                caseResult("2", 1, true),
                caseResult("3", 1, false)
        ));
        assertEquals(67, twoThirds.scorePercent());
        assertTrue(twoThirds.passed());

        // 0 earned -> 0%
        WeightedScoreSummary zero = WeightedScoreCalculator.calculate(1, List.of(
                caseResult("1", 500, false)
        ));
        assertEquals(0, zero.scorePercent());
        assertFalse(zero.passed());
    }

    @Test
    void handles25MaxWeight25000CasesAndLongBoundaryArithmeticWithoutOverflow() {
        List<GradedTestCaseResult> maxCases = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            maxCases.add(caseResult("tc-" + i, 1_000, true));
        }
        WeightedScoreSummary maxSummary = WeightedScoreCalculator.calculate(100, maxCases);
        assertEquals(25_000L, maxSummary.totalWeight());
        assertEquals(25_000L, maxSummary.earnedWeight());
        assertEquals(100, maxSummary.scorePercent());
        assertTrue(maxSummary.passed());

        // Long normalization near Integer.MAX_VALUE * 100 boundary without 32-bit int overflow
        long largeTotal = Integer.MAX_VALUE;
        long halfEarned = Integer.MAX_VALUE / 2L;
        assertEquals(50, WeightedScoreCalculator.normalizeScorePercent(halfEarned, largeTotal));
        assertEquals(100, WeightedScoreCalculator.normalizeScorePercent(largeTotal, largeTotal));

        assertThrows(IllegalArgumentException.class, () -> WeightedScoreCalculator.calculate(0, maxCases));
        assertThrows(IllegalArgumentException.class, () -> WeightedScoreCalculator.calculate(101, maxCases));
    }

    private static GradedTestCaseResult caseResult(String id, int weight, boolean passed) {
        return new GradedTestCaseResult(
                id,
                1,
                true,
                weight,
                passed ? GradedTestCaseOutcome.PASSED : GradedTestCaseOutcome.WRONG_ANSWER,
                passed,
                10L,
                0,
                MemoryClassificationReason.NONE,
                OutputDiagnosticsStatus.clean(false),
                "in",
                "out",
                "out",
                ""
        );
    }
}
