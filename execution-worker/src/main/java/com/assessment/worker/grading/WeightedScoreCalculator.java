package com.assessment.worker.grading;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * Overflow-safe integer weighted scoring using {@code long} accumulation and
 * {@link BigDecimal} {@link RoundingMode#HALF_UP} percentage normalization to {@code [0, 100]}.
 */
public final class WeightedScoreCalculator {

    public static final int MIN_WEIGHT = 1;
    public static final int MAX_WEIGHT = 1_000;
    public static final int MAX_TOTAL_WEIGHT = 25_000;
    public static final int MIN_PASSING_SCORE_PERCENT = 1;
    public static final int MAX_PASSING_SCORE_PERCENT = 100;

    public record WeightedScoreSummary(
            long earnedWeight,
            long totalWeight,
            int scorePercent,
            int passingScorePercent,
            boolean passed,
            int passedCount,
            int totalCount
    ) {
    }

    private WeightedScoreCalculator() {
    }

    public static WeightedScoreSummary calculate(int passingScorePercent, List<GradedTestCaseResult> results) {
        if (passingScorePercent < MIN_PASSING_SCORE_PERCENT || passingScorePercent > MAX_PASSING_SCORE_PERCENT) {
            throw new IllegalArgumentException(
                    "passingScorePercent must be between " + MIN_PASSING_SCORE_PERCENT + " and " + MAX_PASSING_SCORE_PERCENT);
        }
        Objects.requireNonNull(results, "results must not be null");
        if (results.isEmpty()) {
            throw new IllegalArgumentException("results must not be empty");
        }

        long earnedWeight = 0L;
        long totalWeight = 0L;
        int passedCount = 0;

        for (GradedTestCaseResult r : results) {
            Objects.requireNonNull(r, "result entry must not be null");
            totalWeight = Math.addExact(totalWeight, r.weight());
            if (r.passed()) {
                earnedWeight = Math.addExact(earnedWeight, r.weight());
                passedCount++;
            }
        }
        if (totalWeight <= 0L) {
            throw new IllegalArgumentException("totalWeight must be positive");
        }

        int scorePercent = normalizeScorePercent(earnedWeight, totalWeight);
        boolean passed = scorePercent >= passingScorePercent;
        return new WeightedScoreSummary(
                earnedWeight,
                totalWeight,
                scorePercent,
                passingScorePercent,
                passed,
                passedCount,
                results.size()
        );
    }

    static int normalizeScorePercent(long earnedWeight, long totalWeight) {
        if (earnedWeight < 0L || totalWeight <= 0L || earnedWeight > totalWeight) {
            throw new IllegalArgumentException("Invalid weights: earned=" + earnedWeight + ", total=" + totalWeight);
        }
        return BigDecimal.valueOf(earnedWeight)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(totalWeight), 0, RoundingMode.HALF_UP)
                .intValueExact();
    }
}
