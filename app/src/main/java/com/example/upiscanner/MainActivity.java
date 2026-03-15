package com.example.upiscanner;

import android.Manifest;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.util.Size;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraControl;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.MeteringPoint;
import androidx.camera.core.MeteringPointFactory;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;

import com.google.android.gms.tasks.OnSuccessListener;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScannerOptions;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final int REQUEST_CODE_PERMISSIONS = 10;
    private static final String[] REQUIRED_PERMISSIONS = new String[] { Manifest.permission.CAMERA };
    private static final String TAG = "UpiScanner";

    private PreviewView previewView;
    private FloatingActionButton fabFlashlight;
    private FloatingActionButton fabGallery;

    private ExecutorService cameraExecutor;
    private CameraControl cameraControl;
    private CameraInfo cameraInfo;
    private boolean isTorchOn = false;
    private boolean userManuallyToggledTorch = false; // State to prevent auto-torch from overriding user intent

    // Bottom Sheet
    private BottomSheetDialog bottomSheetDialog;
    private boolean isBottomSheetShowing = false;

    // Feedback
    private Vibrator vibrator;

    // Image Picker
    private ActivityResultLauncher<String> galleryLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Edge-to-Edge UI
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        setContentView(R.layout.activity_main);

        previewView = findViewById(R.id.previewView);
        fabFlashlight = findViewById(R.id.fabFlashlight);
        fabGallery = findViewById(R.id.fabGallery);

        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);

        // Setup Gallery Launcher
        galleryLauncher = registerForActivityResult(
                new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri != null) {
                        processGalleryImage(uri);
                    }
                });

        // Request camera permissions
        if (allPermissionsGranted()) {
            startCamera();
        } else {
            ActivityCompat.requestPermissions(
                    this, REQUIRED_PERMISSIONS, REQUEST_CODE_PERMISSIONS);
        }

        fabFlashlight.setOnClickListener(v -> {
            if (cameraControl != null) {
                userManuallyToggledTorch = true;
                isTorchOn = !isTorchOn;
                cameraControl.enableTorch(isTorchOn);
            }
        });

        fabGallery.setOnClickListener(v -> {
            galleryLauncher.launch("image/*");
        });

        cameraExecutor = Executors.newSingleThreadExecutor();

        setupBottomSheet();
    }

    private void setupBottomSheet() {
        bottomSheetDialog = new BottomSheetDialog(this);
        View bottomSheetView = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_result, null);
        bottomSheetDialog.setContentView(bottomSheetView);

        Button btnScanAgain = bottomSheetView.findViewById(R.id.btnScanAgain);
        btnScanAgain.setOnClickListener(v -> {
            bottomSheetDialog.dismiss();
        });

        bottomSheetDialog.setOnDismissListener(dialog -> {
            isBottomSheetShowing = false;
        });
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> cameraProviderFuture = ProcessCameraProvider.getInstance(this);

        cameraProviderFuture.addListener(() -> {
            try {
                ProcessCameraProvider cameraProvider = cameraProviderFuture.get();

                Preview preview = new Preview.Builder()
                        // Target a 4:3 common fast resolution (e.g. 1440x1080 or 1280x960)
                        // It helps keep scanning speed extremely fast by not processing 4K frames
                        .setTargetResolution(new Size(1280, 960))
                        .build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());

                CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;

                ImageAnalysis imageAnalysis = new ImageAnalysis.Builder()
                        // .setTargetResolution(new Size(1280, 960))
                        // STRATEGY_KEEP_ONLY_LATEST is crucial for motion support (drops frames instead
                        // of queueing)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();

                imageAnalysis.setAnalyzer(cameraExecutor, new QrCodeAnalyzer(new QrCodeAnalyzer.QrCodeListener() {
                    @Override
                    public void onQrCodeScanned(String qrCodeText, int qrBoxWidth, int frameWidth) {
                        // 1. Auto Zoom if QR code is very small / far away (damaged or distant)
                        double ratio = (double) qrBoxWidth / frameWidth;
                        // If QR code occupies less than 20% of the frame width, dynamically zoom in
                        if (ratio < 0.20 && cameraControl != null) {
                            Log.d(TAG, "QR code looks small (" + ratio + " proportion), trigger Auto-Zoom");
                            // Set straight to a moderate 2x zoom
                            cameraControl.setZoomRatio(2.0f);
                        }

                        // 2. Show Result
                        if (!isBottomSheetShowing) {
                            runOnUiThread(() -> showResult(qrCodeText));
                        }
                    }

                    @Override
                    public void onLowLightDetected(boolean isLowLight) {
                        // 3. Auto Torch in Low Light (if user hasn't manually overridden it)
                        if (isLowLight && !isTorchOn && !userManuallyToggledTorch && cameraControl != null) {
                            Log.d(TAG, "Low light detected, engaging auto-torch");
                            isTorchOn = true;
                            cameraControl.enableTorch(true);
                        }
                    }
                }));

                cameraProvider.unbindAll();

                Camera camera = cameraProvider.bindToLifecycle(
                        MainActivity.this, cameraSelector, preview, imageAnalysis);

                cameraControl = camera.getCameraControl();
                cameraInfo = camera.getCameraInfo();

                // 4. Contrast Boost via Exposure Compensation mapping
                // Forcing exposure slightly up or down can aid black vs white reflection
                // contrast
                // (Depends on device, we set it to +1 index if available)
                if (camera.getCameraInfo().getExposureState().isExposureCompensationSupported()) {
                    cameraControl.setExposureCompensationIndex(1);
                }

                // 5. Setup Continuous Center Auto-Focus
                // This forces the lens to constantly seek focus right in the middle of our
                // overlay
                previewView.post(() -> {
                    MeteringPointFactory factory = previewView.getMeteringPointFactory();
                    float cx = previewView.getWidth() / 2f;
                    float cy = previewView.getHeight() / 2f;
                    MeteringPoint point = factory.createPoint(cx, cy);
                    FocusMeteringAction action = new FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF |
                            FocusMeteringAction.FLAG_AWB)
                            .setAutoCancelDuration(2, java.util.concurrent.TimeUnit.SECONDS)
                            .build();
                    cameraControl.startFocusAndMetering(action);
                });

                // 6. Setup Gestures (Pinch to Zoom, Double Tap to Zoom, Tap to focus)
                setupGestures();

            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Use case binding failed", e);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void showResult(String text) {
        isBottomSheetShowing = true;

        // Trigger Haptic Feedback
        // if (vibrator != null) {
        // vibrator.vibrate(VibrationEffect.createOneShot(50,
        // VibrationEffect.DEFAULT_AMPLITUDE));
        // }

        // Trigger Beep Sound
        try {
            ToneGenerator toneGen = new ToneGenerator(AudioManager.STREAM_MUSIC, 100);
            toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
            toneGen.release();
        } catch (Exception e) {
            Log.e(TAG, "Failed to play beep", e);
        }

        // Show UI
        TextView tvScannedData = bottomSheetDialog.findViewById(R.id.tvScannedData);
        if (tvScannedData != null) {
            tvScannedData.setText(text);
        }
        bottomSheetDialog.show();
    }

    private boolean allPermissionsGranted() {
        for (String permission : REQUIRED_PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(
                    this, permission) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    // @SuppressLint("ClickableViewAccessibility")
    private void setupGestures() {
        ScaleGestureDetector scaleGestureDetector = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        if (cameraInfo != null && cameraControl != null) {
                            float currentZoomRatio = cameraInfo.getZoomState().getValue().getZoomRatio();
                            float delta = detector.getScaleFactor();
                            cameraControl.setZoomRatio(currentZoomRatio * delta);
                        }
                        return true;
                    }
                });

        GestureDetector gestureDetector = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        if (cameraInfo != null && cameraControl != null) {
                            float currentZoomRatio = cameraInfo.getZoomState().getValue().getZoomRatio();
                            float minZoom = cameraInfo.getZoomState().getValue().getMinZoomRatio();
                            // Toggle between 2x and 1x
                            if (currentZoomRatio > minZoom * 1.5f) {
                                cameraControl.setZoomRatio(minZoom);
                            } else {
                                cameraControl.setZoomRatio(minZoom * 2.0f);
                            }
                            return true;
                        }
                        return false;
                    }

                    @Override
                    public boolean onSingleTapConfirmed(MotionEvent e) {
                        if (cameraControl != null) {
                            MeteringPointFactory factory = previewView.getMeteringPointFactory();
                            MeteringPoint point = factory.createPoint(e.getX(), e.getY());
                            FocusMeteringAction action = new FocusMeteringAction.Builder(point,
                                    FocusMeteringAction.FLAG_AF).build();
                            cameraControl.startFocusAndMetering(action);
                            return true;
                        }
                        return false;
                    }
                });

        previewView.setOnTouchListener((v, event) -> {
            boolean a = scaleGestureDetector.onTouchEvent(event);
            boolean b = gestureDetector.onTouchEvent(event);
            return a || b || v.onTouchEvent(event);
        });
    }

    private void processGalleryImage(Uri uri) {
        try {
            InputImage image = InputImage.fromFilePath(this, uri);
            BarcodeScannerOptions options = new BarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .build();
            BarcodeScanner scanner = BarcodeScanning.getClient(options);

            scanner.process(image)
                    .addOnSuccessListener(new OnSuccessListener<List<Barcode>>() {
                        @Override
                        public void onSuccess(List<Barcode> barcodes) {
                            if (!barcodes.isEmpty()) {
                                String rawValue = barcodes.get(0).getRawValue();
                                if (rawValue != null) {
                                    showResult(rawValue);
                                }
                            } else {
                                Toast.makeText(MainActivity.this, "No QR Code found in image", Toast.LENGTH_SHORT)
                                        .show();
                            }
                        }
                    });
        } catch (IOException e) {
            Log.e(TAG, "Failed to load image", e);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
            @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
                startCamera();
            } else {
                Toast.makeText(this,
                        "Permissions not granted by the user.",
                        Toast.LENGTH_SHORT).show();
                finish();
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cameraExecutor.shutdown();
    }
}
