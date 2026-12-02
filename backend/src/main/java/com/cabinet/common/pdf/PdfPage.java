package com.cabinet.common.pdf;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.util.Matrix;

/**
 * A simple top-down writer on A4 pages, shared by the invoice, receipt and prescription PDFs (Apache PDFBox 3).
 * Standard PDF fonts (WinAnsi) are used; a character they cannot draw is replaced by '?'. The document id is derived
 * from a seed, so the same content always gives the same bytes.
 */
public final class PdfPage {

    public static final float MARGIN = 50;
    public static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    public static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    /** OBS-30 D8: the stamp fits in 45 mm × 30 mm (points), proportions kept. */
    public static final float STAMP_MAX_WIDTH = 45 / 25.4f * 72;
    public static final float STAMP_MAX_HEIGHT = 30 / 25.4f * 72;
    public static final float STAMP_GAP = 16;

    private final PDDocument doc = new PDDocument();
    private final List<PDPage> pages = new ArrayList<>();
    private PDPageContentStream content;
    private float y;

    public PdfPage() {
        newPage();
    }

    /** Text the standard fonts can draw (WinAnsi); anything else becomes '?'. */
    public static String safe(String text, PDType1Font font) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        text.codePoints().forEach(cp -> {
            String c = Character.isISOControl(cp) ? " " : new String(Character.toChars(cp));
            try {
                font.encode(c);
                out.append(c);
            } catch (IOException | IllegalArgumentException e) {
                out.append('?');
            }
        });
        return out.toString();
    }

    private void newPage() {
        try {
            if (content != null) {
                content.close();
            }
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            pages.add(page);
            content = new PDPageContentStream(doc, page);
            y = PDRectangle.A4.getHeight() - MARGIN;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Practice name (bold), address lines, phone and tax identifier, each only when set. */
    public void practiceHeader(String name, String address, String phone, String taxId) {
        line(name == null || name.isBlank() ? "Cabinet médical" : name, BOLD, 14);
        if (address != null && !address.isBlank()) {
            for (String text : address.split("\\R")) {
                wrapped(text, REGULAR, 10);
            }
        }
        if (phone != null && !phone.isBlank()) {
            line("Tél. : " + phone, REGULAR, 10);
        }
        if (taxId != null && !taxId.isBlank()) {
            line("Identifiant fiscal : " + taxId, REGULAR, 10);
        }
    }

    public void gap(float points) {
        y -= points;
    }

    public void line(String text, PDType1Font font, float size) {
        ensure(size + 4);
        write(MARGIN, y, safe(text, font), font, size);
        y -= size + 4;
    }

    /** A line drawn {@code indent} points to the right of the margin. */
    public void indentedLine(float indent, String text, PDType1Font font, float size) {
        ensure(size + 4);
        write(MARGIN + indent, y, safe(text, font), font, size);
        y -= size + 4;
    }

    public void wrapped(String text, PDType1Font font, float size) {
        wrapped(0, text, font, size);
    }

    /** Text wrapped on words within the page width, starting {@code indent} points to the right of the margin. */
    public void wrapped(float indent, String text, PDType1Font font, float size) {
        float width = PDRectangle.A4.getWidth() - 2 * MARGIN - indent;
        StringBuilder current = new StringBuilder();
        for (String word : safe(text, font).split(" ")) {
            String candidate = current.isEmpty() ? word : current + " " + word;
            if (textWidth(candidate, font, size) > width && !current.isEmpty()) {
                indentedLine(indent, current.toString(), font, size);
                current = new StringBuilder(word);
            } else {
                current = new StringBuilder(candidate);
            }
        }
        indentedLine(indent, current.toString(), font, size);
    }

    /** Text right-aligned on the right margin. */
    public void rightLine(String text, PDType1Font font, float size) {
        ensure(size + 4);
        String s = safe(text, font);
        write(PDRectangle.A4.getWidth() - MARGIN - textWidth(s, font, size), y, s, font, size);
        y -= size + 4;
    }

    /** Designation, quantity, unit price, total (amounts right-aligned). */
    public void columns(PDType1Font font, float size, String label, String qty, String unit, String total) {
        ensure(size + 6);
        float right = PDRectangle.A4.getWidth() - MARGIN;
        String l = safe(label, font);
        while (textWidth(l, font, size) > 270 && l.length() > 4) {
            l = l.substring(0, l.length() - 4) + "...";
        }
        write(MARGIN, y, l, font, size);
        write(340 - textWidth(qty, font, size), y, qty, font, size);
        write(450 - textWidth(unit, font, size), y, unit, font, size);
        write(right - textWidth(total, font, size), y, total, font, size);
        y -= size + 6;
    }

    public void rule() {
        ensure(6);
        try {
            content.moveTo(MARGIN, y + 2);
            content.lineTo(PDRectangle.A4.getWidth() - MARGIN, y + 2);
            content.stroke();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        y -= 6;
    }

    /** Starts a new page when less than {@code points} remain, so a block is not split across pages. */
    public void keepTogether(float points) {
        ensure(points);
    }

    /**
     * The practice stamp (OBS-30 D8, safeguard 3): right-aligned in the text flow, below everything written so far,
     * so it can never cover document content; a new page is started when the rest of the page is too short. Scaled to
     * fit 45 × 30 mm with its proportions unchanged.
     */
    public void stamp(byte[] png) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
            if (image == null) {
                return;   // never stored by the service; a document is still produced without it
            }
            float scale = Math.min(STAMP_MAX_WIDTH / image.getWidth(), STAMP_MAX_HEIGHT / image.getHeight());
            float width = image.getWidth() * scale;
            float height = image.getHeight() * scale;
            ensure(STAMP_GAP + height);
            float x = PDRectangle.A4.getWidth() - MARGIN - width;
            float bottom = y - STAMP_GAP - height;
            PDImageXObject xobject = LosslessFactory.createFromImage(doc, image);
            content.drawImage(xobject, x, bottom, width, height);
            y = bottom - 4;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A large grey diagonal word drawn over every page (invoices and receipts). */
    public void watermark(String text) {
        mark(text, PDPageContentStream.AppendMode.APPEND);
    }

    /** The same diagonal word, drawn under the page content, so it never hides any text (prescriptions). */
    public void watermarkBehind(String text) {
        mark(text, PDPageContentStream.AppendMode.PREPEND);
    }

    private void mark(String text, PDPageContentStream.AppendMode mode) {
        try {
            for (PDPage page : pages) {
                try (PDPageContentStream mark = new PDPageContentStream(doc, page, mode, true)) {
                    boolean behind = mode == PDPageContentStream.AppendMode.PREPEND;
                    if (behind) {
                        mark.saveGraphicsState();   // drawn first: the grey must not carry over to the page content
                    }
                    mark.setNonStrokingColor(0.85f, 0.85f, 0.85f);
                    mark.beginText();
                    mark.setFont(BOLD, 80);
                    mark.setTextMatrix(Matrix.getRotateInstance(Math.toRadians(35), 140, 260));
                    mark.showText(safe(text, BOLD));
                    mark.endText();
                    if (behind) {
                        mark.restoreGraphicsState();
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void ensure(float needed) {
        if (y - needed < MARGIN) {
            newPage();
        }
    }

    private void write(float x, float atY, String text, PDType1Font font, float size) {
        try {
            content.beginText();
            content.setFont(font, size);
            content.newLineAtOffset(x, atY);
            content.showText(text);
            content.endText();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static float textWidth(String text, PDType1Font font, float size) {
        try {
            return font.getStringWidth(text) / 1000 * size;
        } catch (IOException | IllegalArgumentException e) {
            return text.length() * size * 0.5f;
        }
    }

    /** Saves with a document id derived from {@code seed}, so the same content gives the same bytes. */
    public byte[] save(String seed) {
        try {
            content.close();
            COSString id = new COSString(seed.getBytes(StandardCharsets.UTF_8));
            COSArray ids = new COSArray();
            ids.add(id);
            ids.add(id);
            doc.getDocument().getTrailer().setItem(COSName.ID, ids);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            doc.close();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
