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

import java.util.List;

/**
 * On-device ML Kit Digital Ink Recognition engine (en-US BCP-47).
 * Downloads the ~20MB language model once when online (respecting Offline Mode),
 * then executes recognition 100% offline.
 */
public final class HandwritingEngine {

    public interface Callback {
        void onDownloading(String statusMessage);
        void onResult(String recognizedText);
        void onError(String message);
    }

    private static final String LANGUAGE_TAG = "en-US";

    private HandwritingEngine() {
    }

    public static void recognize(Context context, Ink ink, boolean offlineMode, Callback callback) {
        if (ink == null || ink.getStrokes().isEmpty()) {
            callback.onError("Write something with a pen first");
            return;
        }

        final DigitalInkRecognitionModelIdentifier identifier;
        try {
            identifier = DigitalInkRecognitionModelIdentifier.fromLanguageTag(LANGUAGE_TAG);
        } catch (MlKitException e) {
            callback.onError("Language tag unavailable");
            return;
        }
        if (identifier == null) {
            callback.onError("en-US handwriting model unavailable");
            return;
        }

        final DigitalInkRecognitionModel model = DigitalInkRecognitionModel.builder(identifier).build();
        final RemoteModelManager modelManager = RemoteModelManager.getInstance();

        modelManager.isModelDownloaded(model)
                .addOnSuccessListener(downloaded -> {
                    if (Boolean.TRUE.equals(downloaded)) {
                        runRecognition(model, ink, callback);
                    } else if (offlineMode) {
                        callback.onError("Offline Mode is on — connect once to download en-US (~20MB)");
                    } else {
                        callback.onDownloading("Downloading en-US handwriting model (~20MB)…");
                        DownloadConditions conditions = new DownloadConditions.Builder().build();
                        modelManager.download(model, conditions)
                                .addOnSuccessListener(unused -> runRecognition(model, ink, callback))
                                .addOnFailureListener(err -> callback.onError(
                                        "Model download failed — check internet connection"
                                ));
                    }
                })
                .addOnFailureListener(err -> callback.onError("Could not check handwriting model status"));
    }

    private static void runRecognition(DigitalInkRecognitionModel model, Ink ink, Callback callback) {
        final DigitalInkRecognizer recognizer = DigitalInkRecognition.getClient(
                DigitalInkRecognizerOptions.builder(model).build()
        );
        recognizer.recognize(ink)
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
}
