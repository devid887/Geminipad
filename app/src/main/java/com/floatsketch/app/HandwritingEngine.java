package com.floatsketch.app;

import android.content.Context;

import com.google.mlkit.common.MlKitException;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.vision.digitalink.common.RecognitionCandidate;
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition;
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel;
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier;
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer;
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions;
import com.google.mlkit.vision.digitalink.recognition.Ink;
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext;
import com.google.mlkit.vision.digitalink.recognition.WritingArea;

import java.util.List;

/**
 * On-device ML Kit Digital Ink Recognition engine (en-US BCP-47) for FloatSketch v5.0.1.
 * Features explicit pack status tracking, one-tap download, RecognitionContext (WritingArea),
 * and multi-line paragraph recognition preserving vertical line breaks.
 */
public final class HandwritingEngine {

    public enum PackState {
        NOT_DOWNLOADED,
        DOWNLOADING,
        READY
    }

    public static final class LineChunk {
        public final Ink ink;
        public final float width;
        public final float height;

        public LineChunk(Ink ink, float width, float height) {
            this.ink = ink;
            this.width = Math.max(1f, width);
            this.height = Math.max(1f, height);
        }
    }

    public interface StatusCallback {
        void onStatus(PackState state, String message);
    }

    public interface Callback {
        void onDownloading(String statusMessage);
        void onResult(String recognizedText);
        void onError(String message);
    }

    private static final String LANGUAGE_TAG = "en-US";
    private static volatile PackState cachedState = PackState.NOT_DOWNLOADED;
    private static volatile boolean downloadingInProgress = false;

    private HandwritingEngine() {
    }

    public static PackState getCachedState() {
        if (downloadingInProgress) return PackState.DOWNLOADING;
        return cachedState;
    }

    public static String getStatusLabel(PackState state) {
        if (state == PackState.READY) {
            return "Ready Offline ✓";
        }
        if (state == PackState.DOWNLOADING) {
            return "Downloading...";
        }
        return "Not Downloaded — Tap to Download (~20 MB)";
    }

    private static DigitalInkRecognitionModel buildModel() {
        try {
            DigitalInkRecognitionModelIdentifier id =
                    DigitalInkRecognitionModelIdentifier.fromLanguageTag(LANGUAGE_TAG);
            if (id == null) return null;
            return DigitalInkRecognitionModel.builder(id).build();
        } catch (MlKitException e) {
            return null;
        }
    }

    public static void checkPackStatus(Context context, StatusCallback callback) {
        if (downloadingInProgress) {
            if (callback != null) callback.onStatus(PackState.DOWNLOADING, getStatusLabel(PackState.DOWNLOADING));
            return;
        }
        DigitalInkRecognitionModel model = buildModel();
        if (model == null) {
            cachedState = PackState.NOT_DOWNLOADED;
            if (callback != null) callback.onStatus(PackState.NOT_DOWNLOADED, "Model unavailable");
            return;
        }
        RemoteModelManager.getInstance().isModelDownloaded(model)
                .addOnSuccessListener(downloaded -> {
                    cachedState = Boolean.TRUE.equals(downloaded)
                            ? PackState.READY
                            : PackState.NOT_DOWNLOADED;
                    if (callback != null) {
                        callback.onStatus(cachedState, getStatusLabel(cachedState));
                    }
                })
                .addOnFailureListener(err -> {
                    if (callback != null) {
                        callback.onStatus(cachedState, getStatusLabel(cachedState));
                    }
                });
    }

