package com.lcz.aiagentstudy.service;

import org.apache.poi.hslf.usermodel.HSLFShape;
import org.apache.poi.sl.draw.DrawFactory;
import org.apache.poi.sl.draw.DrawShape;
import org.apache.poi.sl.draw.Drawable;
import org.apache.poi.sl.usermodel.PlaceableShape;
import org.apache.poi.sl.usermodel.Shape;

import java.awt.Graphics2D;

/** POI 6.0.0 总是翻转形状。升级到包含 apache/poi#1537 的版本后可移除。 */
final class PowerPointDrawFactory extends DrawFactory {
    @Override
    public Drawable getDrawable(Shape<?, ?> shape) {
        Drawable drawable = super.getDrawable(shape);
        if (!(shape instanceof PlaceableShape<?, ?> placed)) {
            return drawable;
        }
        return new Drawable() {
            @Override
            public void applyTransform(Graphics2D graphics) {
                var bounds = DrawShape.getAnchor(graphics, placed);
                if (bounds == null) {
                    return;
                }
                double x = bounds.getCenterX();
                double y = bounds.getCenterY();
                double rotation = Math.toRadians(placed.getRotation());
                double scaleX = placed.getFlipHorizontal() ? -1 : 1;
                double scaleY = placed.getFlipVertical() ? -1 : 1;
                graphics.translate(x, y);
                if (placed instanceof HSLFShape) {
                    graphics.scale(scaleX, scaleY);
                    graphics.rotate(rotation);
                } else {
                    graphics.rotate(rotation);
                    graphics.scale(scaleX, scaleY);
                }
                graphics.translate(-x, -y);
            }

            @Override
            public void draw(Graphics2D graphics) {
                drawable.draw(graphics);
            }

            @Override
            public void drawContent(Graphics2D graphics) {
                drawable.drawContent(graphics);
            }
        };
    }
}
