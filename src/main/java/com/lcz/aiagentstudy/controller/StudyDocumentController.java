package com.lcz.aiagentstudy.controller;

import com.lcz.aiagentstudy.model.StudyDocument;
import com.lcz.aiagentstudy.service.StudyDocumentService;
import com.lcz.aiagentstudy.web.CurrentUserResolver;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/study-documents")
@RequiredArgsConstructor
public class StudyDocumentController {
    private final CurrentUserResolver currentUserResolver;
    private final StudyDocumentService documentService;

    public record PageText(String text) {
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<StudyDocument> upload(@RequestParam("file") MultipartFile file,
                                                HttpServletRequest request) throws IOException {
        UUID userId = currentUserResolver.requireUserId(request);
        StudyDocument document = documentService.importFile(userId, file.getOriginalFilename(), file.getBytes());
        return ResponseEntity.created(URI.create("/study-documents/" + document.id())).body(document);
    }

    @GetMapping
    public List<StudyDocument> list(HttpServletRequest request) {
        return documentService.list(currentUserResolver.requireUserId(request));
    }

    @GetMapping("/{id}")
    public StudyDocument detail(@PathVariable UUID id, HttpServletRequest request) {
        return documentService.requireOwned(currentUserResolver.requireUserId(request), id);
    }

    @GetMapping("/{id}/pages/{page}/text")
    public PageText pageText(@PathVariable UUID id, @PathVariable int page, HttpServletRequest request) {
        return new PageText(documentService.text(currentUserResolver.requireUserId(request), id, page));
    }

    @GetMapping("/{id}/pages/{page}/preview")
    public ResponseEntity<byte[]> preview(@PathVariable UUID id, @PathVariable int page, HttpServletRequest request) {
        byte[] image = documentService.preview(currentUserResolver.requireUserId(request), id, page, null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG).body(image);
    }
}
