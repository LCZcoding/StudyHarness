package com.lcz.aiagentstudy.service;

import com.lcz.aiagentstudy.model.StudyDocument;
import com.lcz.aiagentstudy.model.StudyDocument.Format;
import com.lcz.aiagentstudy.repository.StudyDocumentRepository;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.sl.usermodel.SlideShow;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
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
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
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

        byte[] bytes = new StudyDocumentService(repository).preview(userId, id, 1, null);
        BufferedImage preview = ImageIO.read(new ByteArrayInputStream(bytes));
        assertThat(preview.getRGB(60, 90)).isEqualTo(Color.RED.getRGB());
        assertThat(preview.getRGB(240, 90)).isEqualTo(Color.BLUE.getRGB());
        assertThat(preview.getRGB(60, 210)).isEqualTo(Color.BLUE.getRGB());
        assertThat(preview.getRGB(240, 210)).isEqualTo(Color.RED.getRGB());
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
