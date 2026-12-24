package com.assessment.platform.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Structured coding problem specification extracted and validated before code/test generation
 * and before approval/publication. Explicitly distinguishes graph vertex/edge counts, edge
 * records, and source-target query lines so natural-language ambiguity cannot corrupt test oracles.
 */
public final class CodingProblemSpecification {

    private CodingProblemSpecification() {
    }

    public enum ProblemFamily {
        ARRAYS_AND_STRINGS,
        SORTING_AND_SEARCHING,
        LINKED_LISTS,
        STACKS_AND_QUEUES,
        TREES_AND_BST,
        GRAPHS_BFS_DFS_SHORTEST_PATH,
        RECURSION_AND_BACKTRACKING,
        DYNAMIC_PROGRAMMING,
        HASHING,
        FILE_HANDLING,
        OBJECT_ORIENTED_PROGRAMMING,
        BASIC_IO,
        CUSTOM
    }

    public enum IndexingConvention {
        ZERO_BASED,
        ONE_BASED,
        UNSPECIFIED
    }

    public record GraphInputSpec(
            boolean directed,
            boolean weighted,
            boolean hasSourceTargetQuery) {
    }

    public record StructuredSpec(
            ProblemFamily family,
            IndexingConvention indexing,
            GraphInputSpec graphSpec,
            String inputGrammar,
            String outputGrammar,
            String constraints,
            boolean valid,
            List<String> ambiguityErrors) {
    }

    public static StructuredSpec inferAndValidate(
            String title,
            String promptMarkdown,
            String inputFormat,
            String outputFormat,
            String constraintsText) {
        String combined = (safe(title) + " " + safe(promptMarkdown) + " " + safe(inputFormat) + " " + safe(outputFormat))
                .toLowerCase(Locale.ROOT);
        ProblemFamily family = classifyFamily(combined);
        IndexingConvention indexing = inferIndexing(combined);
        List<String> errors = new ArrayList<>();

        if (isBlank(title) || isBlank(promptMarkdown)) {
            errors.add("Problem specification requires non-blank title and problem statement.");
        }
        if (isBlank(inputFormat)) {
            errors.add("Problem specification requires an explicit input grammar/format.");
        }
        if (isBlank(outputFormat)) {
            errors.add("Problem specification requires an explicit output grammar/format.");
        }
        if (isBlank(constraintsText)) {
            errors.add("Problem specification requires explicit constraints and boundary conditions.");
        }

        GraphInputSpec graphSpec = null;
        if (family == ProblemFamily.GRAPHS_BFS_DFS_SHORTEST_PATH) {
            boolean directed = combined.contains("directed") && !combined.contains("undirected");
            boolean weighted = combined.contains("weighted") && !combined.contains("unweighted");
            boolean hasQuery = combined.contains("source") || combined.contains("start") || combined.contains("target")
                    || combined.contains("destination") || combined.contains("bfs distance");
            graphSpec = new GraphInputSpec(directed, weighted, hasQuery);

            String fmtLower = safe(inputFormat).toLowerCase(Locale.ROOT) + " " + safe(promptMarkdown).toLowerCase(Locale.ROOT);
            boolean hasEdgeSpec = fmtLower.contains("edge") || fmtLower.contains("u v") || fmtLower.contains("u and v");
            boolean hasVertexSpec = fmtLower.contains("vert") || fmtLower.contains("node");
            if (!hasVertexSpec || !hasEdgeSpec) {
                errors.add("Graph problem specification must explicitly distinguish vertex count, edge count, and edge records.");
            }
        }

        return new StructuredSpec(
                family,
                indexing,
                graphSpec,
                safe(inputFormat).trim(),
                safe(outputFormat).trim(),
                safe(constraintsText).trim(),
                errors.isEmpty(),
                List.copyOf(errors));
    }

    public static ProblemFamily classifyFamily(String lowerCombined) {
        if (lowerCombined.contains("bfs") || lowerCombined.contains("dfs") || lowerCombined.contains("shortest path")
                || lowerCombined.contains("degree counter") || (lowerCombined.contains("graph") && lowerCombined.contains("edge"))) {
            return ProblemFamily.GRAPHS_BFS_DFS_SHORTEST_PATH;
        }
        if (lowerCombined.contains("filewriter") || lowerCombined.contains("filereader")
                || (lowerCombined.contains("word") && lowerCombined.contains("character") && lowerCombined.contains("counter"))
                || lowerCombined.contains("text file")) {
            return ProblemFamily.FILE_HANDLING;
        }
        if (lowerCombined.contains("binary search tree") || lowerCombined.contains("bst") || lowerCombined.contains("binary tree")) {
            return ProblemFamily.TREES_AND_BST;
        }
        if (lowerCombined.contains("linked list")) {
            return ProblemFamily.LINKED_LISTS;
        }
        if (lowerCombined.contains("stack") || lowerCombined.contains("queue")) {
            return ProblemFamily.STACKS_AND_QUEUES;
        }
        if (lowerCombined.contains("dynamic programming") || lowerCombined.contains("knapsack") || lowerCombined.contains("dp")) {
            return ProblemFamily.DYNAMIC_PROGRAMMING;
        }
        if (lowerCombined.contains("recursion") || lowerCombined.contains("backtracking")) {
            return ProblemFamily.RECURSION_AND_BACKTRACKING;
        }
        if (lowerCombined.contains("sort") || lowerCombined.contains("binary search")) {
            return ProblemFamily.SORTING_AND_SEARCHING;
        }
        if (lowerCombined.contains("hashmap") || lowerCombined.contains("hashset") || lowerCombined.contains("hashing")) {
            return ProblemFamily.HASHING;
        }
        if (lowerCombined.contains("encapsulation") || lowerCombined.contains("inheritance") || lowerCombined.contains("polymorph")
                || lowerCombined.contains("overloading") || lowerCombined.contains("constructor")) {
            return ProblemFamily.OBJECT_ORIENTED_PROGRAMMING;
        }
        if (lowerCombined.contains("array") || lowerCombined.contains("string")) {
            return ProblemFamily.ARRAYS_AND_STRINGS;
        }
        return ProblemFamily.BASIC_IO;
    }

    private static IndexingConvention inferIndexing(String lower) {
        if (lower.contains("0-indexed") || lower.contains("0 to v-1") || lower.contains("0-based")) {
            return IndexingConvention.ZERO_BASED;
        }
        if (lower.contains("1-indexed") || lower.contains("1 to n") || lower.contains("1-based")) {
            return IndexingConvention.ONE_BASED;
        }
        return IndexingConvention.UNSPECIFIED;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
