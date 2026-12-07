package com.dsh.camheic;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Minimal HEIF still-image writer: one hvc1 image item (+ optional Exif item). */
public class HeifMuxer {
    static final String TAG = "CamHeic";

    static byte[] u16(int v) { return new byte[]{(byte)(v>>8), (byte)v}; }
    static byte[] u32(long v) { return new byte[]{(byte)(v>>24),(byte)(v>>16),(byte)(v>>8),(byte)v}; }
    static byte[] u8(int v) { return new byte[]{(byte)v}; }

    public static void write(File out, int width, int height, byte[] csd0, byte[] rawFrame, byte[] exifTiff) throws IOException {
        List<byte[]> nals = splitNals(csd0);
        byte[] hvcC = buildHvcC(nals);
        byte[] ispe = box("ispe", concat(new byte[4], u32(width), u32(height)));
        List<byte[]> frameNals = splitNals(rawFrame);
        byte[] itemData = packLengthPrefixed(frameNals);

        byte[] exifItem = null;
        if (exifTiff != null && exifTiff.length > 8) {
            exifItem = concat(u32(0), exifTiff);
        }
        int itemCount = exifItem == null ? 1 : 2;

        byte[] ftyp = box("ftyp", concat("heic".getBytes(StandardCharsets.US_ASCII), u32(0),
                "mif1".getBytes(StandardCharsets.US_ASCII), "heic".getBytes(StandardCharsets.US_ASCII)));

        byte[] meta0 = buildMeta(hvcC, ispe, itemData.length, 0, exifItem, 0);
        long imgOffset = ftyp.length + meta0.length + 8;
        long exifOffset = imgOffset + itemData.length;
        byte[] meta = buildMeta(hvcC, ispe, itemData.length, imgOffset, exifItem, exifOffset);

        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        buf.write(ftyp);
        buf.write(meta);
        buf.write(boxHeader("mdat", itemData.length + (exifItem == null ? 0 : exifItem.length)));
        buf.write(itemData);
        if (exifItem != null) buf.write(exifItem);
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(buf.toByteArray());
        }
        Log.d(TAG, "heif items=" + itemCount + " exif=" + (exifItem == null ? 0 : exifTiff.length));
    }

    static byte[] buildMeta(byte[] hvcC, byte[] ispe, int dataLen, long dataOffset, byte[] exifItem, long exifOffset) throws IOException {
        ByteArrayOutputStream meta = new ByteArrayOutputStream();
        meta.write(box("hdlr", concat(new byte[4], u32(0), "pict".getBytes(StandardCharsets.US_ASCII), new byte[12], u8(0))));
        meta.write(box("pitm", concat(new byte[4], u16(1))));

        byte[] infe1 = concat(new byte[]{2,0,0,0}, u16(1), u16(0),
                "hvc1".getBytes(StandardCharsets.US_ASCII), "Image".getBytes(StandardCharsets.US_ASCII), u8(0));
        ByteArrayOutputStream iinf = new ByteArrayOutputStream();
        iinf.write(new byte[4]);
        iinf.write(u16(exifItem == null ? 1 : 2));
        iinf.write(box("infe", infe1));
        if (exifItem != null) {
            byte[] infe2 = concat(new byte[]{2,0,0,0}, u16(2), u16(0),
                    "Exif".getBytes(StandardCharsets.US_ASCII), "Exif".getBytes(StandardCharsets.US_ASCII), u8(0));
            iinf.write(box("infe", infe2));
        }
        meta.write(box("iinf", iinf.toByteArray()));

        ByteArrayOutputStream iloc = new ByteArrayOutputStream();
        iloc.write(new byte[]{0,0,0,0, 0x44, 0x00});
        iloc.write(u16(exifItem == null ? 1 : 2));
        iloc.write(u16(1)); iloc.write(u16(0));
        iloc.write(u16(1)); iloc.write(u32(dataOffset)); iloc.write(u32(dataLen));
        if (exifItem != null) {
            iloc.write(u16(2)); iloc.write(u16(0));
            iloc.write(u16(1)); iloc.write(u32(exifOffset)); iloc.write(u32(exifItem.length));
        }
        meta.write(box("iloc", iloc.toByteArray()));

        byte[] colr = box("colr", concat("nclx".getBytes(StandardCharsets.US_ASCII), u16(1), u16(13), u16(1), u8(0x80)));
        byte[] ipco = concat(box("hvcC", hvcC), ispe, colr);
        ByteArrayOutputStream ipma = new ByteArrayOutputStream();
        ipma.write(new byte[4]);
        ipma.write(u32(exifItem == null ? 1 : 2));
        ipma.write(u16(1)); ipma.write(u8(3)); ipma.write(u8(0x81)); ipma.write(u8(2)); ipma.write(u8(3));
        if (exifItem != null) {
            ipma.write(u16(2)); ipma.write(u8(0));
        }
        meta.write(box("iprp", concat(box("ipco", ipco), box("ipma", ipma.toByteArray()))));
        if (exifItem != null) {
            byte[] cdsc = boxHeader("cdsc", 6);
            meta.write(box("iref", concat(new byte[4], cdsc, u16(2), u16(1), u16(1))));
        }
        return box("meta", concat(new byte[4], meta.toByteArray()));
    }

    static List<byte[]> splitNals(byte[] data) {
        if (hasStartCode(data)) return splitAnnexB(data);
        List<byte[]> out = new ArrayList<byte[]>();
        int i = 0;
        while (i + 4 <= data.length) {
            int len = ((data[i]&0xff)<<24)|((data[i+1]&0xff)<<16)|((data[i+2]&0xff)<<8)|(data[i+3]&0xff);
            i += 4;
            if (len <= 0 || i + len > data.length) break;
            byte[] n = new byte[len];
            System.arraycopy(data, i, n, 0, len);
            out.add(n);
            i += len;
        }
        return out;
    }

    static boolean hasStartCode(byte[] d) {
        for (int i = 0; i + 4 <= d.length && i < 64; i++) {
            if (d[i]==0 && d[i+1]==0 && d[i+2]==0 && d[i+3]==1) return true;
        }
        return false;
    }

    static List<byte[]> splitAnnexB(byte[] d) {
        List<int[]> starts = new ArrayList<int[]>();
        int i = 0;
        while (i + 3 < d.length) {
            if (d[i]==0 && d[i+1]==0 && d[i+2]==1) { starts.add(new int[]{i,3}); i += 3; }
            else if (i+4 <= d.length && d[i]==0 && d[i+1]==0 && d[i+2]==0 && d[i+3]==1) { starts.add(new int[]{i,4}); i += 4; }
            else i++;
        }
        List<byte[]> out = new ArrayList<byte[]>();
        for (int k = 0; k < starts.size(); k++) {
            int from = starts.get(k)[0] + starts.get(k)[1];
            int to = (k + 1 < starts.size()) ? starts.get(k + 1)[0] : d.length;
            if (to > from) {
                byte[] n = new byte[to - from];
                System.arraycopy(d, from, n, 0, n.length);
                out.add(n);
            }
        }
        return out;
    }

    static byte[] packLengthPrefixed(List<byte[]> nals) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] n : nals) {
            int len = n.length;
            o.write((len>>24)&0xff); o.write((len>>16)&0xff); o.write((len>>8)&0xff); o.write(len&0xff);
            o.write(n, 0, n.length);
        }
        return o.toByteArray();
    }

    static byte[] buildHvcC(List<byte[]> nals) {
        byte[] vps = null, sps = null, pps = null;
        for (byte[] n : nals) {
            int t = (n[0] & 0x7e) >> 1;
            if (t == 32) vps = n;
            else if (t == 33) sps = n;
            else if (t == 34) pps = n;
        }
        int profileSpace = 0, tier = 0, profileIdc = 1, levelIdc = 120;
        byte[] compat = new byte[4];
        byte[] constraints = new byte[6];
        if (sps != null && sps.length > 15) {
            int b0 = sps[3] & 0xff;
            profileSpace = (b0 >> 6) & 3;
            tier = (b0 >> 5) & 1;
            profileIdc = b0 & 0x1f;
            System.arraycopy(sps, 4, compat, 0, 4);
            System.arraycopy(sps, 8, constraints, 0, 6);
            levelIdc = sps[14] & 0xff;
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(1);
        o.write((profileSpace << 6) | (tier << 5) | profileIdc);
        o.write(compat, 0, 4);
        o.write(constraints, 0, 6);
        o.write(levelIdc);
        o.write(0xf0); o.write(0x00);
        o.write(0xfc);
        o.write(0xfc | 1);
        o.write(0xf8);
        o.write(0xf8);
        o.write(0x00); o.write(0x00);
        o.write(0x0f);
        o.write(3);
        writeArray(o, 32, vps);
        writeArray(o, 33, sps);
        writeArray(o, 34, pps);
        return o.toByteArray();
    }

    static void writeArray(ByteArrayOutputStream o, int type, byte[] nal) {
        o.write(0x80 | type);
        o.write(0); o.write(1);
        int len = nal == null ? 0 : nal.length;
        o.write((len >> 8) & 0xff); o.write(len & 0xff);
        if (nal != null) o.write(nal, 0, nal.length);
    }

    static byte[] box(String type, byte[] payload) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(boxHeader(type, payload.length));
        o.write(payload);
        return o.toByteArray();
    }

    static byte[] boxHeader(String type, int size) {
        return concat(u32(size + 8), type.getBytes(StandardCharsets.US_ASCII));
    }

    static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] r = new byte[n];
        int o = 0;
        for (byte[] p : parts) { System.arraycopy(p, 0, r, o, p.length); o += p.length; }
        return r;
    }
}
