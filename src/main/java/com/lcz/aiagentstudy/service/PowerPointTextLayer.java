package com.lcz.aiagentstudy.service;

import org.apache.poi.sl.draw.DrawTextFragment;
import org.apache.poi.sl.draw.DrawTextParagraph;
import org.apache.poi.sl.usermodel.Slide;
import org.apache.poi.sl.usermodel.TextParagraph;

import java.awt.Graphics2D;
import java.awt.font.TextLayout;
import java.text.AttributedString;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Captures POI's final text layout in preview coordinates and maps it to the existing annotation text. */
final class PowerPointTextLayer extends PowerPointDrawFactory {
    private static final int MAX_BOXES = 12_000;

    private final Slide<?, ?> slide;
    private final Graphics2D preview;
    private final int width;
    private final int height;
    private final String searchableText;
    private final int[] sourceOffsets;
    private final List<StudyDocumentService.TextBox> boxes = new ArrayList<>();
    private int nextParagraph;
    private ParagraphMatch active;

    PowerPointTextLayer(Slide<?, ?> slide, Graphics2D preview, int width, int height, String pageText) {
        this.slide = slide;
        this.preview = preview;
        this.width = width;
        this.height = height;
        sourceOffsets = new int[pageText.length()];
        var search = new StringBuilder(pageText.length());
        for (int i = 0; i < pageText.length(); i++) {
            char character = pageText.charAt(i);
            if (!ignorable(character)) {
                sourceOffsets[search.length()] = i;
                search.append(character);
            }
        }
        searchableText = search.toString();
    }

    List<StudyDocumentService.TextBox> boxes() {
        return List.copyOf(boxes);
    }

    @Override
    public DrawTextParagraph getDrawable(TextParagraph<?, ?, ?> paragraph) {
        return new DrawTextParagraph(paragraph) {
            @Override
            public void draw(Graphics2D graphics) {
                // POI also draws into a temporary image while measuring text height. Only the actual
                // preview pass can supply positions. Master-slide placeholders are outside the page text.
                boolean track = graphics == preview && paragraph.getParentShape().getSheet() == slide;
                if (track && rawText != null && boxes.size() < MAX_BOXES) {
                    var key = new StringBuilder(rawText.length());
                    for (int i = 0; i < rawText.length(); i++) {
                        char character = rawText.charAt(i);
                        if (!ignorable(character)) key.append(character);
                    }
                    int start = key.isEmpty() ? -1 : searchableText.indexOf(key.toString(), nextParagraph);
                    if (start >= 0) {
                        nextParagraph = start + key.length();
                        active = new ParagraphMatch(lines, start, nextParagraph);
                    }
                }
                try {
                    super.draw(graphics);
                } finally {
                    if (track) active = null;
                }
            }
        };
    }

    @Override
    public DrawTextFragment getTextFragment(TextLayout layout, AttributedString text) {
        return new DrawTextFragment(layout, text) {
            private double left;
            private double top;

            @Override
            public void setPosition(double x, double y) {
                super.setPosition(x, y);
                left = x;
                top = y;
            }

            @Override
            public void draw(Graphics2D graphics) {
                super.draw(graphics);
                if (graphics == preview && active != null && active.isNextLine(this)) {
                    recordLine(graphics, layout, getString(), left, top);
                }
            }
        };
    }

    private void recordLine(Graphics2D graphics, TextLayout layout, String text, double x, double y) {
        var transform = graphics.getTransform();
        transform.translate((float) x, (float) (y + layout.getAscent()));
        var letters = BreakIterator.getCharacterInstance(Locale.ROOT);
        letters.setText(text);
        int lineBoxStart = boxes.size();
        int searchOffset = active.offset;
        for (int start = letters.first(), end = letters.next(); end != BreakIterator.DONE;
             start = end, end = letters.next()) {
            int first = searchOffset;
            for (int i = start; i < end; i++) {
                char character = text.charAt(i);
                if (ignorable(character)) continue;
                if (searchOffset >= active.end || searchableText.charAt(searchOffset) != character) {
                    // A fragment transformed by POI may differ from extraction. Never attach it to another occurrence.
                    boxes.subList(lineBoxStart, boxes.size()).clear();
                    active = null;
                    return;
                }
                searchOffset++;
            }
            if (searchOffset == first || end > layout.getCharacterCount() || boxes.size() >= MAX_BOXES) continue;

            var geometry = layout.getLogicalHighlightShape(start, end);
            var bounds = transform.createTransformedShape(geometry).getBounds2D();
            double left = Math.max(0, bounds.getMinX());
            double top = Math.max(0, bounds.getMinY());
            double right = Math.min(width, bounds.getMaxX());
            double bottom = Math.min(height, bounds.getMaxY());
            if (right > left && bottom > top) {
                boxes.add(new StudyDocumentService.TextBox(sourceOffsets[first], sourceOffsets[searchOffset - 1] + 1,
                        (float) (left / width), (float) (top / height),
                        (float) ((right - left) / width), (float) ((bottom - top) / height)));
            }
        }
        active.offset = searchOffset;
    }

    private static boolean ignorable(char character) {
        return Character.isWhitespace(character) || Character.isSpaceChar(character) || character == '\0';
    }

    private static final class ParagraphMatch {
        private final List<DrawTextFragment> lines;
        private final int end;
        private int offset;
        private int nextLine;

        ParagraphMatch(List<DrawTextFragment> lines, int offset, int end) {
            this.lines = lines;
            this.offset = offset;
            this.end = end;
        }

        boolean isNextLine(DrawTextFragment fragment) {
            // Bullets and numbering are separate fragments and have no text anchor.
            if (nextLine >= lines.size() || lines.get(nextLine) != fragment) return false;
            nextLine++;
            return true;
        }
    }
}