    public static void downloadPack(Context context, boolean offlineMode, StatusCallback callback) {
        if (downloadingInProgress) {
            if (callback != null) callback.onStatus(PackState.DOWNLOADING, getStatusLabel(PackState.DOWNLOADING));
            return;
        }
        if (offlineMode) {
            if (callback != null) {
                callback.onStatus(PackState.NOT_DOWNLOADED,
                        "Offline Mode is on — disable it to download (~20 MB)");
            }
            return;
        }
        DigitalInkRecognitionModel model = buildModel();
        if (model == null) {
            if (callback != null) callback.onStatus(PackState.NOT_DOWNLOADED, "en-US model unavailable");
            return;
        }

        downloadingInProgress = true;
        cachedState = PackState.DOWNLOADING;
        if (callback != null) callback.onStatus(PackState.DOWNLOADING, getStatusLabel(PackState.DOWNLOADING));

        RemoteModelManager manager = RemoteModelManager.getInstance();
        DownloadConditions conditions = new DownloadConditions.Builder().build();
        manager.download(model, conditions)
                .addOnSuccessListener(unused -> {
                    downloadingInProgress = false;
                    cachedState = PackState.READY;
                    if (callback != null) callback.onStatus(PackState.READY, getStatusLabel(PackState.READY));
                })
                .addOnFailureListener(err -> {
                    downloadingInProgress = false;
                    cachedState = PackState.NOT_DOWNLOADED;
                    if (callback != null) {
                        callback.onStatus(PackState.NOT_DOWNLOADED,
                                "Download failed — check connection & tap to retry");
                    }
                });
    }

    public static void recognize(Context context, Ink ink, boolean offlineMode, Callback callback) {
        recognizeWithContext(context, ink, 0f, 0f, null, offlineMode, callback);
    }

    public static void recognizeWithContext(Context context, Ink ink,
                                            float writingWidth, float writingHeight,
                                            String preContext,
                                            boolean offlineMode, Callback callback) {
        if (ink == null || ink.getStrokes().isEmpty()) {
            callback.onError("Write something with a pen first");
            return;
        }
        final DigitalInkRecognitionModel model = buildModel();
        if (model == null) {
            callback.onError("en-US handwriting model unavailable");
            return;
        }

        final RemoteModelManager modelManager = RemoteModelManager.getInstance();
        modelManager.isModelDownloaded(model)
                .addOnSuccessListener(downloaded -> {
                    if (Boolean.TRUE.equals(downloaded)) {
                        cachedState = PackState.READY;
                        runSingleRecognition(model, ink, writingWidth, writingHeight, preContext, callback);
                    } else if (offlineMode) {
                        cachedState = PackState.NOT_DOWNLOADED;
                        callback.onError("Handwriting pack not downloaded — turn off Offline Mode to download (~20 MB)");
                    } else if (downloadingInProgress) {
                        callback.onDownloading(getStatusLabel(PackState.DOWNLOADING));
                    } else {
                        downloadingInProgress = true;
                        cachedState = PackState.DOWNLOADING;
                        callback.onDownloading("Downloading en-US handwriting pack (~20 MB)…");
                        modelManager.download(model, new DownloadConditions.Builder().build())
                                .addOnSuccessListener(unused -> {
                                    downloadingInProgress = false;
                                    cachedState = PackState.READY;
                                    runSingleRecognition(model, ink, writingWidth, writingHeight, preContext, callback);
                                })
                                .addOnFailureListener(err -> {
                                    downloadingInProgress = false;
                                    cachedState = PackState.NOT_DOWNLOADED;
                                    callback.onError("Download failed — check internet connection");
                                });
                    }
                })
                .addOnFailureListener(err -> callback.onError("Could not check handwriting pack status"));
    }

    public static void recognizeLines(Context context, List<LineChunk> chunks,
                                      String initialPreContext,
                                      boolean offlineMode, Callback callback) {
        if (chunks == null || chunks.isEmpty()) {
            callback.onError("Write something with a pen first");
            return;
        }
        if (chunks.size() == 1) {
            LineChunk c = chunks.get(0);
            recognizeWithContext(context, c.ink, c.width, c.height, initialPreContext, offlineMode, callback);
            return;
        }

        final DigitalInkRecognitionModel model = buildModel();
        if (model == null) {
            callback.onError("en-US handwriting model unavailable");
            return;
        }

        final RemoteModelManager modelManager = RemoteModelManager.getInstance();
        modelManager.isModelDownloaded(model)
                .addOnSuccessListener(downloaded -> {
                    if (Boolean.TRUE.equals(downloaded)) {
                        cachedState = PackState.READY;
                        final DigitalInkRecognizer recognizer = DigitalInkRecognition.getClient(
                                DigitalInkRecognizerOptions.builder(model).build());
                        runLineQueue(recognizer, chunks, 0, new StringBuilder(),
                                initialPreContext != null ? initialPreContext : "", callback);
                    } else if (offlineMode) {
                        cachedState = PackState.NOT_DOWNLOADED;
                        callback.onError("Handwriting pack not downloaded — turn off Offline Mode to download (~20 MB)");
                    } else if (downloadingInProgress) {
                        callback.onDownloading(getStatusLabel(PackState.DOWNLOADING));
                    } else {
                        downloadingInProgress = true;
                        cachedState = PackState.DOWNLOADING;
                        callback.onDownloading("Downloading en-US handwriting pack (~20 MB)…");
                        modelManager.download(model, new DownloadConditions.Builder().build())
                                .addOnSuccessListener(unused -> {
                                    downloadingInProgress = false;
                                    cachedState = PackState.READY;
                                    final DigitalInkRecognizer recognizer = DigitalInkRecognition.getClient(
                                            DigitalInkRecognizerOptions.builder(model).build());
                                    runLineQueue(recognizer, chunks, 0, new StringBuilder(),
                                            initialPreContext != null ? initialPreContext : "", callback);
                                })
                                .addOnFailureListener(err -> {
                                    downloadingInProgress = false;
                                    cachedState = PackState.NOT_DOWNLOADED;
                                    callback.onError("Download failed — check internet connection");
                                });
                    }
                })
                .addOnFailureListener(err -> callback.onError("Could not check handwriting pack status"));
    }

