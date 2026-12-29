package com.floatsketch.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Optional BYOK AI helper for FloatSketch v5.1.
 * Hard-blocks all outbound HTTP traffic whenever BubblePrefs.isOfflineMode() is true.
 */
public final class AiClient {

    public interface Callback {
        void onSuccess(String text);
        void onError(String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 35000;
    private static final int MAX_IMAGE_SIDE_PX = 1024;

    private AiClient() {
    }

    public static void runPrompt(Context context, String instruction, String pageText,
                                 Bitmap optionalDiagram, Callback callback) {
        Context appCtx = context.getApplicationContext();
        BubblePrefs prefs = new BubblePrefs(appCtx);

        // Strict offline hard-block
        if (prefs.isOfflineMode()) {
            MAIN.post(() -> callback.onError("Offline Mode is enabled. Disable it in Studio to use optional BYOK AI."));
            return;
        }

        AiSettingsStore store = new AiSettingsStore(appCtx);
        String apiKey = store.getDecryptedApiKey();
        if (apiKey.isEmpty()) {
            MAIN.post(() -> callback.onError("No API key saved. Configure BYOK AI in Studio first."));
            return;
        }

        final AiSettingsStore.Provider provider = store.getProvider();
        final String model = store.getModel();
        final String endpoint = store.getEndpoint();
        final String combinedPrompt = buildCombinedPrompt(instruction, pageText);
        final Bitmap diagramCopy = downscaleCopy(optionalDiagram);

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                String base64Jpeg = encodeJpegBase64(diagramCopy);
                String reply;
                if (provider == AiSettingsStore.Provider.OPENAI_COMPAT) {
                    reply = callOpenAiCompatible(endpoint, apiKey, model, combinedPrompt, base64Jpeg);
                } else {
                    reply = callGoogleAiStudio(apiKey, model, combinedPrompt, base64Jpeg);
                }
                if (reply == null || reply.trim().isEmpty()) {
                    MAIN.post(() -> callback.onError("Empty response received from endpoint."));
                } else {
                    final String clean = reply.trim();
                    MAIN.post(() -> callback.onSuccess(clean));
                }
            } catch (Throwable t) {
                String msg = t.getMessage() != null ? t.getMessage() : "Request failed";
                MAIN.post(() -> callback.onError(msg));
            } finally {
                if (diagramCopy != null && !diagramCopy.isRecycled()) {
                    diagramCopy.recycle();
                }
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private static String callGoogleAiStudio(String apiKey, String model, String prompt, String base64Jpeg)
            throws Exception {
        String safeModel = URLEncoder.encode(model, "UTF-8");
        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + safeModel + ":generateContent");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-goog-api-key", apiKey);

            JSONArray parts = new JSONArray();
            parts.put(new JSONObject().put("text", prompt));
            if (base64Jpeg != null) {
                JSONObject inline = new JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", base64Jpeg);
                parts.put(new JSONObject().put("inlineData", inline));
            }
            JSONObject body = new JSONObject()
                    .put("contents", new JSONArray().put(new JSONObject().put("parts", parts)));

            writeBody(conn, body.toString());
            int code = conn.getResponseCode();
            String responseStr = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code + ": " + trimError(responseStr));
            }

            JSONObject json = new JSONObject(responseStr);
            JSONArray candidates = json.optJSONArray("candidates");
            if (candidates != null && candidates.length() > 0) {
                JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
                if (content != null) {
                    JSONArray resParts = content.optJSONArray("parts");
                    if (resParts != null && resParts.length() > 0) {
                        return resParts.getJSONObject(0).optString("text", "");
                    }
                }
            }
            return "";
        } finally {
            conn.disconnect();
        }
    }

    private static String callOpenAiCompatible(String endpoint, String apiKey, String model,
                                               String prompt, String base64Jpeg) throws Exception {
        URL url = new URL(endpoint);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);

            JSONObject userMsg = new JSONObject().put("role", "user");
            if (base64Jpeg != null) {
                JSONArray contentArr = new JSONArray();
                contentArr.put(new JSONObject().put("type", "text").put("text", prompt));
                contentArr.put(new JSONObject()
                        .put("type", "image_url")
                        .put("image_url", new JSONObject().put("url", "data:image/jpeg;base64," + base64Jpeg)));
                userMsg.put("content", contentArr);
            } else {
                userMsg.put("content", prompt);
            }

            JSONObject body = new JSONObject()
                    .put("model", model)
                    .put("messages", new JSONArray().put(userMsg));

            writeBody(conn, body.toString());
            int code = conn.getResponseCode();
            String responseStr = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code + ": " + trimError(responseStr));
            }

            JSONObject json = new JSONObject(responseStr);
            JSONArray choices = json.optJSONArray("choices");
            if (choices != null && choices.length() > 0) {
                JSONObject message = choices.getJSONObject(0).optJSONObject("message");
                if (message != null) {
                    return message.optString("content", "");
                }
            }
            return "";
        } finally {
            conn.disconnect();
        }
    }

    private static String buildCombinedPrompt(String instruction, String pageText) {
        StringBuilder sb = new StringBuilder();
        sb.append(instruction != null ? instruction.trim() : "Summarize this page clearly.");
        if (pageText != null && !pageText.trim().isEmpty()) {
            sb.append("\n\nPage Notes:\n").append(pageText.trim());
        }
        return sb.toString();
    }

    private static Bitmap downscaleCopy(Bitmap src) {
        if (src == null || src.isRecycled()) return null;
        int w = src.getWidth();
        int h = src.getHeight();
        int max = Math.max(w, h);
        if (max <= MAX_IMAGE_SIDE_PX) {
            return src.copy(Bitmap.Config.ARGB_8888, false);
        }
        float scale = MAX_IMAGE_SIDE_PX / (float) max;
        return Bitmap.createScaledBitmap(src,
                Math.max(1, Math.round(w * scale)),
                Math.max(1, Math.round(h * scale)),
                true);
    }

    private static String encodeJpegBase64(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return null;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos);
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
    }

    private static void writeBody(HttpURLConnection conn, String payload) throws Exception {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(bytes.length);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
            os.flush();
        }
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    private static String trimError(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        return t.length() > 160 ? t.substring(0, 160) + "…" : t;
    }
}
