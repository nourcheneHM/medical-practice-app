package com.cabinet.settings.stamp;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.springframework.http.HttpStatus;

/**
 * Checks and normalises an uploaded stamp image (OBS-30 approved plan §5, D7, safeguard 2).
 * <ul>
 *   <li>The format is decided from the file's first bytes (PNG or JPEG signature), never from its name or declared
 *       type, and it is decoded with the reader of that format only: SVG, GIF, WebP, HTML or a renamed file is
 *       refused.</li>
 *   <li>The dimensions are read from the header <b>before</b> decoding (decompression-bomb guard), then checked again
 *       on the decoded image.</li>
 *   <li>The decoded pixels are re-encoded as a new PNG: no chunk, profile or metadata of the uploaded file is kept.</li>
 * </ul>
 * Pure and stateless, so it is unit-tested directly.
 */
public final class StampImageValidator {

    public static final int MAX_BYTES = 512 * 1024;
    public static final int MIN_SIDE = 50;
    public static final int MAX_SIDE = 2000;
    public static final long MAX_PIXELS = 4_000_000L;

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

    /** The stored form: a clean PNG, its dimensions and its SHA-256 (lower-case hex). */
    public record NormalizedStamp(byte[] png, int width, int height, String sha256) {
    }

    private StampImageValidator() {
    }

    public static NormalizedStamp normalize(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw invalid("EMPTY", "The file is empty.");
        }
        if (bytes.length > MAX_BYTES) {
            throw tooLarge();
        }
        String format = startsWith(bytes, PNG) ? "png" : startsWith(bytes, JPEG) ? "jpeg" : null;
        if (format == null) {
            throw invalid("TYPE", "Only PNG and JPEG images are accepted.");
        }
        BufferedImage decoded = decode(bytes, format);
        checkDimensions(decoded.getWidth(), decoded.getHeight());
        byte[] png = reencode(decoded);
        if (png.length > MAX_BYTES) {
            throw tooLarge();
        }
        return new NormalizedStamp(png, decoded.getWidth(), decoded.getHeight(), sha256(png));
    }

    private static BufferedImage decode(byte[] bytes, String format) {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(format);
        if (!readers.hasNext()) {
            throw invalid("UNREADABLE", "The image cannot be read.");
        }
        ImageReader reader = readers.next();
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            reader.setInput(in, true, true);   // one image, metadata ignored
            checkDimensions(reader.getWidth(0), reader.getHeight(0));   // before any pixel is decoded
            BufferedImage image = reader.read(0);
            if (image == null) {
                throw invalid("UNREADABLE", "The image cannot be read.");
            }
            return image;
        } catch (ApiException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // truncated or corrupt file, CMYK JPEG, unsupported variant
            throw invalid("UNREADABLE", "The image cannot be read (corrupt file or unsupported variant, e.g. CMYK JPEG).");
        } finally {
            reader.dispose();
        }
    }

    private static void checkDimensions(int width, int height) {
        if (width < MIN_SIDE || height < MIN_SIDE || width > MAX_SIDE || height > MAX_SIDE
                || (long) width * height > MAX_PIXELS) {
            throw invalid("DIMENSIONS", "The image must be between " + MIN_SIDE + " and " + MAX_SIDE
                    + " pixels per side (at most 4 megapixels).");
        }
    }

    /** New pixels in a standard RGB or ARGB buffer, written by the JDK PNG writer (no text or metadata chunk). */
    private static byte[] reencode(BufferedImage source) {
        boolean alpha = source.getColorModel().hasAlpha();
        BufferedImage clean = new BufferedImage(source.getWidth(), source.getHeight(),
                alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = clean.createGraphics();
        try {
            g.drawImage(source, 0, 0, null);
        } finally {
            g.dispose();
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(clean, "png", out)) {
                throw invalid("UNREADABLE", "The image cannot be converted.");
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw invalid("UNREADABLE", "The image cannot be converted.");
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static ApiException invalid(String reason, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.STAMP_FILE_INVALID, message,
                List.of(Map.of("field", "file", "message", message))).with("reason", reason);
    }

    static ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, ErrorCode.STAMP_FILE_TOO_LARGE,
                "The stamp must be at most 512 KB (also after conversion to PNG).");
    }
}
