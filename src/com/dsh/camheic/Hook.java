package com.dsh.camheic;

import android.util.Log;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/** LSPosed entry: convert photos newly taken by vivo camera into HEIC. */
public class Hook implements IXposedHookLoadPackage {
    static final String TAG = "CamHeic";
    static final String CAMERA_PKG = "com.android.camera";
    static volatile boolean started = false;

    @Override
    public void handleLoadPackage(LoadPackageParam lp) {
        if (lp == null || !CAMERA_PKG.equals(lp.packageName)) return;
        log("module loaded in " + lp.processName);
        if (started) return;
        started = true;
        try {
            new Worker().start();
            log("converter worker started");
        } catch (Throwable t) {
            log("start worker failed " + t);
        }
    }

    static void log(String s) {
        try { Log.i(TAG, s); } catch (Throwable ignored) {}
        try { XposedBridge.log(TAG + ": " + s); } catch (Throwable ignored) {}
    }
}
