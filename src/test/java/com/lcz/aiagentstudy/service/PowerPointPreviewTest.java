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
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PowerPointPreviewTest {
    @ParameterizedTest
    @EnumSource(value = Format.class, names = {"PPT", "PPTX"})
    void previewRespectsPictureFlipFlags(Format format) throws IOException {
        var userId = UUID.randomUUID();
        var id = UUID.randomUUID();
        var repository = mock(StudyDocumentRepository.class);
        var document = new StudyDocument(id, "slide", format, 1, OffsetDateTime.now());
        var source = new StudyDocumentRepository.Source(document, deck(format));
        when(repository.findOwnedSource(userId, id)).thenReturn(Optional.of(source));

        byte[] bytes = new StudyDocumentService(repository).preview(userId, id, 1);
        BufferedImage preview = ImageIO.read(new ByteArrayInputStream(bytes));
        assertThat(preview.getRGB(60, 90)).isEqualTo(Color.RED.getRGB());
        assertThat(preview.getRGB(240, 90)).isEqualTo(Color.BLUE.getRGB());
        assertThat(preview.getRGB(60, 210)).isEqualTo(Color.BLUE.getRGB());
        assertThat(preview.getRGB(240, 210)).isEqualTo(Color.RED.getRGB());
    }

    @ParameterizedTest
    @EnumSource(value = Format.class, names = {"PPT", "PPTX"})
    void keepsLastLineOfOverflowingTextInsideTheSlide(Format format) throws IOException {
        var userId = UUID.randomUUID();
        var id = UUID.randomUUID();
        var repository = mock(StudyDocumentRepository.class);
        var document = new StudyDocument(id, "overflow", format, 1, OffsetDateTime.now());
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
    void drawsEmbeddedFormulaFallbackAndReusesDocumentAcrossPreviewTextAndCrop() throws IOException {
        var userId = UUID.randomUUID();
        var id = UUID.randomUUID();
        var repository = mock(StudyDocumentRepository.class);
        var document = new StudyDocument(id, "formula.pptx", Format.PPTX, 1, OffsetDateTime.now());
        var source = new StudyDocumentRepository.Source(document, withFormulaFallback(deck(Format.PPTX)));
        when(repository.findOwnedSource(userId, id)).thenReturn(Optional.of(source));
        var service = new StudyDocumentService(repository);

        service.text(userId, id, 1);
        BufferedImage preview = ImageIO.read(new ByteArrayInputStream(service.preview(userId, id, 1)));
        assertThat(preview.getRGB(60, 90)).isEqualTo(Color.RED.getRGB());
        assertThat(preview.getRGB(240, 90)).isEqualTo(Color.BLUE.getRGB());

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
