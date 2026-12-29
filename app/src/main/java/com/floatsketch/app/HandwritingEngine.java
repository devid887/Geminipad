package com.floatsketch.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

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
 * Zero-crash on-device ML Kit Digital Ink Recognition engine (en-US BCP-47) for FloatSketch v5.0.2.
 * - Catches Throwable around every ML Kit call (prevents NoSuchMethodError / UnsatisfiedLinkError crashes).
 * - Purely asynchronous callbacks posted strictly to the main UI thread (never Tasks.await()).
 * - Always checks isModelDownloaded(model) first and auto-downloads when missing.
 * - Reuses a single synchronized DigitalInkRecognizer client safely across calls.
 * - Sanitizes stroke snapshots (finite coords, non-decreasing timestamps, non-empty strokes).
 */
public final class HandwritingEngine {

    public enum PackState {
        NOT_DOWNLOADED,
        DOWNLOADING,
        READY
    }

    public static final class InkPoint {
        public final float x;
        public final float y;
        public final long t;

        public InkPoint(float x, float y, long t) {
            this.x = Float.isFinite(x) ? x : 0f;
            this.y = Float.isFinite(y) ? y : 0f;
            this.t = Math.max(0L, t);
        }
    }

    public static final class StrokeSnapshot {
        public final List<InkPoint> points;

        public StrokeSnapshot(List<InkPoint> points) {
            this.points = points;
        }
    }

    public static final class LineChunk {
        public final Ink ink;
        public final float width;
        public final float height;

