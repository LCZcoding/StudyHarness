package com.lcz.aiagentstudy.controller;

import com.lcz.aiagentstudy.exception.ForbiddenException;
import com.lcz.aiagentstudy.model.StudyDocument;
import com.lcz.aiagentstudy.repository.MaterialFolderRepository;
import com.lcz.aiagentstudy.repository.StudyDocumentRepository;
import com.lcz.aiagentstudy.service.StudyDocumentService;
import com.lcz.aiagentstudy.web.CurrentUserResolver;
import com.lcz.aiagentstudy.web.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StudyDocumentPdfControllerTest {
    private final UUID userId = UUID.randomUUID();
    private final UUID documentId = UUID.randomUUID();
    private final CurrentUserResolver user = mock(CurrentUserResolver.class);
    private final StudyDocumentService service = mock(StudyDocumentService.class);
    private final StudyDocumentRepository repository = mock(StudyDocumentRepository.class);
    private final String url = "/study-documents/" + documentId + "/preview-pdf";

    @Test
    void returnsRequestedPdfBytesAndRejectsAnUnsatisfiableRange() throws Exception {
        var pdf = new StudyDocument(documentId, "notes.pdf", StudyDocument.Format.PDF, 1, OffsetDateTime.now());
        when(user.requireUserId(any())).thenReturn(userId);
        when(service.requireOwned(userId, documentId)).thenReturn(pdf);
        when(repository.findOwnedPdf(userId, documentId, true))
                .thenReturn(Optional.of(new ByteArrayResource(new byte[]{1, 2, 3, 4, 5})));
        var mvc = mvc();

        mvc.perform(get(url).header("Range", "bytes=1-3"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Accept-Ranges", "bytes"))
                .andExpect(header().string("Content-Range", "bytes 1-3/5"))
                .andExpect(content().bytes(new byte[]{2, 3, 4}));
        mvc.perform(get(url).header("Range", "bytes=5-10"))
                .andExpect(status().isRequestedRangeNotSatisfiable())
                .andExpect(header().string("Content-Range", "bytes */5"));
    }

    @Test
    void returnsTheFullOwnedPdfWithItsLengthForDownloadProgress() throws Exception {
        byte[] bytes = {1, 2, 3, 4, 5};
        var pdf = new StudyDocument(documentId, "notes.pdf", StudyDocument.Format.PDF, 1, OffsetDateTime.now());
        when(user.requireUserId(any())).thenReturn(userId);
        when(service.requireOwned(userId, documentId)).thenReturn(pdf);
        var jdbc = mock(JdbcTemplate.class);
        var length = mock(ResultSet.class);
        when(length.getInt(1)).thenReturn(bytes.length);
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Resource>>any(), eq(userId), eq(documentId)))
                .thenAnswer(call -> {
                    RowMapper<Resource> mapper = call.getArgument(1);
                    return List.of(mapper.mapRow(length, 0));
                });
        var source = mock(ResultSet.class);
        when(source.next()).thenReturn(true);
        when(source.getBinaryStream(1)).thenReturn(new ByteArrayInputStream(bytes));
        when(jdbc.query(anyString(), ArgumentMatchers.<ResultSetExtractor<Long>>any(), eq(userId), eq(documentId)))
                .thenAnswer(call -> {
                    ResultSetExtractor<Long> extractor = call.getArgument(1);
                    return extractor.extractData(source);
                });

        mvc(new StudyDocumentRepository(jdbc)).perform(get(url))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Length", "5"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().bytes(bytes));
        verify(jdbc).query(startsWith("select octet_length(file_bytes)"),
                ArgumentMatchers.<RowMapper<Resource>>any(), eq(userId), eq(documentId));
        verify(jdbc).query(startsWith("select file_bytes"), ArgumentMatchers.<ResultSetExtractor<Long>>any(),
                eq(userId), eq(documentId));
        verifyNoMoreInteractions(jdbc);
    }

    @Test
    void checksOwnershipBeforeOpeningEitherPreviewSource() throws Exception {
        when(user.requireUserId(any())).thenReturn(userId);
        when(service.requireOwned(userId, documentId)).thenThrow(new ForbiddenException("无权访问"));

        var mvc = mvc();
        mvc.perform(get(url)).andExpect(status().isForbidden());
        mvc.perform(get(url).header("Range", "bytes=0-1")).andExpect(status().isForbidden());
        verifyNoInteractions(repository);
    }

    @Test
    void deletesOnlyOnBehalfOfTheSignedInUser() throws Exception {
        var missing = UUID.randomUUID();
        when(user.requireUserId(any())).thenReturn(userId);
        doThrow(new ForbiddenException("资料不存在或无权访问")).when(service).delete(userId, missing);

        var mvc = mvc();
        mvc.perform(delete("/study-documents/" + documentId)).andExpect(status().isNoContent());
        mvc.perform(delete("/study-documents/" + missing)).andExpect(status().isForbidden());
        verify(service).delete(userId, documentId);
    }

    @Test
    void returnsTheOriginalSlideImageTextAndCoordinatesTogether() throws Exception {
        when(user.requireUserId(any())).thenReturn(userId);
        var boxes = List.of(new StudyDocumentService.TextBox(0, 5, 0.1f, 0.2f, 0.3f, 0.1f));
        when(service.slidePage(userId, documentId, 1, false))
                .thenReturn(new StudyDocumentService.PagePreview(new byte[]{1, 2, 3}, "Slide", boxes));

        mvc().perform(get("/study-documents/" + documentId + "/pages/1/slide-page"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("multipart/form-data;boundary=")))
                .andExpect(content().string(containsString("filename=\"slide.png\"")))
                .andExpect(content().string(containsString("\"text\":\"Slide\"")))
                .andExpect(content().string(containsString("\"start\":0")));
    }

    @Test
    void skipsABackgroundRequestWhenTheRendererIsBusy() throws Exception {
        when(user.requireUserId(any())).thenReturn(userId);

        mvc().perform(get("/study-documents/" + documentId + "/pages/2/slide-page").param("prefetch", "true"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        verify(service).slidePage(userId, documentId, 2, true);
    }

    private MockMvc mvc() {
        return mvc(repository);
    }

    private MockMvc mvc(StudyDocumentRepository documents) {
        return MockMvcBuilders.standaloneSetup(new StudyDocumentController(user, service,
                        mock(MaterialFolderRepository.class), documents))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }
}
