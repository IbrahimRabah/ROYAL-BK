package com.velora.api.common.storage;

import java.util.Optional;

/**
 * Files other than pictures that staff upload: a PDF catalogue on a portfolio work, a video in the gallery.
 *
 * <p>Like pictures, the type is taken from the file's first bytes, never from its name or the declared
 * type, and the extension is chosen from what was detected: these files are served from the site's own
 * origin. Each kind has its own size limit, well above the 5 MB of a picture.
 */
public enum MediaKind {

    PDF(40L * 1024 * 1024, "PDF"),
    VIDEO(200L * 1024 * 1024, "MP4, MOV or WebM video");

    private final long maxBytes;
    private final String label;

    MediaKind(long maxBytes, String label) {
        this.maxBytes = maxBytes;
        this.label = label;
    }

    public long maxBytes() {
        return maxBytes;
    }

    public String label() {
        return label;
    }

    /** How many first bytes {@link #detect} needs. */
    static final int HEAD_BYTES = 12;

    /** The content type of the bytes if they are this kind, empty otherwise. */
    Optional<String> detect(byte[] head) {
        if (this == PDF) {
            return startsWith(head, 0, "%PDF-".getBytes()) ? Optional.of("application/pdf") : Optional.empty();
        }
        // ISO media (MP4 / MOV): a box size, then "ftyp", then the brand.
        if (head.length >= 12 && startsWith(head, 4, "ftyp".getBytes())) {
            String brand = new String(head, 8, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
            return Optional.of(brand.startsWith("qt") ? "video/quicktime" : "video/mp4");
        }
        // WebM / Matroska: the EBML magic number.
        if (startsWith(head, 0, new byte[] {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3})) {
            return Optional.of("video/webm");
        }
        return Optional.empty();
    }

    static String extensionFor(String contentType) {
        return switch (contentType) {
            case "application/pdf" -> ".pdf";
            case "video/quicktime" -> ".mov";
            case "video/webm" -> ".webm";
            default -> ".mp4";
        };
    }

    private static boolean startsWith(byte[] data, int offset, byte[] prefix) {
        if (data.length < offset + prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[offset + i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