        public LineChunk(Ink ink, float width, float height) {
            this.ink = ink;
            this.width = (Float.isFinite(width) && width > 1f) ? width : 0f;
            this.height = (Float.isFinite(height) && height > 1f) ? height : 0f;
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
    private static final int MAX_PRE_CONTEXT_CHARS = 20;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Object CLIENT_LOCK = new Object();

    private static volatile PackState cachedState = PackState.NOT_DOWNLOADED;
    private static volatile boolean downloadingInProgress = false;
    private static DigitalInkRecognitionModel cachedModel = null;
    private static DigitalInkRecognizer sharedRecognizer = null;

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

    /**
     * Safely builds an ML Kit Ink from an immutable UI-thread stroke snapshot.
     * Skips empty strokes, replaces non-finite floats, and enforces non-decreasing timestamps.
     */
    public static Ink buildSafeInk(List<StrokeSnapshot> snapshots) {
        if (snapshots == null || snapshots.isEmpty()) return null;
        try {
            Ink.Builder inkBuilder = Ink.builder();
            int validStrokes = 0;
            long lastTimestamp = 0L;
            for (StrokeSnapshot snap : snapshots) {
                if (snap == null || snap.points == null || snap.points.isEmpty()) continue;
                Ink.Stroke.Builder sb = Ink.Stroke.builder();
                int validPts = 0;
                for (InkPoint p : snap.points) {
                    if (p == null) continue;
                    float x = Float.isFinite(p.x) ? p.x : 0f;
                    float y = Float.isFinite(p.y) ? p.y : 0f;
                    long t = p.t;
                    if (validStrokes == 0 && validPts == 0) {
                        lastTimestamp = Math.max(0L, t);
                    } else if (t < lastTimestamp) {
                        t = lastTimestamp;
                    } else {
                        lastTimestamp = t;
                    }
                    sb.addPoint(Ink.Point.create(x, y, lastTimestamp));
                    validPts++;
                }
                if (validPts > 0) {
                    inkBuilder.addStroke(sb.build());
                    validStrokes++;
                }
            }
            return validStrokes > 0 ? inkBuilder.build() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static DigitalInkRecognitionModel getOrBuildModel() {
        synchronized (CLIENT_LOCK) {
            if (cachedModel != null) {
                return cachedModel;
            }
            try {
                DigitalInkRecognitionModelIdentifier id =
                        DigitalInkRecognitionModelIdentifier.fromLanguageTag(LANGUAGE_TAG);
                if (id == null) return null;
                cachedModel = DigitalInkRecognitionModel.builder(id).build();
                return cachedModel;
            } catch (Throwable t) {
                return null;
            }
        }
    }

    private static DigitalInkRecognizer getOrCreateRecognizer(DigitalInkRecognitionModel model) {
        synchronized (CLIENT_LOCK) {
            if (sharedRecognizer != null) {
                return sharedRecognizer;
            }
            try {
                DigitalInkRecognizerOptions options =
                        DigitalInkRecognizerOptions.builder(model).build();
                sharedRecognizer = DigitalInkRecognition.getClient(options);
                return sharedRecognizer;
            } catch (Throwable t) {
                return null;
            }
        }
    }

    private static void postStatus(StatusCallback cb, PackState state, String msg) {
        if (cb == null) return;
        MAIN_HANDLER.post(() -> {
            try {
                cb.onStatus(state, msg);
            } catch (Throwable ignored) {
            }
        });
    }

    private static void postDownloading(Callback cb, String msg) {
        if (cb == null) return;
        MAIN_HANDLER.post(() -> {
            try {
                cb.onDownloading(msg);
            } catch (Throwable ignored) {
            }
        });
    }

    private static void postResult(Callback cb, String text) {
        if (cb == null) return;
        MAIN_HANDLER.post(() -> {
            try {
                cb.onResult(text);
            } catch (Throwable ignored) {
            }
        });
    }

    private static void postError(Callback cb, String msg) {
        if (cb == null) return;
        MAIN_HANDLER.post(() -> {
            try {
                cb.onError(msg);
            } catch (Throwable ignored) {
            }
        });
    }

    private static String friendlyError(String prefix, Throwable t) {
        if (t == null) return prefix;
        String detail = t.getMessage();
        String type = t.getClass().getSimpleName();
        if (detail != null && !detail.trim().isEmpty()) {
            return prefix + " (" + type + ")";
        }
        return prefix + " (" + type + ")";
    }

    public static void checkPackStatus(Context context, StatusCallback callback) {
        if (downloadingInProgress) {
            postStatus(callback, PackState.DOWNLOADING, getStatusLabel(PackState.DOWNLOADING));
            return;
        }
        try {
            DigitalInkRecognitionModel model = getOrBuildModel();
            if (model == null) {
                cachedState = PackState.NOT_DOWNLOADED;
                postStatus(callback, PackState.NOT_DOWNLOADED, "Model unavailable");
                return;
            }
            RemoteModelManager.getInstance().isModelDownloaded(model)
                    .addOnSuccessListener(downloaded -> {
                        cachedState = Boolean.TRUE.equals(downloaded)
                                ? PackState.READY
                                : PackState.NOT_DOWNLOADED;
                        postStatus(callback, cachedState, getStatusLabel(cachedState));
                    })
                    .addOnFailureListener(err ->
                            postStatus(callback, cachedState, getStatusLabel(cachedState)));
        } catch (Throwable t) {
            postStatus(callback, cachedState, friendlyError("Pack check failed", t));
        }
    }

    public static void downloadPack(Context context, boolean offlineMode, StatusCallback callback) {
        if (downloadingInProgress) {
            postStatus(callback, PackState.DOWNLOADING, getStatusLabel(PackState.DOWNLOADING));
            return;
        }
        if (offlineMode) {
            postStatus(callback, PackState.NOT_DOWNLOADED,
                    "Offline Mode is on — disable it to download (~20 MB)");
            return;
        }
        try {
            DigitalInkRecognitionModel model = getOrBuildModel();
            if (model == null) {
                postStatus(callback, PackState.NOT_DOWNLOADED, "en-US model unavailable");
                return;
            }

            downloadingInProgress = true;
            cachedState = PackState.DOWNLOADING;
            postStatus(callback, PackState.DOWNLOADING, getStatusLabel(PackState.DOWNLOADING));

            RemoteModelManager manager = RemoteModelManager.getInstance();
            DownloadConditions conditions = new DownloadConditions.Builder().build();
            manager.download(model, conditions)
                    .addOnSuccessListener(unused -> {
                        downloadingInProgress = false;
                        cachedState = PackState.READY;
                        postStatus(callback, PackState.READY, getStatusLabel(PackState.READY));
                    })
                    .addOnFailureListener(err -> {
                        downloadingInProgress = false;
                        cachedState = PackState.NOT_DOWNLOADED;
                        postStatus(callback, PackState.NOT_DOWNLOADED,
                                friendlyError("Download failed — check connection & tap to retry", err));
                    });
        } catch (Throwable t) {
            downloadingInProgress = false;
            cachedState = PackState.NOT_DOWNLOADED;
            postStatus(callback, PackState.NOT_DOWNLOADED,
                    friendlyError("Download unavailable", t));
        }
    }

    public static void deletePack(Context context, StatusCallback callback) {
        try {
            DigitalInkRecognitionModel model = getOrBuildModel();
            if (model == null) {
                postStatus(callback, PackState.NOT_DOWNLOADED, "Model not found");
                return;
            }
            RemoteModelManager.getInstance().deleteDownloadedModel(model)
                    .addOnSuccessListener(unused -> {
                        cachedState = PackState.NOT_DOWNLOADED;
                        postStatus(callback, PackState.NOT_DOWNLOADED, "Handwriting pack removed");
                    })
                    .addOnFailureListener(err ->
                            postStatus(callback, cachedState, friendlyError("Could not delete pack", err)));
        } catch (Throwable t) {
            postStatus(callback, cachedState, friendlyError("Delete failed", t));
        }
    }

    public static void recognize(Context context, Ink ink, boolean offlineMode, Callback callback) {
        recognizeWithContext(context, ink, 0f, 0f, "", offlineMode, callback);
    }

    public static void recognizeWithContext(Context context, Ink ink,
                                            float writingWidth, float writingHeight,
                                            String preContext,
                                            boolean offlineMode, Callback callback) {
        try {
            if (ink == null || ink.getStrokes() == null || ink.getStrokes().isEmpty()) {
                postError(callback, "Write something with a pen first");
                return;
            }
            final DigitalInkRecognitionModel model = getOrBuildModel();
            if (model == null) {
                postError(callback, "en-US handwriting model unavailable");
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
                            postError(callback,
                                    "Handwriting pack not downloaded — turn off Offline Mode to download (~20 MB)");
                        } else if (downloadingInProgress) {
                            postDownloading(callback, "Downloading English handwriting pack (~20 MB)...");
                        } else {
                            downloadingInProgress = true;
                            cachedState = PackState.DOWNLOADING;
                            postDownloading(callback, "Downloading English handwriting pack (~20 MB)...");
                            try {
                                modelManager.download(model, new DownloadConditions.Builder().build())
                                        .addOnSuccessListener(unused -> {
                                            downloadingInProgress = false;
                                            cachedState = PackState.READY;
                                            runSingleRecognition(model, ink, writingWidth, writingHeight, preContext, callback);
                                        })
                                        .addOnFailureListener(err -> {
                                            downloadingInProgress = false;
                                            cachedState = PackState.NOT_DOWNLOADED;
                                            postError(callback, friendlyError("Download failed", err));
                                        });
                            } catch (Throwable t) {
                                downloadingInProgress = false;
                                cachedState = PackState.NOT_DOWNLOADED;
                                postError(callback, friendlyError("Download failed", t));
                            }
                        }
                    })
                    .addOnFailureListener(err ->
                            postError(callback, friendlyError("Could not check handwriting pack", err)));
        } catch (Throwable t) {
            postError(callback, friendlyError("Handwriting engine unavailable", t));
        }
    }

    public static void recognizeLines(Context context, List<LineChunk> chunks,
                                      String initialPreContext,
                                      boolean offlineMode, Callback callback) {
        try {
            if (chunks == null || chunks.isEmpty()) {
                postError(callback, "Write something with a pen first");
                return;
            }
            if (chunks.size() == 1) {
                LineChunk c = chunks.get(0);
                recognizeWithContext(context, c.ink, c.width, c.height, initialPreContext, offlineMode, callback);
                return;
            }

            final DigitalInkRecognitionModel model = getOrBuildModel();
            if (model == null) {
                postError(callback, "en-US handwriting model unavailable");
                return;
            }

            final RemoteModelManager modelManager = RemoteModelManager.getInstance();
            modelManager.isModelDownloaded(model)
                    .addOnSuccessListener(downloaded -> {
                        if (Boolean.TRUE.equals(downloaded)) {
                            cachedState = PackState.READY;
                            startLineQueue(model, chunks, initialPreContext, callback);
                        } else if (offlineMode) {
                            cachedState = PackState.NOT_DOWNLOADED;
                            postError(callback,
                                    "Handwriting pack not downloaded — turn off Offline Mode to download (~20 MB)");
                        } else if (downloadingInProgress) {
                            postDownloading(callback, "Downloading English handwriting pack (~20 MB)...");
                        } else {
                            downloadingInProgress = true;
                            cachedState = PackState.DOWNLOADING;
                            postDownloading(callback, "Downloading English handwriting pack (~20 MB)...");
                            try {
                                modelManager.download(model, new DownloadConditions.Builder().build())
                                        .addOnSuccessListener(unused -> {
                                            downloadingInProgress = false;
                                            cachedState = PackState.READY;
                                            startLineQueue(model, chunks, initialPreContext, callback);
                                        })
                                        .addOnFailureListener(err -> {
                                            downloadingInProgress = false;
                                            cachedState = PackState.NOT_DOWNLOADED;
                                            postError(callback, friendlyError("Download failed", err));
                                        });
                            } catch (Throwable t) {
                                downloadingInProgress = false;
                                cachedState = PackState.NOT_DOWNLOADED;
                                postError(callback, friendlyError("Download failed", t));
                            }
                        }
                    })
                    .addOnFailureListener(err ->
                            postError(callback, friendlyError("Could not check handwriting pack", err)));
        } catch (Throwable t) {
            postError(callback, friendlyError("Handwriting engine unavailable", t));
        }
    }

    private static void startLineQueue(DigitalInkRecognitionModel model, List<LineChunk> chunks,
                                       String initialPreContext, Callback callback) {
        DigitalInkRecognizer recognizer = getOrCreateRecognizer(model);
        if (recognizer == null) {
            postError(callback, "Could not initialize handwriting recognizer");
            return;
        }
        runLineQueue(recognizer, chunks, 0, new StringBuilder(),
                sanitizePreContext(initialPreContext), callback);
    }

    private static void runLineQueue(DigitalInkRecognizer recognizer, List<LineChunk> chunks,
                                     int index, StringBuilder out, String preContext, Callback callback) {
        if (index >= chunks.size()) {
            String finalStr = out.toString().trim();
            if (finalStr.isEmpty()) {
                postError(callback, "No text recognized");
            } else {
                postResult(callback, finalStr);
            }
            return;
        }
        try {
            LineChunk chunk = chunks.get(index);
            if (chunk == null || chunk.ink == null || chunk.ink.getStrokes().isEmpty()) {
                runLineQueue(recognizer, chunks, index + 1, out, preContext, callback);
                return;
            }
            RecognitionContext ctx = buildSafeContext(chunk.width, chunk.height, preContext);
            (ctx != null ? recognizer.recognize(chunk.ink, ctx) : recognizer.recognize(chunk.ink))
                    .addOnSuccessListener(result -> {
                        String nextPre = preContext;
                        if (result != null) {
                            List<RecognitionCandidate> candidates = result.getCandidates();
                            if (candidates != null && !candidates.isEmpty()) {
                                String text = candidates.get(0).getText();
                                if (text != null && !text.trim().isEmpty()) {
                                    String trimmed = text.trim();
                                    if (out.length() > 0) out.append('\n');
                                    out.append(trimmed);
                                    nextPre = sanitizePreContext(trimmed);
                                }
                            }
                        }
                        runLineQueue(recognizer, chunks, index + 1, out, nextPre, callback);
                    })
                    .addOnFailureListener(err ->
                            runLineQueue(recognizer, chunks, index + 1, out, preContext, callback));
        } catch (Throwable t) {
            runLineQueue(recognizer, chunks, index + 1, out, preContext, callback);
        }
    }

    private static void runSingleRecognition(DigitalInkRecognitionModel model, Ink ink,
                                             float writingWidth, float writingHeight,
                                             String preContext, Callback callback) {
        try {
            DigitalInkRecognizer recognizer = getOrCreateRecognizer(model);
            if (recognizer == null) {
                postError(callback, "Could not initialize handwriting recognizer");
                return;
            }
            RecognitionContext ctx = buildSafeContext(writingWidth, writingHeight, preContext);
            (ctx != null ? recognizer.recognize(ink, ctx) : recognizer.recognize(ink))
                    .addOnSuccessListener(result -> {
                        List<RecognitionCandidate> candidates =
                                result != null ? result.getCandidates() : null;
                        if (candidates == null || candidates.isEmpty()) {
                            postError(callback, "No text recognized");
                        } else {
                            String text = candidates.get(0).getText();
                            if (text == null || text.trim().isEmpty()) {
                                postError(callback, "No text recognized");
                            } else {
                                postResult(callback, text.trim());
                            }
                        }
                    })
                    .addOnFailureListener(err ->
                            postError(callback, friendlyError("Handwriting recognition failed", err)));
        } catch (Throwable t) {
            postError(callback, friendlyError("Handwriting recognition failed", t));
        }
    }

    private static String sanitizePreContext(String preContext) {
        if (preContext == null || preContext.isEmpty()) {
            return "";
        }
        return preContext.length() > MAX_PRE_CONTEXT_CHARS
                ? preContext.substring(preContext.length() - MAX_PRE_CONTEXT_CHARS)
                : preContext;
    }

    private static RecognitionContext buildSafeContext(float width, float height, String preContext) {
        if (!Float.isFinite(width) || !Float.isFinite(height) || width <= 1f || height <= 1f) {
            return null;
        }
        try {
            return RecognitionContext.builder()
                    .setPreContext(sanitizePreContext(preContext))
                    .setWritingArea(new WritingArea(Math.max(1f, width), Math.max(1f, height)))
                    .build();
        } catch (Throwable t) {
            return null;
        }
    }
}
