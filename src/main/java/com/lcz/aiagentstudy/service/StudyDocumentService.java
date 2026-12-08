package com.lcz.aiagentstudy.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.lcz.aiagentstudy.exception.BadRequestException;
import com.lcz.aiagentstudy.exception.ForbiddenException;
import com.lcz.aiagentstudy.model.StudyDocument;
import com.lcz.aiagentstudy.model.StudyDocument.Format;
import com.lcz.aiagentstudy.repository.StudyDocumentRepository;
import com.lcz.aiagentstudy.repository.StudyDocumentRepository.Source;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.sl.draw.Drawable;
import org.apache.poi.sl.extractor.SlideShowExtractor;
import org.apache.poi.sl.usermodel.Shape;
import org.apache.poi.sl.usermodel.Slide;
import org.apache.poi.sl.usermodel.SlideShow;
import org.apache.poi.sl.usermodel.TextParagraph;
import org.apache.poi.sl.usermodel.TextRun;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
public class StudyDocumentService {
    private static final int MAX_PAGES = 200;
    private static final int MAX_FILE_MB = 50;
    private static final int MAX_FILE_BYTES = MAX_FILE_MB * 1024 * 1024;
    private static final int MAX_PAGE_TEXT = 80_000;
    private static final int MAX_IMAGE_SIDE = 1500;
    private static final Duration CACHE_IDLE_TIMEOUT = Duration.ofMinutes(2);

    private final StudyDocumentRepository repository;
    private final Semaphore documentProcessing = new Semaphore(1, true);
    private final Cache<PageKey, PagePreview> previews = Caffeine.newBuilder()
            .maximumWeight(4L * 1024 * 1024)
            .weigher((PageKey key, PagePreview page) -> page.png().length + page.boxes().size() * 48
                    + (page.text() == null ? 0 : page.text().length() * 2) + 256)
            .expireAfterAccess(CACHE_IDLE_TIMEOUT)
            .build();
    private final Cache<PageKey, String> texts = Caffeine.newBuilder()
            .maximumWeight(2L * 1024 * 1024)
            .weigher((PageKey key, String text) -> text.length() * 2 + 256)
            .expireAfterAccess(CACHE_IDLE_TIMEOUT)
            .build();

    private record DocumentKey(UUID userId, UUID id) {
    }

    private record PageKey(DocumentKey document, int number) {
    }

    /** Half-open text offsets and fractions of the preview's width and height. */
    public record TextBox(int start, int end, float x, float y, float width, float height) {
    }

    public record PagePreview(byte[] png, String text, List<TextBox> boxes) {
    }

    public StudyDocument importFile(UUID userId, String originalFilename, InputStream input, long size, UUID folderId) {
        String filename = originalFilename == null ? "" : originalFilename.replace('\\', '/');
        filename = filename.substring(filename.lastIndexOf('/') + 1).strip();
        if (filename.length() > 255 || filename.codePoints().anyMatch(Character::isISOControl)) {
            throw new BadRequestException("文件名无效或过长");
        }
        if (size <= 0 || size > MAX_FILE_BYTES) {
            throw new BadRequestException("请选择 " + MAX_FILE_MB + " MB 以内的非空文件");
        }
        Format format = switch (filename.substring(Math.max(0, filename.lastIndexOf('.'))).toLowerCase(Locale.ROOT)) {
            case ".pdf" -> Format.PDF;
            case ".ppt" -> Format.PPT;
            case ".pptx" -> Format.PPTX;
            default -> throw new BadRequestException("只支持 .pdf、.ppt 和 .pptx");
        };
        String safeFilename = filename;
        return processDocument(() -> {
            byte[] bytes;
            try {
                bytes = input.readNBytes((int) size + 1);
            } catch (IOException e) {
                throw new BadRequestException("无法读取上传文件");
            }
            if (bytes.length != size) throw new BadRequestException("上传文件大小不符");
            int pages = countPages(format, prepareBytes(format, bytes));
            if (pages < 1 || pages > MAX_PAGES) throw new BadRequestException("文件须包含 1 至 200 页");
            return repository.insert(userId, safeFilename, format, pages, bytes, folderId);
        });
    }

    public List<StudyDocument> list(UUID userId) {
        return repository.findByUser(userId);
    }

    public StudyDocument requireOwned(UUID userId, UUID id) {
        return repository.findOwned(userId, id)
                .orElseThrow(() -> new ForbiddenException("资料不存在或无权访问"));
    }

    public void move(UUID userId, UUID id, UUID folderId) {
        if (!repository.move(userId, id, folderId)) {
            throw new ForbiddenException("资料不存在或无权访问");
        }
    }

