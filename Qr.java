package io.aimobix.vpn;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

public final class Qr {
    private Qr() {}
    public static String read(int width, int height, int[] pixels) throws Exception {
        if (width < 1 || height < 1 || width > 1600 || height > 1600 || pixels.length != width * height)
            throw new IllegalArgumentException();
        RGBLuminanceSource source = new RGBLuminanceSource(width, height, pixels);
        return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText();
    }
}
