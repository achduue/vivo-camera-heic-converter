package com.dsh.camheic;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Watches MediaStore for new camera JPEGs and converts them to HEIC (metadata preserved). */
public class Worker extends Thread {
    static final String TAG = "CamHeic";
    static final String PREFS = "camheic";
    static final String KEY_MARK = "mark_date_added";

    volatile boolean running = true;
    int consecutiveFailures = 0;

    public Worker() { setName("CamHeicWorker"); }

    @Override
    public void run() {
        Context ctx = null;
        for (int i = 0; i < 60 && ctx == null; i++) {
            ctx = appContext();
            if (ctx == null) sleepQuiet(500);
        }
        if (ctx == null) { Log.e(TAG, "no app context"); return; }
        Log.i(TAG, "worker started");

        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long mark = sp.getLong(KEY_MARK, 0);
        if (mark == 0) {
            mark = System.currentTimeMillis() / 1000L - 3;
            sp.edit().putLong(KEY_MARK, mark).apply();
            Log.i(TAG, "init mark=" + mark);
        }

        while (running) {
            try {
                long newMark = convertPending(ctx, mark);
                if (newMark > mark) {
                    mark = newMark;
                    sp.edit().putLong(KEY_MARK, mark).apply();
                }
            } catch (Throwable t) {
                Log.e(TAG, "loop error " + t);
            }
            sleepQuiet(1500);
        }
    }

    long convertPending(Context ctx, long mark) {
        ContentResolver cr = ctx.getContentResolver();
        Uri base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String[] cols = {
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.LATITUDE,
                MediaStore.Images.Media.LONGITUDE,
                MediaStore.Images.Media.ORIENTATION,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.IS_PENDING,
        };
        String sel = MediaStore.Images.Media.DATE_ADDED + " > ? AND " + MediaStore.Images.Media.MIME_TYPE + "='image/jpeg'";
        String[] args = { String.valueOf(mark) };
        Cursor c = null;
        long newMark = mark;
        try {
            c = cr.query(base, cols, sel, args, MediaStore.Images.Media.DATE_ADDED + " ASC");
            while (c != null && c.moveToNext()) {
                long id = c.getLong(0);
                String name = c.getString(1);
                String path = c.getString(2);
                long dateAdded = c.getLong(3);
                long dateTaken = c.getLong(4);
                double lat = c.getDouble(5);
                double lon = c.getDouble(6);
                int orientation = c.getInt(7);
                String relPath = c.getString(8);
                int pending = c.getInt(9);
                if (name == null || !name.toLowerCase().endsWith(".jpg")) { newMark = Math.max(newMark, dateAdded); continue; }
                if (relPath != null && !relPath.startsWith("DCIM/")) { newMark = Math.max(newMark, dateAdded); continue; }
                if (path == null) { newMark = Math.max(newMark, dateAdded); continue; }
                File jpg = new File(path);
                String baseName = name.substring(0, name.length() - 4);
                if (new File(jpgDir(path), baseName + ".mp4").exists()) {
                    Log.i(TAG, "skip live photo " + name);
                    newMark = Math.max(newMark, dateAdded);
                    continue;
                }
                if (pending != 0) { break; } // camera still writing, retry later
                if (!jpg.exists() || jpg.length() == 0) { break; }
                long sizeBefore = jpg.length();
                long mtimeBefore = jpg.lastModified();
                if (System.currentTimeMillis() - mtimeBefore < 2000) break; // let file settle
                if (jpg.length() != sizeBefore) break;

                boolean ok = convertOne(ctx, id, jpg, name, dateAdded, dateTaken, lat, lon, orientation, relPath, sizeBefore, mtimeBefore);
                if (ok) {
                    consecutiveFailures = 0;
                    newMark = Math.max(newMark, dateAdded);
                } else {
                    consecutiveFailures++;
                    Log.w(TAG, "convert failed (" + consecutiveFailures + ") " + name);
                    if (consecutiveFailures >= 3) {
                        consecutiveFailures = 0;
                        newMark = Math.max(newMark, dateAdded);
                    }
                    break; // retry from this row later
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "query error " + t);
        } finally {
            try { if (c != null) c.close(); } catch (Throwable ignored) {}
        }
        return newMark;
    }

    static String jpgDir(String path) {
        int i = path.lastIndexOf('/');
        return i > 0 ? path.substring(0, i) : path;
    }

    boolean convertOne(Context ctx, long id, File jpg, String name, long dateAdded, long dateTaken,
                       double lat, double lon, int orientation, String relPath,
                       long sizeBefore, long mtimeBefore) {
        File tmp = new File(ctx.getCacheDir(), "camheic_" + id + ".heic");
        try {
            if (!Convert.toHeic(jpg, tmp)) return false;
            if (System.currentTimeMillis() - mtimeBefore < 1000 || jpg.length() != sizeBefore) {
                Log.w(TAG, "file changed during convert: " + name);
                tmp.delete();
                return false;
            }
            if (!validate(ctx, tmp)) return false;
            String base = name.substring(0, name.length() - 4);
            String heicName = base + ".heic";
            String rp = (relPath == null || relPath.isEmpty()) ? "DCIM/Camera/" : relPath;
            if (!rp.endsWith("/")) rp = rp + "/";

            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, heicName);
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/heic");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, rp);
            v.put(MediaStore.Images.Media.DATE_ADDED, dateAdded);
            if (dateTaken > 0) v.put(MediaStore.Images.Media.DATE_TAKEN, dateTaken);
            if (lat != 0 || lon != 0) {
                v.put(MediaStore.Images.Media.LATITUDE, lat);
                v.put(MediaStore.Images.Media.LONGITUDE, lon);
            }
            v.put(MediaStore.Images.Media.ORIENTATION, orientation);
            Uri baseUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            if (android.os.Build.VERSION.SDK_INT >= 29) v.put(MediaStore.Images.Media.IS_PENDING, 1);
            Uri ins = ctx.getContentResolver().insert(baseUri, v);
            if (ins == null) { Log.w(TAG, "insert failed " + heicName); return false; }
            InputStream is = null;
            OutputStream os = null;
            try {
                os = ctx.getContentResolver().openOutputStream(ins);
                is = new FileInputStream(tmp);
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                os.flush();
            } finally {
                try { if (is != null) is.close(); } catch (Throwable ignored) {}
                try { if (os != null) os.close(); } catch (Throwable ignored) {}
            }
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                ctx.getContentResolver().update(ins, done, null, null);
            }
            int del = ctx.getContentResolver().delete(ContentUris.withAppendedId(baseUri, id), null, null);
            Log.i(TAG, "converted " + name + " -> " + heicName + " (" + tmp.length() + "B, del=" + del + ")");
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "convertOne error " + t);
            return false;
        } finally {
            try { tmp.delete(); } catch (Throwable ignored) {}
        }
    }

    boolean validate(Context ctx, File heic) {
        try {
            ImageDecoder.Source s = ImageDecoder.createSource(heic);
            ImageDecoder.decodeBitmap(s, new ValListener(256));
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "validate error " + t);
            return false;
        }
    }

    static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    static Context appContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) return (Context) app;
        } catch (Throwable t) {
            return null;
        }
        return null;
    }
}
