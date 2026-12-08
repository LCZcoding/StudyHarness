package com.lcz.aiagentstudy.controller;

import com.lcz.aiagentstudy.exception.ForbiddenException;
import com.lcz.aiagentstudy.model.MaterialMove;
import com.lcz.aiagentstudy.model.StudyDocument;
import com.lcz.aiagentstudy.repository.MaterialFolderRepository;
import com.lcz.aiagentstudy.repository.StudyDocumentRepository;
import com.lcz.aiagentstudy.service.StudyDocumentService;
import com.lcz.aiagentstudy.web.CurrentUserResolver;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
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
    private final StudyDocumentRepository documents;

    public record PageText(String text) {
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<StudyDocument> upload(@RequestParam("file") MultipartFile file,
                                                @RequestParam(value = "folderId", required = false) UUID folderId,
                                                HttpServletRequest request) throws IOException {
        UUID userId = currentUserResolver.requireUserId(request);
        folders.requireDestination(userId, folderId);
        StudyDocument document;
        try (var input = file.getInputStream()) {
            document = documentService.importFile(userId, file.getOriginalFilename(), input, file.getSize(), folderId);
        }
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

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id, HttpServletRequest request) {
        documentService.delete(currentUserResolver.requireUserId(request), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}")
    public StudyDocument detail(@PathVariable UUID id, HttpServletRequest request) {
        return documentService.requireOwned(currentUserResolver.requireUserId(request), id);
    }

    @GetMapping("/{id}/preview-pdf")
    public ResponseEntity<Resource> pdf(@PathVariable UUID id, HttpServletRequest request) {
        UUID userId = currentUserResolver.requireUserId(request);
        StudyDocument document = documentService.requireOwned(userId, id);
        if (document.format() != StudyDocument.Format.PDF) return ResponseEntity.notFound().build();
        boolean ranged = request.getHeader(HttpHeaders.RANGE) != null;
        Resource resource = documents.findOwnedPdf(userId, id, ranged)
                .orElseThrow(() -> new ForbiddenException("资料不存在或无权访问"));
        // Spring MVC serves single and multipart byte ranges from the Resource.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PDF).body(resource);
    }

    public record SlideText(String text, List<StudyDocumentService.TextBox> boxes) {
    }

    @GetMapping("/{id}/pages/{page}/slide-page")
    public ResponseEntity<MultiValueMap<String, Object>> slidePage(@PathVariable UUID id, @PathVariable int page,
                                                                   @RequestParam(defaultValue = "false") boolean prefetch,
                                                                   HttpServletRequest request) {
        var preview = documentService.slidePage(currentUserResolver.requireUserId(request), id, page, prefetch);
        if (preview == null) return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        var image = new ByteArrayResource(preview.png()) {
            @Override
            public String getFilename() {
                return "slide.png";
            }
        };
        var imageHeaders = new HttpHeaders();
        imageHeaders.setContentType(MediaType.IMAGE_PNG);
        var textHeaders = new HttpHeaders();
        textHeaders.setContentType(MediaType.APPLICATION_JSON);
        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("image", new HttpEntity<>(image, imageHeaders));
        parts.add("metadata", new HttpEntity<>(new SlideText(preview.text(), preview.boxes()), textHeaders));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.MULTIPART_FORM_DATA).body(parts);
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
