package com.lcz.aiagentstudy.service;

import com.lcz.aiagentstudy.exception.BadRequestException;

import java.awt.image.BufferedImage;
import java.util.regex.Pattern;

/** 批注锚点存入 block_key。框选坐标以原页宽高的千分比表示。 */
public record DocumentAnchor(int page, Integer textOffset, Region region) {
    private static final int UNITS = 1000;
    private static final Pattern KEY = Pattern.compile(
            "p-([1-9][0-9]{0,2})(?:-t-([0-9]{1,5})|-v(?:-([0-9]{1,4})-([0-9]{1,4})-([0-9]{1,4})-([0-9]{1,4}))?)");

    public static DocumentAnchor parse(String key) {
        var match = KEY.matcher(key);
        if (!match.matches()) {
            throw new BadRequestException("文档批注的位置不合法");
        }
        Region region = match.group(3) == null ? null : new Region(Integer.parseInt(match.group(3)),
                Integer.parseInt(match.group(4)), Integer.parseInt(match.group(5)), Integer.parseInt(match.group(6)));
        Integer textOffset = match.group(2) == null ? null : Integer.valueOf(match.group(2));
        return new DocumentAnchor(Integer.parseInt(match.group(1)), textOffset, region);
    }

    public record Region(int x, int y, int width, int height) {
        public Region {
            if (x < 0 || y < 0 || width < 10 || height < 10
                    || x + width > UNITS || y + height > UNITS) {
                throw new BadRequestException("框选范围不合法");
            }
        }

        BufferedImage crop(BufferedImage image) {
            int left = image.getWidth() * x / UNITS;
            int top = image.getHeight() * y / UNITS;
            int right = (image.getWidth() * (x + width) + UNITS - 1) / UNITS;
            int bottom = (image.getHeight() * (y + height) + UNITS - 1) / UNITS;
            return image.getSubimage(left, top, right - left, bottom - top);
        }
    }
}
