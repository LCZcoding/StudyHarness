package com.lcz.aiagentstudy.model;

import java.time.OffsetDateTime;
import java.util.UUID;

public record StudyDocument(UUID id, String filename, Format format, int pageCount, OffsetDateTime createdAt) {
    public enum Format {
        PDF, PPT, PPTX
    }
}
