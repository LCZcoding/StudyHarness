package com.lcz.aiagentstudy.service;

import com.lcz.aiagentstudy.exception.BadRequestException;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.utils.SeekableInMemoryByteChannel;
import org.apache.poi.openxml4j.util.ZipSecureFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.Locale;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;

final class PowerPointArchive {
    private static final int MAX_METAFILE_BYTES = 4 * 1024 * 1024;
    private static final int MAX_TOTAL_METAFILE_BYTES = 20 * 1024 * 1024;

    private PowerPointArchive() {
    }

    /**
     * POI streams the archive and can reject a sparsely populated prefix of a valid metafile.
     * Store eligible metafiles without compression in a temporary copy and keep other entries intact.
     */
    static byte[] forReading(byte[] source) throws IOException {
        try (var archive = ZipFile.builder().setSeekableByteChannel(new SeekableInMemoryByteChannel(source)).get()) {
            var entries = Collections.list(archive.getEntries());
            if (entries.size() > ZipSecureFile.getMaxFileCount()) {
                throw new BadRequestException("PPTX 包含的文件部件过多");
            }
            long total = entries.stream().filter(PowerPointArchive::canStoreMetafile)
                    .mapToLong(ZipArchiveEntry::getSize).sum();
            if (total == 0 || total > MAX_TOTAL_METAFILE_BYTES) {
                return source;
            }

            var bytes = new ByteArrayOutputStream();
            try (var output = new ZipArchiveOutputStream(bytes)) {
                for (ZipArchiveEntry entry : entries) {
                    if (canStoreMetafile(entry)) {
                        storeMetafile(archive, output, entry);
                    } else {
                        try (var raw = archive.getRawInputStream(entry)) {
                            output.addRawArchiveEntry(entry, raw);
                        }
                    }
                }
            }
            return bytes.toByteArray();
        }
    }

    private static boolean canStoreMetafile(ZipArchiveEntry entry) {
        String name = entry.getName().toLowerCase(Locale.ROOT);
        long size = entry.getSize();
        return entry.getMethod() == ZipEntry.DEFLATED
                && name.startsWith("ppt/media/") && (name.endsWith(".emf") || name.endsWith(".wmf"))
                && size > ZipSecureFile.getGraceEntrySize() && size <= MAX_METAFILE_BYTES
                && entry.getCompressedSize() >= size * ZipSecureFile.getMinInflateRatio();
    }

    private static void storeMetafile(ZipFile archive, ZipArchiveOutputStream output,
                                      ZipArchiveEntry entry) throws IOException {
        int expected = Math.toIntExact(entry.getSize());
        byte[] data;
        try (var input = archive.getInputStream(entry)) {
            data = input.readNBytes(expected + 1);
        }
        CRC32 crc = new CRC32();
        crc.update(data);
        if (data.length != expected || crc.getValue() != entry.getCrc()) {
            throw new IOException("PPTX metafile does not match its ZIP entry");
        }

        ZipArchiveEntry stored = new ZipArchiveEntry(entry.getName());
        stored.setMethod(ZipEntry.STORED);
        stored.setSize(expected);
        stored.setCrc(crc.getValue());
        output.putArchiveEntry(stored);
        output.write(data);
        output.closeArchiveEntry();
    }
}
