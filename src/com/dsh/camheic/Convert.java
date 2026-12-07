package com.dsh.camheic;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.util.Log;
import android.view.Surface;

import java.io.File;
import java.nio.ByteBuffer;

/** JPEG -> HEIC (HEVC via MediaCodec + custom HEIF container). */
public class Convert {
    static final String TAG = "CamHeic";

    static byte[] extractExif(File f) {
        try {
            byte[] d = new byte[(int) Math.min(f.length(), 16L * 1024 * 1024)];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int off = 0;
            while (off < d.length) {
                int n = in.read(d, off, d.length - off);
                if (n <= 0) break;
                off += n;
            }
            in.close();
            int pos = 2;
            while (pos + 4 <= off) {
                if ((d[pos] & 0xff) != 0xff) { pos++; continue; }
                int marker = d[pos + 1] & 0xff;
                if (marker == 0xd9 || marker == 0xda) break;
                int len = ((d[pos + 2] & 0xff) << 8) | (d[pos + 3] & 0xff);
                if (len < 2) break;
                int dataStart = pos + 4;
                int dataEnd = pos + 2 + len;
                if (dataEnd > off) break;
                if (marker == 0xe1 && dataEnd - dataStart >= 6
                        && d[dataStart] == 'E' && d[dataStart + 1] == 'x'
                        && d[dataStart + 2] == 'i' && d[dataStart + 3] == 'f'
                        && d[dataStart + 4] == 0 && d[dataStart + 5] == 0) {
                    int tiffStart = dataStart + 6;
                    byte[] tiff = new byte[dataEnd - tiffStart];
                    System.arraycopy(d, tiffStart, tiff, 0, tiff.length);
                    Log.i(TAG, "exif " + tiff.length + "B");
                    return tiff;
                }
                pos = dataEnd;
            }
        } catch (Throwable t) {
            Log.e(TAG, "extractExif error " + t);
        }
        return null;
    }

    public static boolean toHeic(File jpeg, File heicOut) {
        Bitmap src = null;
        MediaCodec enc = null;
        Surface surface = null;
        try {
            src = BitmapFactory.decodeFile(jpeg.getAbsolutePath());
            if (src == null) { Log.e(TAG, "decode jpeg failed: " + jpeg); return false; }
            Log.i(TAG, "jpeg " + jpeg.length() + "B -> bitmap " + src.getWidth() + "x" + src.getHeight());
            int w = src.getWidth() & ~1;
            int h = src.getHeight() & ~1;
            Bitmap bmp = (w == src.getWidth() && h == src.getHeight())
                    ? src : Bitmap.createScaledBitmap(src, w, h, true);

            MediaFormat fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, w, h);
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 60_000_000);
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 1);
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC);
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = enc.createInputSurface();
            enc.start();
            Canvas c = surface.lockCanvas(null);
            c.drawBitmap(bmp, 0, 0, null);
            surface.unlockCanvasAndPost(c);
            enc.signalEndOfInputStream();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            byte[] frame = null;
            byte[] cfg = null;
            long deadline = System.currentTimeMillis() + 20000;
            boolean eos = false;
            while (!eos && System.currentTimeMillis() < deadline) {
                int idx = enc.dequeueOutputBuffer(info, 3000);
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue;
                if (idx < 0) continue;
                ByteBuffer buf = enc.getOutputBuffer(idx);
                if (buf != null && info.size > 0) {
                    byte[] data = new byte[info.size];
                    buf.position(info.offset);
                    buf.get(data, 0, info.size);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) cfg = data;
                    else frame = data;
                }
                eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                enc.releaseOutputBuffer(idx, false);
            }
            if (frame == null) { Log.e(TAG, "no encoded frame"); return false; }
            if (cfg == null) { Log.e(TAG, "no codec config"); return false; }
            byte[] exif = extractExif(jpeg);
            HeifMuxer.write(heicOut, w, h, cfg, frame, exif);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "convert error " + t);
            return false;
        } finally {
            try { if (enc != null) { enc.stop(); enc.release(); } } catch (Throwable ignored) {}
            try { if (surface != null) surface.release(); } catch (Throwable ignored) {}
            try { if (src != null) src.recycle(); } catch (Throwable ignored) {}
        }
    }
}