    public void delete(UUID userId, UUID id) {
        if (!repository.deleteOwned(userId, id)) {
            throw new ForbiddenException("资料不存在或无权访问");
        }
        var document = new DocumentKey(userId, id);
        previews.asMap().keySet().removeIf(key -> key.document().equals(document));
        texts.asMap().keySet().removeIf(key -> key.document().equals(document));
    }

    public String text(UUID userId, UUID id, int page) {
        requireOwned(userId, id);
        return texts.get(new PageKey(new DocumentKey(userId, id), page),
                key -> processDocument(() -> extractPageText(key)));
    }

    private String extractPageText(PageKey key) {
        Source source = requirePage(key);
        try {
            return readPageText(source, key.number());
        } catch (IOException | RuntimeException e) {
            throw new BadRequestException("无法读取这一页的文字");
        }
    }

    private static String readPageText(Source source, int page) throws IOException {
        if (source.document().format() == Format.PDF) {
            try (PDDocument pdf = Loader.loadPDF(source.bytes())) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setSortByPosition(true);
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                return normalizePageText(stripper.getText(pdf));
            }
        }
        try (SlideShow<?, ?> slides = openSlides(source.document().format(), source.bytes())) {
            return normalizePageText(slideText(slides, page));
        }
    }

    public byte[] preview(UUID userId, UUID id, int page) {
        requireOwned(userId, id);
        return pagePreview(userId, id, page, false).png();
    }

    public List<TextBox> textLayer(UUID userId, UUID id, int page) {
        requireOwned(userId, id);
        return pagePreview(userId, id, page, false).boxes();
    }

    public PagePreview slidePage(UUID userId, UUID id, int page, boolean prefetch) {
        if (requireOwned(userId, id).format() == Format.PDF) {
            throw new BadRequestException("该资料不是 PowerPoint 文件");
        }
        return pagePreview(userId, id, page, prefetch);
    }

    private PagePreview pagePreview(UUID userId, UUID id, int page, boolean prefetch) {
        PageKey key = new PageKey(new DocumentKey(userId, id), page);
        PagePreview preview = previews.get(key, pageKey -> processDocument(prefetch, () -> renderPreview(pageKey)));
        if (preview != null && preview.text() != null) texts.put(key, preview.text());
        return preview;
    }

    private <T> T processDocument(Supplier<T> operation) {
        return processDocument(false, operation);
    }

    private <T> T processDocument(boolean prefetch, Supplier<T> operation) {
        try {
            // A zero-timeout timed acquire honors the semaphore's foreground queue.
            if (!documentProcessing.tryAcquire(prefetch ? 0 : 10, TimeUnit.SECONDS)) {
                if (prefetch) return null;
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "文档处理繁忙，请稍后重试");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "文档处理已中断");
        }
        try {
            return operation.get();
        } finally {
            documentProcessing.release();
        }
    }

    public byte[] visionImage(UUID userId, UUID id, int page, DocumentAnchor.Region region) {
        byte[] png = preview(userId, id, page);
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
            try {
                return encode(region == null ? image : region.crop(image), "jpeg");
            } finally {
                image.flush();
            }
        } catch (IOException | RuntimeException e) {
            throw new BadRequestException("无法读取用于提问的页面图像");
        }
    }

    private PagePreview renderPreview(PageKey key) {
        Source source = requirePage(key);
        try {
            if (source.document().format() == Format.PDF) {
                try (PDDocument pdf = Loader.loadPDF(source.bytes())) {
                    var box = pdf.getPage(key.number() - 1).getCropBox();
                    PDFRenderer renderer = new PDFRenderer(pdf);
                    renderer.setSubsamplingAllowed(true);
                    return encodePreview(renderer.renderImage(key.number() - 1,
                            (float) imageScale(box.getWidth(), box.getHeight())), List.of());
                }
            }
            return renderSlide(source, key.number(), texts.getIfPresent(key));
        } catch (IOException | RuntimeException e) {
            throw new BadRequestException("无法生成这一页的预览");
        }
    }

    private Source requirePage(PageKey key) {
        var document = key.document();
        Source source = repository.findOwnedSource(document.userId(), document.id())
                .orElseThrow(() -> new ForbiddenException("资料不存在或无权访问"));
        if (key.number() < 1 || key.number() > source.document().pageCount()) {
            throw new BadRequestException("页码超出资料范围");
        }
        return new Source(source.document(), prepareBytes(source.document().format(), source.bytes()));
    }

    private static byte[] encode(BufferedImage image, String format) throws IOException {
        var output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, format, output)) {
            throw new IOException("Unsupported image format " + format);
        }
        return output.toByteArray();
    }

    private static byte[] prepareBytes(Format format, byte[] bytes) {
        if (format != Format.PPTX) {
            return bytes;
        }
        try {
            return PowerPointArchive.forReading(bytes);
        } catch (IOException e) {
            throw new BadRequestException("PPTX 解析失败，请确认格式正确且文件未加密");
        }
    }

    private static int countPages(Format format, byte[] bytes) {
        try {
            if (format == Format.PDF) {
                try (PDDocument pdf = Loader.loadPDF(bytes)) {
                    if (pdf.isEncrypted()) {
                        throw new BadRequestException("请先解除 PDF 的加密再导入");
                    }
                    return pdf.getNumberOfPages();
                }
            }
            try (SlideShow<?, ?> slides = openSlides(format, bytes)) {
                return slides.getSlides().size();
            }
        } catch (BadRequestException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new BadRequestException("文件解析失败，请确认格式正确且文件未加密");
        }
    }

    private static SlideShow<?, ?> openSlides(Format format, byte[] bytes) throws IOException {
        var input = new ByteArrayInputStream(bytes);
        return format == Format.PPT ? new HSLFSlideShow(input) : new XMLSlideShow(input);
    }

    private static <S extends Shape<S, P>, P extends TextParagraph<S, P, ? extends TextRun>>
    String slideText(SlideShow<S, P> slides, int page) {
        SlideShowExtractor<S, P> extractor = new SlideShowExtractor<>(slides);
        return extractor.getText(slides.getSlides().get(page - 1));
    }

    private static String normalizePageText(String text) {
        String normalized = text.replace("\0", "").replace("\r\n", "\n").replace('\r', '\n').strip();
        return normalized.substring(0, Math.min(normalized.length(), MAX_PAGE_TEXT));
    }

    private static PagePreview renderSlide(Source source, int page, String pageText) throws IOException {
        try (SlideShow<?, ?> slides = openSlides(source.document().format(), source.bytes())) {
            var slide = slides.getSlides().get(page - 1);
            if (pageText != null) return drawSlide(slides, slide, pageText);
            boolean reopenForDrawing = slide instanceof XSLFSlide pptxSlide
                    && PowerPointFormulaPreview.hasAlternateContent(pptxSlide);
            try {
                pageText = normalizePageText(slideText(slides, page));
            } catch (RuntimeException e) {
                // The picture and its region questions are still useful without searchable text.
            }
            if (!reopenForDrawing) {
                return drawSlide(slides, slide, pageText);
            }
        }
        // Text extraction can initialize POI's shape cache before the formula fallback rewrites XML.
        // Reopen only slides with alternate content so the drawing sees the new shapes.
        try (SlideShow<?, ?> slides = openSlides(source.document().format(), source.bytes())) {
            return drawSlide(slides, slides.getSlides().get(page - 1), pageText);
        }
    }

    private static PagePreview drawSlide(SlideShow<?, ?> slides, Slide<?, ?> slide, String pageText) throws IOException {
        Dimension size = slides.getPageSize();
        double scale = imageScale(size.width, size.height);
        var image = new BufferedImage(Math.max(1, (int) Math.ceil(size.width * scale)),
                Math.max(1, (int) Math.ceil(size.height * scale)), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(Drawable.DRAW_FACTORY, new PowerPointDrawFactory());
            graphics.scale(scale, scale);
            if (slide instanceof XSLFSlide pptxSlide) {
                PowerPointFormulaPreview.apply(pptxSlide);
            }
            PowerPointTextFit.apply(slide, graphics, size.height);
            var textLayer = new PowerPointTextLayer(slide, graphics, image.getWidth(), image.getHeight(),
                    pageText == null ? "" : pageText);
            if (pageText != null && !pageText.isEmpty()) graphics.setRenderingHint(Drawable.DRAW_FACTORY, textLayer);
            slide.draw(graphics);
            return new PagePreview(encode(image, "png"), pageText, textLayer.boxes());
        } finally {
            graphics.dispose();
            image.flush();
        }
    }

    private static PagePreview encodePreview(BufferedImage image, List<TextBox> boxes) throws IOException {
        try {
            return new PagePreview(encode(image, "png"), null, boxes);
        } finally {
            image.flush();
        }
    }

    private static double imageScale(double width, double height) {
        if (!Double.isFinite(width) || !Double.isFinite(height) || width <= 0 || height <= 0) {
            throw new BadRequestException("页面尺寸无效");
        }
        return Math.min(3, MAX_IMAGE_SIDE / Math.max(width, height));
    }
}
