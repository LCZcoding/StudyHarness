package com.lcz.aiagentstudy.service;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class PowerPointArchiveTest {
    @Test
    void storesBoundedMetafileAndKeepsOtherPartsCompressed() throws IOException {
        byte[] metafile = new byte[200_000];
        byte[] tail = new byte[8_192];
        new Random(1).nextBytes(tail);
        System.arraycopy(tail, 0, metafile, metafile.length - tail.length, tail.length);

        byte[] source = archive(metafile);
        byte[] compatible = PowerPointArchive.forReading(source);
        try (var zip = new ZipInputStream(new ByteArrayInputStream(compatible))) {
            ZipEntry media = zip.getNextEntry();
            assertThat(media.getName()).isEqualTo("ppt/media/picture.emf");
            assertThat(media.getMethod()).isEqualTo(ZipEntry.STORED);
            assertThat(zip.readAllBytes()).isEqualTo(metafile);

            ZipEntry xml = zip.getNextEntry();
            assertThat(xml.getName()).isEqualTo("ppt/slides/slide1.xml");
            assertThat(xml.getMethod()).isEqualTo(ZipEntry.DEFLATED);
            assertThat(zip.readAllBytes()).isEqualTo(metafile);
        }
    }

    @Test
    void keepsUnusuallyHighOverallCompressionSubjectToPoiChecks() throws IOException {
        byte[] source = archive(new byte[200_000]);
        assertThat(PowerPointArchive.forReading(source)).isSameAs(source);
    }

    private static byte[] archive(byte[] bytes) throws IOException {
        var result = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(result)) {
            zip.putNextEntry(new ZipEntry("ppt/media/picture.emf"));
            zip.write(bytes);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("ppt/slides/slide1.xml"));
            zip.write(bytes);
            zip.closeEntry();
        }
        return result.toByteArray();
    }
}
