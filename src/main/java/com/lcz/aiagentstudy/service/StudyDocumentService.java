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
import org.apache.poi.sl.usermodel.SlideShow;
import org.apache.poi.sl.usermodel.TextParagraph;
import org.apache.poi.sl.usermodel.TextRun;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StudyDocumentService {
    private static final int MAX_PAGES = 200;
    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;
    private static final int MAX_PAGE_TEXT = 80_000;
    private static final int MAX_IMAGE_SIDE = 1500;
    private static final Duration CACHE_IDLE_TIMEOUT = Duration.ofMinutes(20);

    private final StudyDocumentRepository repository;
    private final Cache<DocumentKey, Source> sources = Caffeine.newBuilder()
            .maximumWeight(80L * 1024 * 1024)
            .weigher((DocumentKey key, Source source) -> source.bytes().length + 512)
            .expireAfterAccess(CACHE_IDLE_TIMEOUT)
            .build();
    private final Cache<PageKey, PagePreview> previews = Caffeine.newBuilder()
            .maximumWeight(48L * 1024 * 1024)
            .weigher((PageKey key, PagePreview page) -> page.png().length + page.boxes().size() * 48 + 256)
            .expireAfterAccess(CACHE_IDLE_TIMEOUT)
            .build();
    private final Cache<PageKey, String> texts = Caffeine.newBuilder()
            .maximumWeight(8L * 1024 * 1024)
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

    private record PagePreview(byte[] png, List<TextBox> boxes) {
    }

    public StudyDocument importFile(UUID userId, String originalFilename, byte[] bytes, UUID folderId) {
        String filename = originalFilename == null ? "" : originalFilename.replace('\\', '/');
        filename = filename.substring(filename.lastIndexOf('/') + 1).strip();
        if (filename.length() > 255 || filename.codePoints().anyMatch(Character::isISOControl)) {
            throw new BadRequestException("文件名无效或过长");
        }
        if (bytes.length == 0 || bytes.length > MAX_FILE_BYTES) {
            throw new BadRequestException("请选择 20 MB 以内的非空文件");
        }
        Format format = switch (filename.substring(Math.max(0, filename.lastIndexOf('.'))).toLowerCase(Locale.ROOT)) {
            case ".pdf" -> Format.PDF;
            case ".ppt" -> Format.PPT;
            case ".pptx" -> Format.PPTX;
            default -> throw new BadRequestException("只支持 .pdf、.ppt 和 .pptx");
        };
        byte[] prepared = prepareBytes(format, bytes);
        int pages = countPages(format, prepared);
        if (pages < 1 || pages > MAX_PAGES) {
            throw new BadRequestException("文件须包含 1 至 200 页");
        }
        StudyDocument document = repository.insert(userId, filename, format, pages, bytes, folderId);
        sources.put(new DocumentKey(userId, document.id()), new Source(document, prepared));
        return document;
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

    public String text(UUID userId, UUID id, int page) {
        return texts.get(new PageKey(new DocumentKey(userId, id), page), this::extractPageText);
    }

    private String extractPageText(PageKey key) {
        Source source = requirePage(key);
        int page = key.number();
        try {
            String text;
            if (source.document().format() == Format.PDF) {
                try (PDDocument pdf = Loader.loadPDF(source.bytes())) {
                    PDFTextStripper stripper = new PDFTextStripper();
                    stripper.setSortByPosition(true);
                    stripper.setStartPage(page);
                    stripper.setEndPage(page);
                    text = stripper.getText(pdf);
                }
            } else {
                try (SlideShow<?, ?> slides = openSlides(source.document().format(), source.bytes())) {
                    text = slideText(slides, page);
                }
            }
            text = text.replace("\0", "").replace("\r\n", "\n").replace('\r', '\n').strip();
            return text.substring(0, Math.min(text.length(), MAX_PAGE_TEXT));
        } catch (IOException | RuntimeException e) {
            throw new BadRequestException("无法读取这一页的文字");
        }
    }

    public byte[] preview(UUID userId, UUID id, int page) {
        return previews.get(new PageKey(new DocumentKey(userId, id), page), this::renderPreview).png();
    }

    public List<TextBox> textLayer(UUID userId, UUID id, int page) {
        return previews.get(new PageKey(new DocumentKey(userId, id), page), this::renderPreview).boxes();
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
            return renderSlide(source, key.number(), previewText(key));
        } catch (IOException | RuntimeException e) {
            throw new BadRequestException("无法生成这一页的预览");
        }
    }

    private String previewText(PageKey key) {
        try {
            return texts.get(key, this::extractPageText);
        } catch (BadRequestException e) {
            // Keep the image and its existing visual question modes available when text cannot be extracted.
            return "";
        }
    }

    private Source requirePage(PageKey key) {
        Source source = sources.get(key.document(), document -> {
            Source stored = repository.findOwnedSource(document.userId(), document.id())
                    .orElseThrow(() -> new ForbiddenException("资料不存在或无权访问"));
            return new Source(stored.document(), prepareBytes(stored.document().format(), stored.bytes()));
        });
        if (key.number() < 1 || key.number() > source.document().pageCount()) {
            throw new BadRequestException("页码超出资料范围");
        }
        return source;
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

    private static PagePreview renderSlide(Source source, int page, String pageText) throws IOException {
        try (SlideShow<?, ?> slides = openSlides(source.document().format(), source.bytes())) {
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
                var slide = slides.getSlides().get(page - 1);
                if (slide instanceof XSLFSlide pptxSlide) {
                    PowerPointFormulaPreview.apply(pptxSlide);
                }
                PowerPointTextFit.apply(slide, graphics, size.height);
                var textLayer = new PowerPointTextLayer(slide, graphics, image.getWidth(), image.getHeight(), pageText);
                if (!pageText.isEmpty()) graphics.setRenderingHint(Drawable.DRAW_FACTORY, textLayer);
                slide.draw(graphics);
                return new PagePreview(encode(image, "png"), textLayer.boxes());
            } finally {
                graphics.dispose();
                image.flush();
            }
        }
    }

    private static PagePreview encodePreview(BufferedImage image, List<TextBox> boxes) throws IOException {
        try {
            return new PagePreview(encode(image, "png"), boxes);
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
