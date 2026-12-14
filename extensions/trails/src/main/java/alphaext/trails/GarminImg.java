package alphaext.trails;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Reads Garmin IMG maps (classic, unencrypted, as made by mkgmap, such as trail exports for Garmin devices): the
 * container's sub-files and the polylines with their type and label from TRE/RGN/LBL. Format reference: the public
 * "Garmin IMG format" notes used by mkgmap and QMapShack.
 */
final class GarminImg {
    public final Map<String, byte[]> files = new LinkedHashMap<>();
    private final byte[] d;
    private final int block;

    GarminImg(File path) throws IOException {
        this(readAll(path));
    }

    GarminImg(byte[] data) throws IOException {
        d = data;
        if (d.length < 0x200 || d[0] != 0) {
            throw new IOException(d.length < 0x200 ? "file too small" : "XOR-scrambled IMG files are not supported");
        }
        if (!ascii(d, 0x10, 6).equals("DSKIMG") || !ascii(d, 0x41, 6).equals("GARMIN")) {
            throw new IOException("not a Garmin IMG file");
        }
        block = 1 << (u8(d, 0x61) + u8(d, 0x62));
        readFat();
    }

    /** The map's description from the IMG header, or "". */
    public String description() {
        String s = ascii(d, 0x49, 20) + ascii(d, 0x65, 31);
        int z = s.indexOf('\0');
        return (z >= 0 ? s.substring(0, z) : s).trim();
    }

    private static byte[] readAll(File f) throws IOException {
        long n = f.length();
        if (n > Integer.MAX_VALUE) throw new IOException("file too large");
        byte[] b = new byte[(int) n];
        try (InputStream in = new FileInputStream(f)) {
            int off = 0;
            while (off < b.length) {
                int r = in.read(b, off, b.length - off);
                if (r < 0) throw new IOException("short read");
                off += r;
            }
        }
        return b;
    }

    private static final class Rec {
        int size;
        final List<Integer> blocks = new ArrayList<>();
    }

    private void readFat() {
        int off = 0x600;
        Integer end = null;
        Map<String, Rec> entries = new LinkedHashMap<>();
        while (off + 512 <= d.length) {
            if (d[off] != 1) break;
            String name = rstrip(latin1(d, off + 1, 8));
            String ext = latin1(d, off + 9, 3);
            int size = s32le(d, off + 12);
            int part = u16le(d, off + 0x11);
            String key = name + "." + ext;
            if (name.trim().isEmpty()) {
                if (end == null) end = 0x600 + size;
            }
            Rec rec = entries.get(key);
            if (rec == null) {
                rec = new Rec();
                entries.put(key, rec);
            }
            if (part == 0) rec.size = size;
            for (int i = 0; i < 240; i++) {
                int b = u16le(d, off + 0x20 + 2 * i);
                if (b != 0xFFFF) rec.blocks.add(b);
            }
            off += 512;
            if (end != null && off >= end) break;
        }
        for (Map.Entry<String, Rec> e : entries.entrySet()) {
            String key = e.getKey();
            if (key.split("\\.", -1)[0].trim().isEmpty()) continue;
            Rec rec = e.getValue();
            int total = Math.min(rec.size, rec.blocks.size() * block);
            byte[] buf = new byte[Math.max(total, 0)];
            int w = 0;
            for (int b : rec.blocks) {
                if (w >= buf.length) break;
                int from = b * block;
                int n = Math.min(block, buf.length - w);
                n = Math.min(n, Math.max(0, d.length - from));
                if (n <= 0) break;
                System.arraycopy(d, from, buf, w, n);
                w += n;
            }
            if (w < buf.length) {
                byte[] cut = new byte[w];
                System.arraycopy(buf, 0, cut, 0, w);
                buf = cut;
            }
            files.put(key, buf);
        }
    }

