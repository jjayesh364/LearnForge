package com.assessment.platform.repository;

import com.assessment.platform.dto.CourseStudioDtos;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AdminCurriculumJdbcRepository {

    private static final int REORDER_OFFSET = 100_000;

    private final JdbcTemplate jdbcTemplate;

    public AdminCurriculumJdbcRepository(@Qualifier("jdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<CourseStudioDtos.ChapterResponse> listChapters(UUID versionId) {
        return jdbcTemplate.query("""
                SELECT id, course_version_id, lineage_id, chapter_order, title, summary, created_at, updated_at
                FROM public.chapters
                WHERE course_version_id = ?
                ORDER BY chapter_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapChapter(rs),
                versionId);
    }

    public Optional<CourseStudioDtos.ChapterResponse> findChapterById(UUID chapterId) {
        List<CourseStudioDtos.ChapterResponse> rows = jdbcTemplate.query("""
                SELECT id, course_version_id, lineage_id, chapter_order, title, summary, created_at, updated_at
                FROM public.chapters
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapChapter(rs),
                chapterId);
        return rows.stream().findFirst();
    }

    public int nextChapterOrder(UUID versionId) {
        Integer next = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(chapter_order), 0) + 1 FROM public.chapters WHERE course_version_id = ?",
                Integer.class,
                versionId);
        return next == null ? 1 : next;
    }

    public CourseStudioDtos.ChapterResponse insertChapter(
            UUID chapterId,
            UUID versionId,
            UUID lineageId,
            int order,
            String title,
            String summary) {
        jdbcTemplate.update("""
                INSERT INTO public.chapters (
                    id, course_version_id, lineage_id, chapter_order, title, summary, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                chapterId, versionId, lineageId, order, title, summary);
        return findChapterById(chapterId).orElseThrow();
    }

    public CourseStudioDtos.ChapterResponse updateChapter(UUID chapterId, String title, String summary) {
        jdbcTemplate.update("""
                UPDATE public.chapters
                SET title = ?, summary = ?, updated_at = NOW()
                WHERE id = ?
                """,
                title, summary, chapterId);
        return findChapterById(chapterId).orElseThrow();
    }

    public int deleteChapter(UUID chapterId) {
        return jdbcTemplate.update("DELETE FROM public.chapters WHERE id = ?", chapterId);
    }

    public void reorderChapters(UUID versionId, List<UUID> orderedIds) {
        // Two-pass update avoids violating UNIQUE (course_version_id, chapter_order) while keeping >= 1 check valid.
        jdbcTemplate.update(
                "UPDATE public.chapters SET chapter_order = chapter_order + ? WHERE course_version_id = ?",
                REORDER_OFFSET,
                versionId);
        for (int idx = 0; idx < orderedIds.size(); idx++) {
            jdbcTemplate.update(
                    "UPDATE public.chapters SET chapter_order = ?, updated_at = NOW() WHERE id = ? AND course_version_id = ?",
                    idx + 1,
                    orderedIds.get(idx),
                    versionId);
        }
    }

    public List<CourseStudioDtos.LessonResponse> listLessons(UUID chapterId) {
        return jdbcTemplate.query("""
                SELECT id, chapter_id, lesson_order, title, content_markdown, created_at, updated_at
                FROM public.lessons
                WHERE chapter_id = ?
                ORDER BY lesson_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapLesson(rs),
                chapterId);
    }

    public Optional<CourseStudioDtos.LessonResponse> findLessonById(UUID lessonId) {
        List<CourseStudioDtos.LessonResponse> rows = jdbcTemplate.query("""
                SELECT id, chapter_id, lesson_order, title, content_markdown, created_at, updated_at
                FROM public.lessons
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapLesson(rs),
                lessonId);
        return rows.stream().findFirst();
    }

    public int nextLessonOrder(UUID chapterId) {
        Integer next = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(lesson_order), 0) + 1 FROM public.lessons WHERE chapter_id = ?",
                Integer.class,
                chapterId);
        return next == null ? 1 : next;
    }

    public CourseStudioDtos.LessonResponse insertLesson(
            UUID lessonId,
            UUID chapterId,
            int order,
            String title,
            String contentMarkdown) {
        jdbcTemplate.update("""
                INSERT INTO public.lessons (
                    id, chapter_id, lesson_order, title, content_markdown, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, NOW(), NOW())
                """,
                lessonId, chapterId, order, title, contentMarkdown == null ? "" : contentMarkdown);
        return findLessonById(lessonId).orElseThrow();
    }

    public CourseStudioDtos.LessonResponse updateLesson(UUID lessonId, String title, String contentMarkdown) {
        jdbcTemplate.update("""
                UPDATE public.lessons
                SET title = ?, content_markdown = ?, updated_at = NOW()
                WHERE id = ?
                """,
                title, contentMarkdown == null ? "" : contentMarkdown, lessonId);
        return findLessonById(lessonId).orElseThrow();
    }

    public int deleteLesson(UUID lessonId) {
        return jdbcTemplate.update("DELETE FROM public.lessons WHERE id = ?", lessonId);
    }

    public void reorderLessons(UUID chapterId, List<UUID> orderedIds) {
        jdbcTemplate.update(
                "UPDATE public.lessons SET lesson_order = lesson_order + ? WHERE chapter_id = ?",
                REORDER_OFFSET,
                chapterId);
        for (int idx = 0; idx < orderedIds.size(); idx++) {
            jdbcTemplate.update(
                    "UPDATE public.lessons SET lesson_order = ?, updated_at = NOW() WHERE id = ? AND chapter_id = ?",
                    idx + 1,
                    orderedIds.get(idx),
                    chapterId);
        }
    }

    public List<CourseStudioDtos.MaterialResponse> listMaterials(UUID lessonId) {
        return jdbcTemplate.query("""
                SELECT id, lesson_id, material_order, material_type, title, content_url, content_text, created_at, updated_at
                FROM public.learning_materials
                WHERE lesson_id = ?
                ORDER BY material_order ASC
                """,
                (rs, i) -> JdbcRowMappers.mapMaterial(rs),
                lessonId);
    }

    public Optional<CourseStudioDtos.MaterialResponse> findMaterialById(UUID materialId) {
        List<CourseStudioDtos.MaterialResponse> rows = jdbcTemplate.query("""
                SELECT id, lesson_id, material_order, material_type, title, content_url, content_text, created_at, updated_at
                FROM public.learning_materials
                WHERE id = ?
                """,
                (rs, i) -> JdbcRowMappers.mapMaterial(rs),
                materialId);
        return rows.stream().findFirst();
    }

    public int nextMaterialOrder(UUID lessonId) {
        Integer next = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(material_order), 0) + 1 FROM public.learning_materials WHERE lesson_id = ?",
                Integer.class,
                lessonId);
        return next == null ? 1 : next;
    }

    public CourseStudioDtos.MaterialResponse insertMaterial(
            UUID materialId,
            UUID lessonId,
            int order,
            String materialType,
            String title,
            String contentUrl,
            String contentText) {
        jdbcTemplate.update("""
                INSERT INTO public.learning_materials (
                    id, lesson_id, material_order, material_type, title, content_url, content_text, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                """,
                materialId, lessonId, order, materialType, title, contentUrl, contentText);
        return findMaterialById(materialId).orElseThrow();
    }

    public CourseStudioDtos.MaterialResponse updateMaterial(
            UUID materialId,
            String materialType,
            String title,
            String contentUrl,
            String contentText) {
        jdbcTemplate.update("""
                UPDATE public.learning_materials
                SET material_type = ?, title = ?, content_url = ?, content_text = ?, updated_at = NOW()
                WHERE id = ?
                """,
                materialType, title, contentUrl, contentText, materialId);
        return findMaterialById(materialId).orElseThrow();
    }

    public int deleteMaterial(UUID materialId) {
        return jdbcTemplate.update("DELETE FROM public.learning_materials WHERE id = ?", materialId);
    }
}
