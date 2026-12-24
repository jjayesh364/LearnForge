package com.assessment.platform.service;

import com.assessment.platform.dto.AiCourseStudioDtos;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Deterministic field-level three-way merge engine for assessment repair proposals.
 * Compares Original (base snapshot at proposal creation), Proposed (AI/manual repair),
 * and Current (latest active assessment).
 */
public final class AssessmentThreeWayMerge {

    private AssessmentThreeWayMerge() {
    }

    public record FieldConflict(
            String field,
            String label,
            String originalValue,
            String currentValue,
            String proposedValue) {
    }

    public record ConflictReport(
            long baseRevisionNumber,
            long currentRevisionNumber,
            Instant baseUpdatedAt,
            Instant currentUpdatedAt,
            boolean contentChanged,
            List<String> changedInCurrent,
            List<String> autoMergedFields,
            List<String> sameValueFields,
            List<FieldConflict> conflictedFields,
            List<String> preservedFields) {
        public boolean hasConflicts() {
            return conflictedFields != null && !conflictedFields.isEmpty();
        }
    }

    public record CodingMergeResult(
            String status,
            AiCourseStudioDtos.SaveFullCodingProblemRequest mergedAssessment,
            ConflictReport report) {
    }

    public record AssessmentQuestionSnapshot(
            String questionType,
            String promptMarkdown,
            String explanationMarkdown,
            String difficulty,
            int points,
            boolean isActive,
            List<AiCourseStudioDtos.FullMcqQuestionOptionSafe> options) {
    }

    public record AssessmentSnapshot(
            String title,
            String instructionsMarkdown,
            int passingScorePercent,
            String reviewStatus,
            List<AssessmentQuestionSnapshot> questions) {
    }

    public record AssessmentMergeResult(
            String status,
            AssessmentSnapshot mergedAssessment,
            ConflictReport report) {
    }