    /** Map tile names (8 digits) that have TRE, RGN and LBL, sorted. */
    public List<String> maps() {
        TreeSet<String> names = new TreeSet<>();
        for (String k : files.keySet()) {
            if (k.endsWith(".TRE")) names.add(k.split("\\.", -1)[0]);
        }
        List<String> out = new ArrayList<>();
        for (String n : names) {
            if (files.containsKey(n + ".RGN") && files.containsKey(n + ".LBL")) out.add(n);
        }
        return out;
    }

    /** (north, east, south, west) in degrees of a map tile. */
    public double[] tileBounds(String name) {
        byte[] tre = files.get(name + ".TRE");
        return new double[] {unitsToDeg(s24(tre, 0x15)), unitsToDeg(s24(tre, 0x18)),
                unitsToDeg(s24(tre, 0x1B)), unitsToDeg(s24(tre, 0x1E))};
    }

    public static double unitsToDeg(long u) {
        return u * 360.0 / (1 << 24);
    }

    /** Receives each polyline: its type, label and points as Garmin map units (lat, lon pairs). */
    public interface LineSink {
        void line(int type, String label, int[] latLonUnits, int count);
    }

    /** Every polyline of the most detailed level of map tile {@code name}. */
    public void polylines(String name, LineSink sink) {
        byte[] tre = files.get(name + ".TRE");
        byte[] rgn = files.get(name + ".RGN");
        Label labels = new Label(files.get(name + ".LBL"));
        int lvOff = s32le(tre, 0x21), lvSize = s32le(tre, 0x25);
        int sdOff = s32le(tre, 0x29);
        int nLevels = lvSize / 4;
        int[] lvBits = new int[nLevels], lvCount = new int[nLevels];
        for (int i = 0; i < nLevels; i++) {
            int p = lvOff + 4 * i;
            lvBits[i] = u8(tre, p + 1);
            lvCount[i] = u16le(tre, p + 2);
        }
        int dataOff = s32le(rgn, 0x15), dataSize = s32le(rgn, 0x19);
        // subdivisions: all levels in order; the last level's records have no next-level field
        List<int[]> subs = new ArrayList<>();   // li, bits, roff, kinds, clon, clat
        int p = sdOff;
        for (int li = 0; li < nLevels; li++) {
            int rec = li == nLevels - 1 ? 14 : 16;
            for (int c = 0; c < lvCount[li]; c++) {
                subs.add(new int[] {li, lvBits[li], u24(tre, p), u8(tre, p + 3), s24(tre, p + 4), s24(tre, p + 7)});
                p += rec;
            }
        }
        int last = nLevels - 1;
        int[] buf = new int[256];
        for (int i = 0; i < subs.size(); i++) {
            int[] s = subs.get(i);
            int li = s[0], bits = s[1], roff = s[2], kinds = s[3], clon = s[4], clat = s[5];
            if (li != last || (kinds & 0x40) == 0) continue;
            int end = i + 1 < subs.size() ? subs.get(i + 1)[2] : dataSize;
            int base = dataOff + roff;
            int[] secAll = {0x10, 0x20, 0x40, 0x80};
            List<Integer> sec = new ArrayList<>();
            for (int k : secAll) if ((kinds & k) != 0) sec.add(k);
            int nPtr = sec.size() - 1;
            int[] starts = new int[sec.size()], ends = new int[sec.size()];
            starts[0] = 2 * nPtr;
            for (int j = 0; j < nPtr; j++) {
                int ptr = u16le(rgn, base + 2 * j);
                starts[j + 1] = ptr;
                ends[j] = ptr;
            }
            ends[nPtr] = end - roff;
            int k = sec.indexOf(0x40);
            int q = base + starts[k], qend = base + ends[k];
            int shift = 24 - bits;
            while (q < qend) {
                int t = u8(rgn, q);
                boolean two = (t & 0x80) != 0;
                int typ = t & 0x3F;
                int info = u24(rgn, q + 1);
                int dx0 = s16le(rgn, q + 4), dy0 = s16le(rgn, q + 6);
                q += 8;
                int bl;
                if (two) {
                    bl = u16le(rgn, q);
                    q += 2;
                } else {
                    bl = u8(rgn, q);
                    q += 1;
                }
                int bsInfo = u8(rgn, q);
                int bsStart = q + 1;
                q += 1 + bl;
                int x = clon + (dx0 << shift), y = clat + (dy0 << shift);
                int n = 0;
                buf[n++] = y;
                buf[n++] = x;
                Deltas deltas = new Deltas(rgn, bsStart, bl, bsInfo, (info & 0x400000) != 0);
                while (deltas.next()) {
                    x += deltas.dx << shift;
                    y += deltas.dy << shift;
                    if (n + 2 > buf.length) buf = java.util.Arrays.copyOf(buf, buf.length * 2);
                    buf[n++] = y;
                    buf[n++] = x;
                }
                int nameOfs = info & 0x3FFFFF;
                String label = nameOfs != 0 && (info & 0x800000) == 0 ? labels.get(nameOfs) : "";
                sink.line(typ, label, buf, n / 2);
            }
        }
    }

