package com.lcz.aiagentstudy.repository;

import com.lcz.aiagentstudy.model.StudyDocument;
import com.lcz.aiagentstudy.model.StudyDocument.Format;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Repository
@RequiredArgsConstructor
public class StudyDocumentRepository {
    private static final int PDF_READ_CHUNK = 256 * 1024;
    private static final String COLUMNS = "id, filename, format, page_count, created_at, folder_id";
    private static final RowMapper<StudyDocument> DOCUMENT = (rs, rowNum) -> new StudyDocument(
            rs.getObject("id", UUID.class), rs.getString("filename"), Format.valueOf(rs.getString("format")),
            rs.getInt("page_count"), rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("folder_id", UUID.class));

    private final JdbcTemplate jdbc;
    private final Semaphore fullPdfReads = new Semaphore(1, true);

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

    @Transactional
    public boolean deleteOwned(UUID userId, UUID id) {
        if (jdbc.update("delete from t_study_document where user_id = ? and id = ?", userId, id) == 0) {
            return false;
        }
        jdbc.update("""
                delete from t_annotation where user_id = ? and target_type = 'DOCUMENT' and target_id = ?
                """, userId, id.toString());
        return true;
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

    public Optional<Resource> findOwnedPdf(UUID userId, UUID id, boolean ranged) {
        return jdbc.query("""
                select octet_length(file_bytes) from t_study_document
                where user_id = ? and id = ? and format = 'PDF'
                """, (rs, row) -> pdfResource(userId, id, rs.getInt(1), ranged), userId, id).stream().findFirst();
    }

    private InputStream openFullPdf(UUID userId, UUID id, int length) throws IOException {
        try {
            if (!fullPdfReads.tryAcquire(10, TimeUnit.SECONDS)) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "PDF 下载繁忙，请稍后重试");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("PDF download interrupted", interrupted);
        }
        try {
            // PostgreSQL JDBC can buffer the BYTEA value. Release that memory and the DB connection
            // before serving the response to the browser. The temporary file is removed on close.
            Path file = Files.createTempFile("study-pdf-", ".tmp");
            boolean opened = false;
            try {
                Long copied = jdbc.query("""
                        select file_bytes from t_study_document
                        where user_id = ? and id = ? and format = 'PDF'
                        """, (ResultSetExtractor<Long>) rs -> {
                    if (!rs.next()) return null;
                    try (InputStream input = rs.getBinaryStream(1); var output = Files.newOutputStream(file)) {
                        return input.transferTo(output);
                    } catch (IOException error) {
                        throw new UncheckedIOException(error);
                    }
                }, userId, id);
                if (copied == null || copied != length) throw new IOException("Stored PDF size changed");
                InputStream input = Files.newInputStream(file, StandardOpenOption.DELETE_ON_CLOSE);
                opened = true;
                return input;
            } catch (UncheckedIOException error) {
                throw error.getCause();
            } finally {
                if (!opened) Files.deleteIfExists(file);
            }
        } finally {
            fullPdfReads.release();
        }
    }

    private Resource pdfResource(UUID userId, UUID id, int length, boolean ranged) {
        return new AbstractResource() {
            @Override
            public String getDescription() {
                return "Stored PDF " + id;
            }

            @Override
            public long contentLength() {
                return length;
            }

            @Override
            public InputStream getInputStream() throws IOException {
                if (!ranged) return openFullPdf(userId, id, length);
                return new BufferedInputStream(new InputStream() {
                    private int position;

                    @Override
                    public int read() {
                        byte[] one = new byte[1];
                        return read(one, 0, 1) == -1 ? -1 : Byte.toUnsignedInt(one[0]);
                    }

                    @Override
                    public int read(byte[] target, int offset, int size) {
                        Objects.checkFromIndexSize(offset, size, target.length);
                        if (size == 0) return 0;
                        if (position >= length) return -1;

                        int count = Math.min(Math.min(size, length - position), PDF_READ_CHUNK);
                        byte[] bytes = jdbc.queryForObject("""
                                select substring(file_bytes from ? for ?) from t_study_document
                                where user_id = ? and id = ? and format = 'PDF'
                                """, byte[].class, position + 1, count, userId, id);
                        System.arraycopy(bytes, 0, target, offset, bytes.length);
                        position += bytes.length;
                        return bytes.length;
                    }

                    @Override
                    public long skip(long count) {
                        int skipped = (int) Math.max(0, Math.min(count, length - position));
                        position += skipped;
                        return skipped;
                    }
                }, PDF_READ_CHUNK);
            }
        };
    }
}