    public static CodingMergeResult mergeCoding(
            AiCourseStudioDtos.SaveFullCodingProblemRequest originalInput,
            AiCourseStudioDtos.SaveFullCodingProblemRequest proposed,
            AiCourseStudioDtos.SaveFullCodingProblemRequest current,
            Map<String, String> resolutions,
            long baseRevision,
            long currentRevision,
            Instant baseUpdatedAt,
            Instant currentUpdatedAt) {
        AiCourseStudioDtos.SaveFullCodingProblemRequest original = originalInput != null ? originalInput : current;
        Map<String, String> res = resolutions != null ? resolutions : Map.of();

        List<String> changedInCurrent = new ArrayList<>();
        List<String> autoMerged = new ArrayList<>();
        List<String> sameValue = new ArrayList<>();
        List<FieldConflict> conflicts = new ArrayList<>();
        List<String> preserved = new ArrayList<>();

        String title = mergeField("title", "Title", original.title(), current.title(), proposed.title(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        String prompt = mergeField("problemStatement", "Problem Statement", original.promptMarkdown(), current.promptMarkdown(), proposed.promptMarkdown(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        String inputFmt = mergeField("inputFormat", "Input Format", original.inputFormat(), current.inputFormat(), proposed.inputFormat(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        String outputFmt = mergeField("outputFormat", "Output Format", original.outputFormat(), current.outputFormat(), proposed.outputFormat(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        String constraints = mergeField("constraintsText", "Constraints", original.constraintsText(), current.constraintsText(), proposed.constraintsText(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        String difficulty = mergeField("difficulty", "Difficulty", original.difficulty(), current.difficulty(), proposed.difficulty(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        Integer passing = mergeField("passingScorePercent", "Passing Score (%)", original.passingScorePercent(), current.passingScorePercent(), proposed.passingScorePercent(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        Integer timeLimit = mergeField("timeLimitMs", "Time Limit (ms)", original.timeLimitMs(), current.timeLimitMs(), proposed.timeLimitMs(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        Integer memLimit = mergeField("memoryLimitMb", "Memory Limit (MB)", original.memoryLimitMb(), current.memoryLimitMb(), proposed.memoryLimitMb(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        String starter = mergeField("starterCode", "Starter Code", original.starterCode(), current.starterCode(), proposed.starterCode(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        String ref = mergeField("referenceSolution", "Reference Solution", original.referenceSolutionCode(), current.referenceSolutionCode(), proposed.referenceSolutionCode(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> pubCases = mergeField("publicTestCases", "Public Test Cases", original.publicTestCases(), current.publicTestCases(), proposed.publicTestCases(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        List<AiCourseStudioDtos.SaveCodingTestCaseItemRequest> hidCases = mergeField("hiddenTestCases", "Hidden Test Cases", original.hiddenTestCases(), current.hiddenTestCases(), proposed.hiddenTestCases(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);

        AiCourseStudioDtos.SaveFullCodingProblemRequest merged = new AiCourseStudioDtos.SaveFullCodingProblemRequest(
                title, prompt, inputFmt, outputFmt, constraints, difficulty,
                starter, ref, passing, timeLimit, memLimit, pubCases, hidCases);

        boolean contentChanged = !changedInCurrent.isEmpty() || baseRevision != currentRevision;
        boolean stale = baseRevision != currentRevision || !Objects.equals(baseUpdatedAt, currentUpdatedAt);
        String status = !stale ? "PENDING" : (conflicts.isEmpty() ? "REBASE_AVAILABLE" : "CONFLICT_REVIEW_REQUIRED");

        ConflictReport report = new ConflictReport(
                baseRevision, currentRevision, baseUpdatedAt, currentUpdatedAt,
                contentChanged, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        return new CodingMergeResult(status, merged, report);
    }

    public static AssessmentMergeResult mergeAssessment(
            AssessmentSnapshot originalInput,
            AssessmentSnapshot proposed,
            AssessmentSnapshot current,
            Map<String, String> resolutions,
            long baseRevision,
            long currentRevision,
            Instant baseUpdatedAt,
            Instant currentUpdatedAt) {
        AssessmentSnapshot original = originalInput != null ? originalInput : current;
        Map<String, String> res = resolutions != null ? resolutions : Map.of();

        List<String> changedInCurrent = new ArrayList<>();
        List<String> autoMerged = new ArrayList<>();
        List<String> sameValue = new ArrayList<>();
        List<FieldConflict> conflicts = new ArrayList<>();
        List<String> preserved = new ArrayList<>();

        String title = mergeField("title", "Title", original.title(), current.title(), proposed.title(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        String instructions = mergeField("instructionsMarkdown", "Instructions", original.instructionsMarkdown(), current.instructionsMarkdown(), proposed.instructionsMarkdown(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        Integer passing = mergeField("passingScorePercent", "Passing Score (%)", original.passingScorePercent(), current.passingScorePercent(), proposed.passingScorePercent(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        String reviewStatus = mergeField("reviewStatus", "Review Status", original.reviewStatus(), current.reviewStatus(), proposed.reviewStatus(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        List<AssessmentQuestionSnapshot> questions = mergeField("questions", "Questions", original.questions(), current.questions(), proposed.questions(), res, changedInCurrent, autoMerged, sameValue, conflicts, preserved);

        AssessmentSnapshot merged = new AssessmentSnapshot(title, instructions, passing, reviewStatus, questions);
        boolean contentChanged = !changedInCurrent.isEmpty() || baseRevision != currentRevision;
        boolean stale = baseRevision != currentRevision || !Objects.equals(baseUpdatedAt, currentUpdatedAt);
        String status = !stale ? "PENDING" : (conflicts.isEmpty() ? "REBASE_AVAILABLE" : "CONFLICT_REVIEW_REQUIRED");

        ConflictReport report = new ConflictReport(
                baseRevision, currentRevision, baseUpdatedAt, currentUpdatedAt,
                contentChanged, changedInCurrent, autoMerged, sameValue, conflicts, preserved);
        return new AssessmentMergeResult(status, merged, report);
    }

    private static <T> T mergeField(
            String key,
            String label,
            T original,
            T current,
            T proposed,
            Map<String, String> resolutions,
            List<String> changedInCurrent,
            List<String> autoMerged,
            List<String> sameValue,
            List<FieldConflict> conflicts,
            List<String> preserved) {
        boolean currentChanged = !Objects.equals(original, current);
        boolean proposedChanged = !Objects.equals(original, proposed);

        if (currentChanged) {
            changedInCurrent.add(key);
        }
        if (!proposedChanged) {
            preserved.add(key);
            return current;
        }
        if (!currentChanged) {
            autoMerged.add(key);
            return proposed;
        }
        if (Objects.equals(current, proposed)) {
            sameValue.add(key);
            return current;
        }
        String choice = resolutions.get(key);
        if ("PROPOSED".equalsIgnoreCase(choice)) {
            autoMerged.add(key);
            return proposed;
        }
        if ("CURRENT".equalsIgnoreCase(choice)) {
            preserved.add(key);
            return current;
        }
        conflicts.add(new FieldConflict(key, label, stringify(original), stringify(current), stringify(proposed)));
        return current;
    }

    private static String stringify(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof List<?> list) {
            return list.size() + " item(s): " + list;
        }
        return String.valueOf(value);
    }
}