    /** LSB-first bit reader. */
    private static final class Bits {
        final byte[] b;
        final int start;
        long pos;
        long left;

        Bits(byte[] b, int start, int len) {
            this.b = b;
            this.start = start;
            int avail = Math.max(0, Math.min(len, b.length - start));
            this.left = (long) avail * 8;
        }

        int get(int n) {
            if (n > left) throw new IndexOutOfBoundsException();
            int r = 0;
            for (int i = 0; i < n; i++) {
                long bit = pos + i;
                int v = (b[start + (int) (bit >>> 3)] >> (int) (bit & 7)) & 1;
                r |= v << i;
            }
            pos += n;
            left -= n;
            return r;
        }
    }

    private static int coordBits(int base, boolean signed) {
        int n = 2 + (base <= 9 ? base : 2 * base - 9);
        return signed ? n + 1 : n;
    }

    /** Deltas of a polyline bitstream (mkgmap LinePreparer layout). */
    private static final class Deltas {
        final Bits r;
        final boolean xSame, xNeg, ySame, yNeg, extra;
        final int bx, by;
        int dx, dy;
        boolean done;

        Deltas(byte[] data, int start, int len, int bsInfo, boolean extraBit) {
            r = new Bits(data, start, len);
            boolean xs = false, xn = false, ys = false, yn = false;
            int bx0 = 0, by0 = 0;
            boolean ok = true;
            try {
                xs = r.get(1) != 0;
                xn = xs && r.get(1) != 0;
                ys = r.get(1) != 0;
                yn = ys && r.get(1) != 0;
                bx0 = coordBits(bsInfo & 0x0F, !xs);
                by0 = coordBits(bsInfo >> 4, !ys);
                if (extraBit) r.get(1);
            } catch (IndexOutOfBoundsException e) {
                ok = false;
            }
            xSame = xs;
            xNeg = xn;
            ySame = ys;
            yNeg = yn;
            bx = bx0;
            by = by0;
            extra = extraBit;
            done = !ok;
        }

        private int one(int bits, boolean same, boolean neg) {
            if (same) {
                int v = r.get(bits);
                return neg ? -v : v;
            }
            int sign = 1 << (bits - 1);
            int acc = 0;
            int v;
            while (true) {   // the "only sign bit set" value continues the number
                v = r.get(bits);
                if (v != sign) break;
                acc += v - 1;
            }
            return v < sign ? acc + v : v - (sign << 1) - acc;
        }

        boolean next() {
            if (done || r.left < bx + by) return false;
            try {
                int nx = one(bx, xSame, xNeg);
                int ny = one(by, ySame, yNeg);
                if (extra) r.get(1);
                dx = nx;
                dy = ny;
                return true;
            } catch (IndexOutOfBoundsException e) {
                done = true;
                return false;
            }
        }
    }

    /** LBL label reader (6-bit and 8-bit encodings). */
    private static final class Label {
        static final String SIX = " ABCDEFGHIJKLMNOPQRSTUVWXYZ~~~~~0123456789~~~~~~";
        static final String SIX_SYM = "@!\"#$%&'()*+,-./~~~~~~~~~~:;<=>?~~~~~~~~~~~[\\]^_";
        final byte[] d;
        final int off, mult, enc, codepage;
        final Map<Integer, String> cache = new HashMap<>();

