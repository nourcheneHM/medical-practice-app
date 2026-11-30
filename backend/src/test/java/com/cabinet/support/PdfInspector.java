package com.cabinet.support;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.state.Concatenate;
import org.apache.pdfbox.contentstream.operator.state.Restore;
import org.apache.pdfbox.contentstream.operator.state.Save;
import org.apache.pdfbox.contentstream.operator.state.SetMatrix;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;

/** Where images and text glyphs are drawn in a PDF (PDF user space, origin bottom-left), for the OBS-30 tests. */
public final class PdfInspector {

    /** An image drawn on page {@code page} (0-based) at x, y with size w × h points; pixel size pw × ph. */
    public record DrawnImage(int page, float x, float y, float w, float h, int pw, int ph) {
    }

    /** A glyph: its box from {@code bottom} (baseline minus a small descent) to {@code top}, and its font size. */
    public record Glyph(int page, float x, float right, float bottom, float top, float fontSize, String text) {
    }

    public record Layout(int pages, List<DrawnImage> images, List<Glyph> glyphs) {
    }

    private PdfInspector() {
    }

    public static Layout inspect(byte[] pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            List<DrawnImage> images = new ArrayList<>();
            for (int i = 0; i < doc.getNumberOfPages(); i++) {
                new ImageFinder(i, images).processPage(doc.getPage(i));
            }
            List<Glyph> glyphs = new ArrayList<>();
            new GlyphFinder(doc, glyphs).getText(doc);
            return new Layout(doc.getNumberOfPages(), images, glyphs);
        }
    }

    private static final class ImageFinder extends PDFStreamEngine {
        private final int page;
        private final List<DrawnImage> out;

        ImageFinder(int page, List<DrawnImage> out) {
            this.page = page;
            this.out = out;
            addOperator(new Concatenate(this));
            addOperator(new Save(this));
            addOperator(new Restore(this));
            addOperator(new SetMatrix(this));
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            if ("Do".equals(operator.getName()) && !operands.isEmpty() && operands.getFirst() instanceof COSName name) {
                PDXObject x = getResources().getXObject(name);
                if (x instanceof PDImageXObject image) {
                    Matrix m = getGraphicsState().getCurrentTransformationMatrix();
                    out.add(new DrawnImage(page, m.getTranslateX(), m.getTranslateY(), m.getScalingFactorX(),
                            m.getScalingFactorY(), image.getWidth(), image.getHeight()));
                }
            }
            super.processOperator(operator, operands);
        }
    }

    private static final class GlyphFinder extends PDFTextStripper {
        private final List<Glyph> out;
        private final PDDocument doc;

        GlyphFinder(PDDocument doc, List<Glyph> out) {
            this.doc = doc;
            this.out = out;
        }

        @Override
        protected void writeString(String text, List<TextPosition> positions) {
            PDPage page = doc.getPage(getCurrentPageNo() - 1);
            float height = page.getMediaBox().getHeight();
            for (TextPosition p : positions) {
                float baseline = height - p.getYDirAdj();
                out.add(new Glyph(getCurrentPageNo() - 1, p.getXDirAdj(), p.getXDirAdj() + p.getWidthDirAdj(),
                        baseline - 2, baseline + p.getHeightDir(), p.getFontSizeInPt(), p.getUnicode()));
            }
        }
    }
}
