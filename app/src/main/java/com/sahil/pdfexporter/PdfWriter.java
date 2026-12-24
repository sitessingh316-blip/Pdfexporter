package com.sahil.pdfexporter;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** One image, one page. JPEG bytes are copied as they are, so no quality is lost. */
final class PdfWriter {
    static final class Image {
        int w, h, comps = 3, orient = 1;
        boolean jpeg, adobe;
        byte[] data;
    }

    /** Reads size and channel count from a JPEG header; null if this JPEG cannot be embedded. */
    static Image jpeg(byte[] b) {
        if (b.length < 4 || (b[0] & 255) != 255 || (b[1] & 255) != 216) return null;
        int i = 2;
        boolean adobe = false;
        while (i + 9 < b.length) {
            if ((b[i] & 255) != 255) { i++; continue; }
            int m = b[i + 1] & 255;
            if (m == 255) { i++; continue; }
            if (m == 1 || (m >= 208 && m <= 217)) { i += 2; continue; }
            int len = u16(b, i + 2);
            if (m == 238) adobe = true;
            if (m >= 192 && m <= 194) {
                if (b[i + 4] != 8) return null;
                Image img = new Image();
                img.h = u16(b, i + 5);
                img.w = u16(b, i + 7);
                img.comps = b[i + 9];
                img.jpeg = true;
                img.adobe = adobe;
                img.data = b;
                return img;
            }
            if (m == 195 || (m >= 197 && m <= 207 && m != 200 && m != 204)) return null;
            i += 2 + len;
        }
        return null;
    }

    private static int u16(byte[] b, int p) { return (b[p] & 255) << 8 | (b[p + 1] & 255); }

    private final OutputStream out;
    private long pos;
    private final long[] offsets = new long[5];
    private int count;

    private PdfWriter(OutputStream out) { this.out = out; }

    private void put(byte[] b) throws IOException { out.write(b); pos += b.length; }
    private void put(String s) throws IOException { put(s.getBytes(StandardCharsets.ISO_8859_1)); }
    private void begin() throws IOException { offsets[count++] = pos; put(count + " 0 obj\n"); }
    private void object(String body) throws IOException { begin(); put(body + "\nendobj\n"); }
    private void stream(String dict, byte[] data) throws IOException {
        begin();
        put("<< " + dict + " /Length " + data.length + " >>\nstream\n");
        put(data);
        put("\nendstream\nendobj\n");
    }

    static void write(Image img, boolean a4, OutputStream target) throws IOException {
        boolean swap = img.orient > 4;
        double w = swap ? img.h : img.w, h = swap ? img.w : img.h;
        double pw, ph, dw, dh;
        if (a4) {
            pw = w > h ? 841.89 : 595.28;
            ph = w > h ? 595.28 : 841.89;
            double s = Math.min(pw / w, ph / h);
            dw = w * s;
            dh = h * s;
        } else {
            double s = Math.min(.75, 14400 / Math.max(w, h));
            pw = dw = w * s;
            ph = dh = h * s;
        }
        double x = (pw - dw) / 2, y = (ph - dh) / 2;
        // EXIF orientation 1..8 as a matrix on the unit square
        int[][] all = {{1, 0, 0, 1, 0, 0}, {-1, 0, 0, 1, 1, 0}, {-1, 0, 0, -1, 1, 1}, {1, 0, 0, -1, 0, 1},
                {0, -1, -1, 0, 1, 1}, {0, -1, 1, 0, 0, 1}, {0, 1, 1, 0, 0, 0}, {0, 1, -1, 0, 1, 0}};
        int[] m = all[img.orient >= 1 && img.orient <= 8 ? img.orient - 1 : 0];
        byte[] content = String.format(Locale.US, "q %.4f %.4f %.4f %.4f %.4f %.4f cm /I Do Q",
                m[0] * dw, m[1] * dh, m[2] * dw, m[3] * dh, m[4] * dw + x, m[5] * dh + y)
                .getBytes(StandardCharsets.US_ASCII);
        String color = img.comps == 1 ? "/DeviceGray" : img.comps == 4 ? "/DeviceCMYK" : "/DeviceRGB";
        String decode = img.comps == 4 && img.adobe ? " /Decode [1 0 1 0 1 0 1 0]" : "";

        PdfWriter p = new PdfWriter(target);
        p.put("%PDF-1.5\n%\u00e2\u00e3\u00cf\u00d3\n");
        p.object("<< /Type /Catalog /Pages 2 0 R >>");
        p.object("<< /Type /Pages /Kids [3 0 R] /Count 1 >>");
        p.object(String.format(Locale.US, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 %.4f %.4f] "
                + "/Resources << /XObject << /I 4 0 R >> >> /Contents 5 0 R >>", pw, ph));
        p.stream("/Type /XObject /Subtype /Image /Width " + img.w + " /Height " + img.h + " /ColorSpace " + color
                + " /BitsPerComponent 8 /Filter /" + (img.jpeg ? "DCTDecode" : "FlateDecode") + decode, img.data);
        p.stream("", content);
        long xref = p.pos;
        p.put("xref\n0 6\n0000000000 65535 f \n");
        for (long o : p.offsets) p.put(String.format(Locale.US, "%010d 00000 n \n", o));
        p.put("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF");
    }
}
