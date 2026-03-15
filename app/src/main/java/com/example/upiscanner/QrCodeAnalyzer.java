package com.example.upiscanner;

import android.annotation.SuppressLint;
import android.media.Image;

import androidx.annotation.NonNull;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;

import com.google.android.gms.tasks.OnCompleteListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScannerOptions;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class QrCodeAnalyzer implements ImageAnalysis.Analyzer {

    // Thresholds
    private static final int LOW_LIGHT_THRESHOLD = 50;

    // Dedicated Thread for ML processing to avoid UI jank
    private final ExecutorService mlKitExecutor;

    public interface QrCodeListener {
        // Return both raw value and bounding box width to calculate zoom
        void onQrCodeScanned(String qrCodeText, int qrBoxWidth, int frameWidth);

        void onLowLightDetected(boolean isLowLight);
    }

    private final QrCodeListener listener;
    private final BarcodeScanner scanner;

    public QrCodeAnalyzer(QrCodeListener listener) {
        this.listener = listener;

        BarcodeScannerOptions options = new BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build();
        this.scanner = BarcodeScanning.getClient(options);
        // Single thread is enough because we use STRATEGY_KEEP_ONLY_LATEST
        this.mlKitExecutor = Executors.newSingleThreadExecutor();
    }

    @Override
    @SuppressLint("UnsafeOptInUsageError")
    public void analyze(@NonNull ImageProxy imageProxy) {
        Image mediaImage = imageProxy.getImage();
        if (mediaImage != null) {

            // 1. Calculate Luminosity (Low Light Detection)
            ByteBuffer yBuffer = imageProxy.getPlanes()[0].getBuffer();
            byte[] data = new byte[yBuffer.remaining()];
            yBuffer.get(data);
            int sum = 0;
            for (byte b : data) {
                sum += (b & 0xFF);
            }
            double luma = (double) sum / data.length;
            listener.onLowLightDetected(luma < LOW_LIGHT_THRESHOLD);

            // 2. Rotation handling for orientation/angles
            InputImage image = InputImage.fromMediaImage(mediaImage, imageProxy.getImageInfo().getRotationDegrees());

            // Frame dimensions for proportion calculation
            final int frameWidth = imageProxy.getWidth();
            final int frameHeight = imageProxy.getHeight();

            // Fire off to our dedicated executor to avoid choking the CameraX thread
            mlKitExecutor.execute(() -> {
                scanner.process(image)
                        .addOnSuccessListener(new OnSuccessListener<List<Barcode>>() {
                            @Override
                            public void onSuccess(List<Barcode> barcodes) {
                                if (!barcodes.isEmpty()) {
                                    for (Barcode barcode : barcodes) {
                                        String rawValue = barcode.getRawValue();
                                        android.graphics.Rect boundingBox = barcode.getBoundingBox();

                                        if (rawValue != null && boundingBox != null) {
                                            // Optional: Region of Interest (ROI) Check
                                            // The QR Code must fall roughly in the center 70% of the screen
                                            int cx = boundingBox.centerX();
                                            int cy = boundingBox.centerY();
                                            int minX = (int) (frameWidth * 0.15);
                                            int maxX = (int) (frameWidth * 0.85);
                                            int minY = (int) (frameHeight * 0.15);
                                            int maxY = (int) (frameHeight * 0.85);

                                            if (cx >= minX && cx <= maxX && cy >= minY && cy <= maxY) {
                                                listener.onQrCodeScanned(rawValue, boundingBox.width(), frameWidth);
                                                break; // Got one in the center, stop processing others
                                            }
                                        }
                                    }
                                }
                            }
                        })
                        .addOnCompleteListener(new OnCompleteListener<List<Barcode>>() {
                            @Override
                            public void onComplete(@NonNull com.google.android.gms.tasks.Task<List<Barcode>> task) {
                                // MUST close to process next frame
                                imageProxy.close();
                            }
                        });
            });
        } else {
            imageProxy.close();
        }
    }
}