    private static void runLineQueue(DigitalInkRecognizer recognizer, List<LineChunk> chunks,
                                     int index, StringBuilder out, String preContext, Callback callback) {
        if (index >= chunks.size()) {
            recognizer.close();
            String finalStr = out.toString().trim();
            if (finalStr.isEmpty()) {
                callback.onError("No text recognized");
            } else {
                callback.onResult(finalStr);
            }
            return;
        }
        LineChunk chunk = chunks.get(index);
        RecognitionContext ctx = buildContext(chunk.width, chunk.height, preContext);
        recognizer.recognize(chunk.ink, ctx)
                .addOnSuccessListener(result -> {
                    List<RecognitionCandidate> candidates = result.getCandidates();
                    String nextPre = preContext;
                    if (candidates != null && !candidates.isEmpty()) {
                        String text = candidates.get(0).getText();
                        if (text != null && !text.trim().isEmpty()) {
                            String trimmed = text.trim();
                            if (out.length() > 0) out.append('\n');
                            out.append(trimmed);
                            nextPre = trimmed;
                        }
                    }
                    runLineQueue(recognizer, chunks, index + 1, out, nextPre, callback);
                })
                .addOnFailureListener(err -> runLineQueue(recognizer, chunks, index + 1, out, preContext, callback));
    }

    private static void runSingleRecognition(DigitalInkRecognitionModel model, Ink ink,
                                             float writingWidth, float writingHeight,
                                             String preContext, Callback callback) {
        final DigitalInkRecognizer recognizer = DigitalInkRecognition.getClient(
                DigitalInkRecognizerOptions.builder(model).build());
        RecognitionContext ctx = buildContext(writingWidth, writingHeight, preContext);
        (ctx != null ? recognizer.recognize(ink, ctx) : recognizer.recognize(ink))
                .addOnSuccessListener(result -> {
                    List<RecognitionCandidate> candidates = result.getCandidates();
                    if (candidates == null || candidates.isEmpty()) {
                        callback.onError("No text recognized");
                    } else {
                        String text = candidates.get(0).getText();
                        if (text == null || text.trim().isEmpty()) {
                            callback.onError("No text recognized");
                        } else {
                            callback.onResult(text.trim());
                        }
                    }
                })
                .addOnFailureListener(err -> callback.onError("Handwriting recognition failed"))
                .addOnCompleteListener(task -> recognizer.close());
    }

    private static RecognitionContext buildContext(float width, float height, String preContext) {
        RecognitionContext.Builder b = RecognitionContext.builder();
        boolean hasAny = false;
        if (width > 1f && height > 1f) {
            b.setWritingArea(new WritingArea(width, height));
            hasAny = true;
        }
        if (preContext != null && !preContext.isEmpty()) {
            // Keep tail <= 100 chars for fast context hinting
            String tail = preContext.length() > 100
                    ? preContext.substring(preContext.length() - 100)
                    : preContext;
            b.setPreContext(tail);
            hasAny = true;
        }
        return hasAny ? b.build() : null;
    }
}
