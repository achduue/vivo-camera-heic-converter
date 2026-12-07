package com.dsh.camheic;

import android.graphics.ImageDecoder;

public class ValListener implements ImageDecoder.OnHeaderDecodedListener {
    private final int size;
    public ValListener(int size) { this.size = size; }
    public void onHeaderDecoded(ImageDecoder d, ImageDecoder.ImageInfo info, ImageDecoder.Source src) {
        d.setTargetSize(size, size);
    }
}
