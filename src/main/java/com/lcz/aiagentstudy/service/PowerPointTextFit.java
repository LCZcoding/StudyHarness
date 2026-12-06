package com.lcz.aiagentstudy.service;

import org.apache.poi.sl.draw.DrawTextShape;
import org.apache.poi.sl.usermodel.Slide;
import org.apache.poi.sl.usermodel.TextParagraph;
import org.apache.poi.sl.usermodel.TextRun;
import org.apache.poi.sl.usermodel.TextShape;
import org.apache.poi.sl.usermodel.VerticalAlignment;
import org.apache.poi.xslf.usermodel.XSLFTextShape;

import java.awt.Graphics2D;
import java.util.List;

final class PowerPointTextFit {
    private static final double MAX_SPACING_REDUCTION = 0.2;
    private static final int FONT_SIZE_PASSES = 5;

    private PowerPointTextFit() {
    }

    static void apply(Slide<?, ?> slide, Graphics2D graphics, double slideHeight) {
        for (var shape : slide.getShapes()) {
            if (shape instanceof TextShape<?, ?> text && text.getTextDirection() == TextShape.TextDirection.HORIZONTAL
                    && text.getVerticalAlignment() == VerticalAlignment.TOP && text.getRotation() == 0
                    && (text.getTextRotation() == null || text.getTextRotation() == 0)
                    && !text.getText().isBlank()) {
                fit(text, graphics, slideHeight);
            }
        }
    }

    private static void fit(TextShape<?, ?> text, Graphics2D graphics, double slideHeight) {
        var anchor = text.getAnchor();
        if (anchor == null || anchor.getY() < 0) {
            return;
        }
        var insets = text.getInsets();
        double visibleHeight = slideHeight - anchor.getY() - insets.top;
        double boxHeight = Math.min(anchor.getHeight() - insets.top, visibleHeight) - insets.bottom;
        if (boxHeight <= 0) {
            return;
        }

        var drawable = new DrawTextShape(text);
        double measured = drawable.getTextHeight(graphics);
        if (!(measured > visibleHeight)) {
            return;
        }

        // POI uses the system font metrics, which can put text below the slide. Fit only
        // overflowing text into its original box on this render's in-memory slide.
        var paragraphs = text.getTextParagraphs().stream().map(ParagraphLayout::read).toList();
        if (text instanceof XSLFTextShape pptx) {
            // The snapshot already includes the font and line spacing scales from a:normAutofit.
            pptx.setTextAutofit(TextShape.TextAutofit.NONE);
        }
        double spacingScale = Math.max(1 - MAX_SPACING_REDUCTION, boxHeight / measured);
        applyLayout(paragraphs, spacingScale, 1);
        if (drawable.getTextHeight(graphics) <= boxHeight) {
            return;
        }

        double fits = 0;
        double tooLarge = 1;
        for (int i = 0; i < FONT_SIZE_PASSES; i++) {
            double scale = (fits + tooLarge) / 2;
            applyLayout(paragraphs, spacingScale, scale);
            if (drawable.getTextHeight(graphics) <= boxHeight) {
                fits = scale;
            } else {
                tooLarge = scale;
            }
        }
        applyLayout(paragraphs, spacingScale, fits);
    }

    private static void applyLayout(List<ParagraphLayout> paragraphs, double spacingScale, double fontScale) {
        for (var layout : paragraphs) {
            var paragraph = layout.paragraph();
            paragraph.setLineSpacing(scaleSpacing(layout.line(), spacingScale, fontScale));
            paragraph.setSpaceBefore(scaleSpacing(layout.before(), spacingScale, fontScale));
            paragraph.setSpaceAfter(scaleSpacing(layout.after(), spacingScale, fontScale));
            for (var font : layout.fonts()) {
                font.run().setFontSize(Math.max(1, font.size() * fontScale));
            }
        }
    }

    private static double scaleSpacing(double spacing, double spacingScale, double fontScale) {
        // POI uses negative values for point sizes and positive values for percentages.
        return spacing * spacingScale * (spacing < 0 ? fontScale : 1);
    }

    private record RunFont(TextRun run, double size) {
    }

    private record ParagraphLayout(TextParagraph<?, ?, ?> paragraph, double line, double before, double after,
                                   List<RunFont> fonts) {
        static ParagraphLayout read(TextParagraph<?, ?, ?> paragraph) {
            double defaultSize = valueOr(paragraph.getDefaultFontSize(), 12);
            var fonts = paragraph.getTextRuns().stream()
                    .map(run -> new RunFont(run, valueOr(run.getFontSize(), defaultSize)))
                    .toList();
            return new ParagraphLayout(paragraph, valueOr(paragraph.getLineSpacing(), 100),
                    valueOr(paragraph.getSpaceBefore(), 0), valueOr(paragraph.getSpaceAfter(), 0), fonts);
        }

        private static double valueOr(Double value, double fallback) {
            return value == null ? fallback : value;
        }
    }
}
