package com.lcz.aiagentstudy.repository;

import com.lcz.aiagentstudy.model.StudyDocument;
import com.lcz.aiagentstudy.model.StudyDocument.Format;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class StudyDocumentRepository {
    private static final String COLUMNS = "id, filename, format, page_count, created_at, folder_id";
    private static final RowMapper<StudyDocument> DOCUMENT = (rs, rowNum) -> new StudyDocument(
            rs.getObject("id", UUID.class), rs.getString("filename"), Format.valueOf(rs.getString("format")),
            rs.getInt("page_count"), rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("folder_id", UUID.class));

    private final JdbcTemplate jdbc;

    public record Source(StudyDocument document, byte[] bytes) {
    }

    public StudyDocument insert(UUID userId, String filename, Format format, int pageCount, byte[] bytes,
                                UUID folderId) {
        return jdbc.queryForObject("""
                insert into t_study_document (user_id, filename, format, page_count, file_bytes, folder_id)
                values (?, ?, ?, ?, ?, ?) returning
                """ + COLUMNS, DOCUMENT, userId, filename, format.name(), pageCount, bytes, folderId);
    }

    public boolean move(UUID userId, UUID id, UUID folderId) {
        return jdbc.update("update t_study_document set folder_id = ? where user_id = ? and id = ?",
                folderId, userId, id) == 1;
    }

    public List<StudyDocument> findByUser(UUID userId) {
        return jdbc.query("select " + COLUMNS + """
                 from t_study_document where user_id = ? order by created_at desc, id
                """, DOCUMENT, userId);
    }

    public Optional<StudyDocument> findOwned(UUID userId, UUID id) {
        return jdbc.query("select " + COLUMNS + " from t_study_document where user_id = ? and id = ?",
                DOCUMENT, userId, id).stream().findFirst();
    }

    public Optional<Source> findOwnedSource(UUID userId, UUID id) {
        return jdbc.query("select " + COLUMNS + ", file_bytes from t_study_document where user_id = ? and id = ?",
                (rs, rowNum) -> new Source(DOCUMENT.mapRow(rs, rowNum), rs.getBytes("file_bytes")),
                userId, id).stream().findFirst();
    }
}
