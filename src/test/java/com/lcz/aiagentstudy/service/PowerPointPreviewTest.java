package com.lcz.aiagentstudy.service;

import com.lcz.aiagentstudy.model.StudyDocument;
import com.lcz.aiagentstudy.model.StudyDocument.Format;
import com.lcz.aiagentstudy.repository.StudyDocumentRepository;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.sl.usermodel.SlideShow;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PowerPointPreviewTest {
    @Test
    void skipsBackgroundRenderingWhileAnotherPageIsBeingProcessed() throws Exception {
        var user = UUID.randomUUID();
        var currentId = UUID.randomUUID();
        var nextId = UUID.randomUUID();
        var repository = mock(StudyDocumentRepository.class);
        var current = new StudyDocument(currentId, "current.pptx", Format.PPTX, 1, OffsetDateTime.now());
        var next = new StudyDocument(nextId, "next.pptx", Format.PPTX, 1, OffsetDateTime.now());
        var source = new StudyDocumentRepository.Source(current, deck(Format.PPTX));
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        when(repository.findOwned(user, currentId)).thenReturn(Optional.of(current));
        when(repository.findOwned(user, nextId)).thenReturn(Optional.of(next));
        when(repository.findOwnedSource(user, currentId)).thenAnswer(call -> {
            started.countDown();
            if (!finish.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Test did not release the render");
            return Optional.of(source);
        });
        var service = new StudyDocumentService(repository);

        try (var worker = Executors.newFixedThreadPool(2)) {
            var active = worker.submit(() -> service.slidePage(user, currentId, 1, false));
            try {
                assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                var background = worker.submit(() -> service.slidePage(user, nextId, 1, true));
                assertThat(background.get(2, TimeUnit.SECONDS)).isNull();
                verify(repository, never()).findOwnedSource(user, nextId);
            } finally {
                finish.countDown();
            }
            assertThat(active.get(5, TimeUnit.SECONDS).png()).isNotEmpty();
        }
    }

    @ParameterizedTest
    @EnumSource(value = Format.class, names = {"PPT", "PPTX"})
    void previewRespectsPictureFlipFlags(Format format) throws IOException {
        var userId = UUID.randomUUID();
        var id = UUID.randomUUID();
        var repository = mock(StudyDocumentRepository.class);
        var document = new StudyDocument(id, "slide", format, 1, OffsetDateTime.now());
        var source = new StudyDocumentRepository.Source(document, deck(format));
        when(repository.findOwned(userId, id)).thenReturn(Optional.of(document));
        when(repository.findOwnedSource(userId, id)).thenReturn(Optional.of(source));

        var service = new StudyDocumentService(repository);
        byte[] bytes = service.preview(userId, id, 1);
        BufferedImage preview = ImageIO.read(new ByteArrayInputStream(bytes));
        assertThat(preview.getRGB(60, 90)).isEqualTo(Color.RED.getRGB());
        assertThat(preview.getRGB(240, 90)).isEqualTo(Color.BLUE.getRGB());
        assertThat(preview.getRGB(60, 210)).isEqualTo(Color.BLUE.getRGB());
        assertThat(preview.getRGB(240, 210)).isEqualTo(Color.RED.getRGB());
        assertThat(service.textLayer(userId, id, 1)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = Format.class, names = {"PPT", "PPTX"})
    void mapsNativeTextToTheRenderedLineAndExactOccurrence(Format format) throws IOException {
        var userId = UUID.randomUUID();
        var id = UUID.randomUUID();
        var repository = mock(StudyDocumentRepository.class);
        var document = new StudyDocument(id, "text", format, 1, OffsetDateTime.now());
        when(repository.findOwned(userId, id)).thenReturn(Optional.of(document));
        try (SlideShow<?, ?> slides = format == Format.PPT ? new HSLFSlideShow() : new XMLSlideShow()) {
            slides.setPageSize(new Dimension(200, 180));
            var slide = slides.createSlide();
            var first = slide.createTextBox();
            first.setAnchor(new Rectangle2D.Double(10, 15, 76, 60));
            first.setWordWrap(true);
            var line = first.setText("重复 node word word word");
            line.setFontFamily("SansSerif");
            line.setFontSize(16.0);

            var second = slide.createTextBox();
            second.setAnchor(new Rectangle2D.Double(105, 105, 90, 40));
            var repeated = second.setText("重复 node");
            repeated.setFontFamily("SansSerif");
            repeated.setFontSize(16.0);
            repeated.setFontColor(Color.RED);

            var output = new ByteArrayOutputStream();
            slides.write(output);
            when(repository.findOwnedSource(userId, id)).thenReturn(Optional.of(
                    new StudyDocumentRepository.Source(document, output.toByteArray())));
        }

        var service = new StudyDocumentService(repository);
        var boxes = service.textLayer(userId, id, 1);
        String text = service.text(userId, id, 1);
        int firstNode = text.indexOf("node");
        int secondNode = text.lastIndexOf("node");
        var firstPosition = boxes.stream().filter(box -> box.start() == firstNode).findFirst().orElseThrow();
        var secondPosition = boxes.stream().filter(box -> box.start() == secondNode).findFirst().orElseThrow();
        var firstWord = boxes.stream().filter(box -> box.start() == text.indexOf("word")).findFirst().orElseThrow();
        assertThat(firstNode).isLessThan(secondNode);
        assertThat(boxes.getFirst().start()).isZero();
        assertThat(text.substring(boxes.getFirst().start(), boxes.getFirst().end())).isEqualTo("重");
        assertThat(firstPosition.x()).isLessThan(0.5f);
        assertThat(firstWord.y()).isGreaterThan(firstPosition.y());
        assertThat(secondPosition.x()).isGreaterThan(0.5f);
        assertThat(secondPosition.y()).isGreaterThan(0.5f);

        var preview = ImageIO.read(new ByteArrayInputStream(service.preview(userId, id, 1)));
        boolean hasRedGlyph = false;
        for (int x = (int) (secondPosition.x() * preview.getWidth());
             x < (secondPosition.x() + secondPosition.width()) * preview.getWidth(); x++) {
            for (int y = (int) (secondPosition.y() * preview.getHeight());
                 y < (secondPosition.y() + secondPosition.height()) * preview.getHeight(); y++) {
                int rgb = preview.getRGB(x, y);
                hasRedGlyph |= (rgb & 0xFF0000) >= 0xC00000 && (rgb & 0x00FFFF) <= 0x4040;
            }
        }
        assertThat(hasRedGlyph).isTrue();
        verify(repository).findOwnedSource(userId, id);
    }

    @ParameterizedTest
    @EnumSource(value = Format.class, names = {"PPT", "PPTX"})
    void keepsLastLineOfOverflowingTextInsideTheSlide(Format format) throws IOException {
        var userId = UUID.randomUUID();
        var id = UUID.randomUUID();
        var repository = mock(StudyDocumentRepository.class);
        var document = new StudyDocument(id, "overflow", format, 1, OffsetDateTime.now());
        when(repository.findOwned(userId, id)).thenReturn(Optional.of(document));
        try (SlideShow<?, ?> slides = format == Format.PPT ? new HSLFSlideShow() : new XMLSlideShow()) {
            slides.setPageSize(new Dimension(200, 130));
            var box = slides.createSlide().createTextBox();
            box.setAnchor(new Rectangle2D.Double(10, 25, 180, 95));
            for (int line = 1; line <= 5; line++) {
                var run = box.appendText(line == 5 ? "Final line" : "Earlier line", line > 1);
                run.setFontFamily("SansSerif");
                run.setFontSize(18.0);
                if (line == 5) {
                    run.setFontColor(Color.RED);
                }
            }
            box.getTextParagraphs().forEach(paragraph -> {
                paragraph.setLineSpacing(160.0);
                paragraph.setSpaceBefore(-3.0);
            });
            var output = new ByteArrayOutputStream();
            slides.write(output);
            var source = new StudyDocumentRepository.Source(document, output.toByteArray());
            when(repository.findOwnedSource(userId, id)).thenReturn(Optional.of(source));
        }

        byte[] bytes = new StudyDocumentService(repository).preview(userId, id, 1);
        BufferedImage preview = ImageIO.read(new ByteArrayInputStream(bytes));
        assertThat(preview.getHeight()).isEqualTo(390);
        int lastLinePixels = 0;
        for (int y = 0; y < preview.getHeight(); y++) {
            for (int x = 0; x < preview.getWidth(); x++) {
                int rgb = preview.getRGB(x, y);
                if ((rgb & 0xFF0000) >= 0xC00000 && (rgb & 0x00FFFF) <= 0x4040) {
                    assertThat(y).isLessThan(360);
                    lastLinePixels++;
                }
            }
        }
        assertThat(lastLinePixels).isGreaterThan(100);
    }

    @Test
    void drawsEmbeddedFormulaFallbackAndReusesTheCombinedPageForTextAndCrop() throws IOException {
        var userId = UUID.randomUUID();
        var id = UUID.randomUUID();
        var repository = mock(StudyDocumentRepository.class);
        var document = new StudyDocument(id, "formula.pptx", Format.PPTX, 1, OffsetDateTime.now());
        var source = new StudyDocumentRepository.Source(document, withFormulaFallback(deck(Format.PPTX)));
        when(repository.findOwned(userId, id)).thenReturn(Optional.of(document));
        when(repository.findOwnedSource(userId, id)).thenReturn(Optional.of(source));
        var service = new StudyDocumentService(repository);

        var slide = service.slidePage(userId, id, 1, false);
        BufferedImage preview = ImageIO.read(new ByteArrayInputStream(slide.png()));
        assertThat(preview.getRGB(60, 90)).isEqualTo(Color.RED.getRGB());
        assertThat(preview.getRGB(240, 90)).isEqualTo(Color.BLUE.getRGB());
        assertThat(service.text(userId, id, 1)).isEqualTo(slide.text());

        byte[] crop = service.visionImage(userId, id, 1, new DocumentAnchor.Region(100, 200, 300, 200));
        assertThat(ImageIO.read(new ByteArrayInputStream(crop)).getWidth()).isEqualTo(90);
        verify(repository).findOwnedSource(userId, id);
    }

    private static byte[] withFormulaFallback(byte[] source) throws IOException {
        var result = new ByteArrayOutputStream();
        try (var input = new ZipInputStream(new ByteArrayInputStream(source));
             var output = new ZipOutputStream(result)) {
            for (ZipEntry entry; (entry = input.getNextEntry()) != null; ) {
                output.putNextEntry(new ZipEntry(entry.getName()));
                byte[] bytes = input.readAllBytes();
                if ("ppt/slides/slide1.xml".equals(entry.getName())) {
                    String xml = new String(bytes, StandardCharsets.UTF_8);
                    var picture = Pattern.compile("<p:pic>.*?</p:pic>", Pattern.DOTALL).matcher(xml);
                    assertThat(picture.find()).isTrue();
                    String alternate = """
                            <mc:AlternateContent xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006"
                                     xmlns:m="http://schemas.openxmlformats.org/officeDocument/2006/math">
                              <mc:Choice Requires="m"><m:oMath><m:r><m:t>x</m:t></m:r></m:oMath></mc:Choice>
                              <mc:Fallback>%s</mc:Fallback>
                            </mc:AlternateContent>
                            """.formatted(picture.group());
                    bytes = (xml.substring(0, picture.start()) + alternate + xml.substring(picture.end()))
                            .getBytes(StandardCharsets.UTF_8);
                }
                output.write(bytes);
                output.closeEntry();
            }
        }
        return result.toByteArray();
    }

    private static byte[] deck(Format format) throws IOException {
        var picture = new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB);
        picture.setRGB(0, 0, Color.RED.getRGB());
        picture.setRGB(1, 0, Color.BLUE.getRGB());
        var png = new ByteArrayOutputStream();
        ImageIO.write(picture, "png", png);

        try (SlideShow<?, ?> slides = format == Format.PPT ? new HSLFSlideShow() : new XMLSlideShow()) {
            slides.setPageSize(new Dimension(100, 100));
            var slide = slides.createSlide();
            var data = slides.addPicture(png.toByteArray(), PictureData.PictureType.PNG);
            var upright = slide.createPicture(data);
            upright.setAnchor(new Rectangle2D.Double(10, 20, 80, 20));
            var flipped = slide.createPicture(data);
            flipped.setAnchor(new Rectangle2D.Double(10, 60, 80, 20));
            flipped.setFlipHorizontal(true);
            var output = new ByteArrayOutputStream();
            slides.write(output);
            return output.toByteArray();
        }
    }
}
