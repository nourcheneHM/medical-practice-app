package com.cabinet.settings.stamp;

import static com.cabinet.support.StampImages.containsAscii;
import static com.cabinet.support.StampImages.forgedPngHeader;
import static com.cabinet.support.StampImages.jpeg;
import static com.cabinet.support.StampImages.png;
import static com.cabinet.support.StampImages.withTextChunk;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.settings.stamp.StampImageValidator.NormalizedStamp;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.imageio.ImageIO;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/** OBS-30 safeguard 2: real format and dimensions, re-encoding, no metadata kept. */
class StampImageValidatorTest {

    private static void refused(ThrowingCallable call, ErrorCode code, String reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getCode()).isEqualTo(code);
            if (reason != null) {
                assertThat(e.getProperties()).containsEntry("reason", reason);
            }
        });
    }

    private static BufferedImage read(byte[] png) throws Exception {
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    @Test
    void acceptsPngAndJpegAndReencodesAsPng() throws Exception {
        for (byte[] input : new byte[][] {png(240, 120, false), jpeg(240, 120)}) {
            NormalizedStamp s = StampImageValidator.normalize(input);
            assertThat(s.width()).isEqualTo(240);
            assertThat(s.height()).isEqualTo(120);
            assertThat(Arrays.copyOf(s.png(), 4)).containsExactly((byte) 0x89, 'P', 'N', 'G');
            assertThat(read(s.png()).getWidth()).isEqualTo(240);
            assertThat(s.sha256()).isEqualTo(StampImageValidator.sha256(s.png())).matches("[0-9a-f]{64}");
        }
    }

    @Test
    void keepsTransparency() throws Exception {
        NormalizedStamp s = StampImageValidator.normalize(png(200, 200, true));
        BufferedImage out = read(s.png());
        assertThat(out.getColorModel().hasAlpha()).isTrue();
        assertThat(out.getRGB(100, 100) >>> 24).isZero();   // the centre stays transparent
    }

    @Test
    void removesMetadataChunks() {
        byte[] tagged = withTextChunk(png(200, 100, false));
        assertThat(containsAscii(tagged, "secret-metadata")).isTrue();
        NormalizedStamp s = StampImageValidator.normalize(tagged);
        assertThat(containsAscii(s.png(), "secret-metadata")).isFalse();
        for (String chunk : new String[] {"tEXt", "iTXt", "zTXt", "eXIf", "iCCP"}) {
            assertThat(containsAscii(s.png(), chunk)).as(chunk).isFalse();
        }
    }

    @Test
    void refusesOtherTypesWhateverTheirName() {
        refused(() -> StampImageValidator.normalize("<svg xmlns='http://www.w3.org/2000/svg'/>".getBytes(StandardCharsets.UTF_8)),
                ErrorCode.STAMP_FILE_INVALID, "TYPE");
        refused(() -> StampImageValidator.normalize("GIF89a....".getBytes(StandardCharsets.US_ASCII)), ErrorCode.STAMP_FILE_INVALID, "TYPE");
        refused(() -> StampImageValidator.normalize("RIFF....WEBPVP8 ".getBytes(StandardCharsets.US_ASCII)), ErrorCode.STAMP_FILE_INVALID, "TYPE");
        refused(() -> StampImageValidator.normalize("<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8)),
                ErrorCode.STAMP_FILE_INVALID, "TYPE");
        refused(() -> StampImageValidator.normalize(new byte[0]), ErrorCode.STAMP_FILE_INVALID, "EMPTY");
    }

    @Test
    void refusesTruncatedOrCorruptImages() {
        byte[] full = png(200, 100, false);
        refused(() -> StampImageValidator.normalize(Arrays.copyOf(full, 60)), ErrorCode.STAMP_FILE_INVALID, "UNREADABLE");
        byte[] corrupt = jpeg(200, 100);
        Arrays.fill(corrupt, 20, corrupt.length, (byte) 0x00);
        refused(() -> StampImageValidator.normalize(corrupt), ErrorCode.STAMP_FILE_INVALID, null);
    }

    @Test
    void refusesWrongDimensions() {
        refused(() -> StampImageValidator.normalize(png(30, 100, false)), ErrorCode.STAMP_FILE_INVALID, "DIMENSIONS");
        refused(() -> StampImageValidator.normalize(png(2400, 60, false)), ErrorCode.STAMP_FILE_INVALID, "DIMENSIONS");
    }

    @Test
    void refusesABombHeaderBeforeDecoding() {
        // 30,000 × 30,000 announced, no pixel data: refused from the header alone
        refused(() -> StampImageValidator.normalize(forgedPngHeader(30_000, 30_000)), ErrorCode.STAMP_FILE_INVALID, "DIMENSIONS");
        // within limits but no data: unreadable, not accepted
        refused(() -> StampImageValidator.normalize(forgedPngHeader(400, 400)), ErrorCode.STAMP_FILE_INVALID, "UNREADABLE");
    }

    @Test
    void refusesFilesAbove512Kb() {
        byte[] big = Arrays.copyOf(png(200, 100, false), StampImageValidator.MAX_BYTES + 1);
        refused(() -> StampImageValidator.normalize(big), ErrorCode.STAMP_FILE_TOO_LARGE, null);
    }
}
