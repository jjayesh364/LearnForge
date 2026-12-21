package com.assessment.platform.ai.extract;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.ai.upload")
public class SyllabusDocumentProperties {

    private long maxPdfBytes = 10L * 1024 * 1024;
    private int maxPdfPages = 40;
    private long maxPresentationBytes = 15L * 1024 * 1024;
    private int maxPresentationSlides = 150;
    private int maxTotalPresentationSlides = 4500;
    private long maxDocxBytes = 10L * 1024 * 1024;
    private long maxTextFileBytes = 2L * 1024 * 1024;
    private int maxStudyMaterialFiles = 30;
    private long maxTotalUploadBytes = 256L * 1024 * 1024;
    private int maxExtractedChars = 30_000;
    private int maxPresentationExtractedChars = 100_000;
    private int maxTotalPresentationExtractedChars = 2_000_000;
    private int maxTotalExtractedChars = 2_500_000;
    private long parserTimeoutMs = 15_000L;
    private int pptxMaxZipEntries = 500;
    private long pptxMaxEntryUncompressedBytes = 10L * 1024 * 1024;
    private long pptxMaxTotalUncompressedBytes = 32L * 1024 * 1024;
    private double pptxMinInflateRatio = 0.01d;

    public long getMaxPdfBytes() {
        return maxPdfBytes;
    }

    public void setMaxPdfBytes(long maxPdfBytes) {
        this.maxPdfBytes = maxPdfBytes;
    }

    public int getMaxPdfPages() {
        return maxPdfPages;
    }

    public void setMaxPdfPages(int maxPdfPages) {
        this.maxPdfPages = maxPdfPages;
    }

    public long getMaxPresentationBytes() {
        return maxPresentationBytes;
    }

    public void setMaxPresentationBytes(long maxPresentationBytes) {
        this.maxPresentationBytes = maxPresentationBytes;
    }

    public int getMaxPresentationSlides() {
        return maxPresentationSlides;
    }

    public void setMaxPresentationSlides(int maxPresentationSlides) {
        this.maxPresentationSlides = maxPresentationSlides;
    }

    public int getMaxTotalPresentationSlides() {
        return maxTotalPresentationSlides;
    }

    public void setMaxTotalPresentationSlides(int maxTotalPresentationSlides) {
        this.maxTotalPresentationSlides = maxTotalPresentationSlides;
    }

    public long getMaxDocxBytes() {
        return maxDocxBytes;
    }

    public void setMaxDocxBytes(long maxDocxBytes) {
        this.maxDocxBytes = maxDocxBytes;
    }

    public long getMaxTextFileBytes() {
        return maxTextFileBytes;
    }

    public void setMaxTextFileBytes(long maxTextFileBytes) {
        this.maxTextFileBytes = maxTextFileBytes;
    }

    public int getMaxStudyMaterialFiles() {
        return maxStudyMaterialFiles;
    }

    public void setMaxStudyMaterialFiles(int maxStudyMaterialFiles) {
        this.maxStudyMaterialFiles = maxStudyMaterialFiles;
    }

    public long getMaxTotalUploadBytes() {
        return maxTotalUploadBytes;
    }

    public void setMaxTotalUploadBytes(long maxTotalUploadBytes) {
        this.maxTotalUploadBytes = maxTotalUploadBytes;
    }

    public int getMaxExtractedChars() {
        return maxExtractedChars;
    }

    public void setMaxExtractedChars(int maxExtractedChars) {
        this.maxExtractedChars = maxExtractedChars;
    }

    public int getMaxPresentationExtractedChars() {
        return maxPresentationExtractedChars;
    }

    public void setMaxPresentationExtractedChars(int maxPresentationExtractedChars) {
        this.maxPresentationExtractedChars = maxPresentationExtractedChars;
    }

    public int getMaxTotalPresentationExtractedChars() {
        return maxTotalPresentationExtractedChars;
    }

    public void setMaxTotalPresentationExtractedChars(int maxTotalPresentationExtractedChars) {
        this.maxTotalPresentationExtractedChars = maxTotalPresentationExtractedChars;
    }

    public int getMaxTotalExtractedChars() {
        return maxTotalExtractedChars;
    }

    public void setMaxTotalExtractedChars(int maxTotalExtractedChars) {
        this.maxTotalExtractedChars = maxTotalExtractedChars;
    }

    public long getParserTimeoutMs() {
        return parserTimeoutMs;
    }

    public void setParserTimeoutMs(long parserTimeoutMs) {
        this.parserTimeoutMs = parserTimeoutMs;
    }

    public int getPptxMaxZipEntries() {
        return pptxMaxZipEntries;
    }

    public void setPptxMaxZipEntries(int pptxMaxZipEntries) {
        this.pptxMaxZipEntries = pptxMaxZipEntries;
    }

    public long getPptxMaxEntryUncompressedBytes() {
        return pptxMaxEntryUncompressedBytes;
    }

    public void setPptxMaxEntryUncompressedBytes(long pptxMaxEntryUncompressedBytes) {
        this.pptxMaxEntryUncompressedBytes = pptxMaxEntryUncompressedBytes;
    }

    public long getPptxMaxTotalUncompressedBytes() {
        return pptxMaxTotalUncompressedBytes;
    }

    public void setPptxMaxTotalUncompressedBytes(long pptxMaxTotalUncompressedBytes) {
        this.pptxMaxTotalUncompressedBytes = pptxMaxTotalUncompressedBytes;
    }

    public double getPptxMinInflateRatio() {
        return pptxMinInflateRatio;
    }

    public void setPptxMinInflateRatio(double pptxMinInflateRatio) {
        this.pptxMinInflateRatio = pptxMinInflateRatio;
    }
}
