package com.lcz.aiagentstudy.model;

import java.time.OffsetDateTime;
import java.util.UUID;

public record StudyDocument(UUID id, String filename, Format format, int pageCount, OffsetDateTime createdAt,
                            UUID folderId) {
    public StudyDocument(UUID id, String filename, Format format, int pageCount, OffsetDateTime createdAt) {
        this(id, filename, format, pageCount, createdAt, null);
    }

    public enum Format {
        PDF, PPT, PPTX
    }
}
