package com.assessment.platform.ai.extract;

/**
 * Strategy interface isolating PDF, PowerPoint, and plain-text syllabus parsing from business services.
 */
public interface SyllabusDocumentExtractor {

    boolean supports(SyllabusDocumentInput input);

    ExtractedSyllabusDocument extract(SyllabusDocumentInput input);
}