        Label(byte[] lbl) {
            d = lbl;
            off = s32le(lbl, 0x15);
            mult = u8(lbl, 0x1D);
            enc = u8(lbl, 0x1E);
            int hdrLen = u16le(lbl, 0);
            codepage = hdrLen > 0xAC ? u16le(lbl, 0xAA) : 1252;
        }

        String get(int ofs) {
            String c = cache.get(ofs);
            if (c != null) return c;
            int p = off + (ofs << mult);
            String s;
            if (enc == 6) {
                s = six(p);
            } else {
                int e = p;
                while (e < d.length && d[e] != 0) e++;
                s = decode(d, p, e - p, codepage);
            }
            StringBuilder sb = new StringBuilder(s.length());
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (ch >= ' ') sb.append(ch);      // drop Garmin shield/format codes
            }
            String out = pyStrip(sb.toString());
            cache.put(ofs, out);
            return out;
        }

        private String six(int p) {
            StringBuilder out = new StringBuilder();
            int shift = 0;
            while (p + 3 <= d.length) {
                int v = (u8(d, p) << 16) | (u8(d, p + 1) << 8) | u8(d, p + 2);
                p += 3;
                for (int k = 18; k >= 0; k -= 6) {
                    int c = (v >> k) & 0x3F;
                    if (c > 0x2F) return out.toString();
                    if (shift == 1) {
                        out.append(c < SIX_SYM.length() ? SIX_SYM.charAt(c) : '?');
                        shift = 0;
                    } else if (shift == 2) {
                        out.append(c < 0x20 ? (char) (0x60 + c) : '?');
                        shift = 0;
                    } else if (c == 0x1C) {
                        shift = 1;
                    } else if (c == 0x1B) {
                        shift = 2;
                    } else {
                        out.append(SIX.charAt(c));
                    }
                }
            }
            return out.toString();
        }
    }

    private static String decode(byte[] b, int off, int len, int codepage) {
        Charset cs = null;
        try {
            cs = codepage == 65001 ? StandardCharsets.UTF_8 : Charset.forName("windows-" + codepage);
        } catch (RuntimeException notWindows) {
            try {
                cs = Charset.forName("Cp" + codepage);
            } catch (RuntimeException unknown) {
                cs = null;
            }
        }
        if (cs != null) {
            try {
                CharBuffer cb = cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b, off, len));
                return cb.toString();
            } catch (CharacterCodingException fallBack) {
                // not valid in the code page: fall back to Latin-1
            }
        }
        return new String(b, off, len, StandardCharsets.ISO_8859_1);
    }

    // ---- whitespace helpers (Unicode whitespace, as the label encodings use) ----
    static boolean pySpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || (c >= 0x1C && c <= 0x1F) || c == 0x85;
    }

    static String pyStrip(String s) {
        int a = 0, b = s.length();
        while (a < b && pySpace(s.charAt(a))) a++;
        while (b > a && pySpace(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }

    private static String rstrip(String s) {
        int b = s.length();
        while (b > 0 && pySpace(s.charAt(b - 1))) b--;
        return s.substring(0, b);
    }

    // ---- little-endian readers ----
    static int u8(byte[] b, int o) {
        return b[o] & 0xFF;
    }

    static int u16le(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    static int s16le(byte[] b, int o) {
        return (short) u16le(b, o);
    }

    static int s32le(byte[] b, int o) {
        return u16le(b, o) | (u16le(b, o + 2) << 16);
    }

    static int u24(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16);
    }

    static int s24(byte[] b, int o) {
        int v = u24(b, o);
        return (v & 0x800000) != 0 ? v - (1 << 24) : v;
    }

    private static String ascii(byte[] b, int o, int n) {
        return latin1(b, o, n);
    }

    private static String latin1(byte[] b, int o, int n) {
        return new String(b, o, Math.max(0, Math.min(n, b.length - o)), StandardCharsets.ISO_8859_1);
    }
}
