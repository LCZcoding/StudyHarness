package com.lcz.aiagentstudy.controller;

import com.lcz.aiagentstudy.model.MaterialMove;
import com.lcz.aiagentstudy.model.StudyDocument;
import com.lcz.aiagentstudy.repository.MaterialFolderRepository;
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
    private final MaterialFolderRepository folders;

    public record PageText(String text) {
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<StudyDocument> upload(@RequestParam("file") MultipartFile file,
                                                @RequestParam(value = "folderId", required = false) UUID folderId,
                                                HttpServletRequest request) throws IOException {
        UUID userId = currentUserResolver.requireUserId(request);
        folders.requireDestination(userId, folderId);
        StudyDocument document = documentService.importFile(userId, file.getOriginalFilename(), file.getBytes(), folderId);
        return ResponseEntity.created(URI.create("/study-documents/" + document.id())).body(document);
    }

    @GetMapping
    public List<StudyDocument> list(HttpServletRequest request) {
        return documentService.list(currentUserResolver.requireUserId(request));
    }

    @PatchMapping("/{id}/folder")
    public ResponseEntity<Void> move(@PathVariable UUID id, @RequestBody MaterialMove body,
                                     HttpServletRequest request) {
        UUID userId = currentUserResolver.requireUserId(request);
        folders.requireDestination(userId, body.folderId());
        documentService.move(userId, id, body.folderId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}")
    public StudyDocument detail(@PathVariable UUID id, HttpServletRequest request) {
        return documentService.requireOwned(currentUserResolver.requireUserId(request), id);
    }

    @GetMapping("/{id}/pages/{page}/text")
    public PageText pageText(@PathVariable UUID id, @PathVariable int page, HttpServletRequest request) {
        return new PageText(documentService.text(currentUserResolver.requireUserId(request), id, page));
    }

    @GetMapping("/{id}/pages/{page}/text-layer")
    public PageTextLayer pageTextLayer(@PathVariable UUID id, @PathVariable int page, HttpServletRequest request) {
        return new PageTextLayer(documentService.textLayer(currentUserResolver.requireUserId(request), id, page));
    }

    public record PageTextLayer(List<StudyDocumentService.TextBox> boxes) {
    }

    @GetMapping("/{id}/pages/{page}/preview")
    public ResponseEntity<byte[]> preview(@PathVariable UUID id, @PathVariable int page, HttpServletRequest request) {
        byte[] image = documentService.preview(currentUserResolver.requireUserId(request), id, page);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG).body(image);
    }
}
