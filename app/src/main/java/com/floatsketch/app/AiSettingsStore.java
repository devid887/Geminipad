package com.floatsketch.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Encrypted local configuration for optional Bring-Your-Own-Key (BYOK) AI.
 * Strict Offline Mode (default ON) completely hides AI UI and blocks all network calls.
 */
public final class AiSettingsStore {

    public enum Provider {
        BYOK_PRIMARY("Google AI Studio"),
        OPENAI_COMPAT("OpenAI-Compatible");

        public final String label;

        Provider(String label) {
            this.label = label;
        }

        public static Provider fromName(String name) {
            if (name != null) {
                for (Provider p : values()) {
                    if (p.name().equalsIgnoreCase(name)) return p;
                }
            }
            return BYOK_PRIMARY;
        }
    }

    private static final String PREFS_NAME = "floatsketch_ai_store";
    private static final String KEY_PROVIDER = "provider";
    private static final String KEY_API_KEY_ENC = "apiKeyEnc";
    private static final String KEY_MODEL = "model";
    private static final String KEY_ENDPOINT = "endpoint";

    public static final String DEFAULT_PRIMARY_MODEL = "gemini-3.5-flash-lite";
    public static final String DEFAULT_OPENAI_ENDPOINT = "https://api.openai.com/v1/chat/completions";
    public static final String DEFAULT_OPENAI_MODEL = "gpt-4o-mini";

    private final SharedPreferences prefs;

    public AiSettingsStore(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public Provider getProvider() {
        return Provider.fromName(prefs.getString(KEY_PROVIDER, Provider.BYOK_PRIMARY.name()));
    }

    public void setProvider(Provider provider) {
        prefs.edit().putString(KEY_PROVIDER, (provider != null ? provider : Provider.BYOK_PRIMARY).name()).apply();
    }

    public String getModel() {
        String def = getProvider() == Provider.OPENAI_COMPAT ? DEFAULT_OPENAI_MODEL : DEFAULT_PRIMARY_MODEL;
        String saved = prefs.getString(KEY_MODEL, def);
        return (saved != null && !saved.trim().isEmpty()) ? saved.trim() : def;
    }

    public void setModel(String model) {
        prefs.edit().putString(KEY_MODEL, model != null ? model.trim() : "").apply();
    }

    public String getEndpoint() {
        String saved = prefs.getString(KEY_ENDPOINT, DEFAULT_OPENAI_ENDPOINT);
        return (saved != null && !saved.trim().isEmpty()) ? saved.trim() : DEFAULT_OPENAI_ENDPOINT;
    }

    public void setEndpoint(String endpoint) {
        prefs.edit().putString(KEY_ENDPOINT, endpoint != null ? endpoint.trim() : "").apply();
    }

    public void setApiKey(String rawKey) {
        if (rawKey == null || rawKey.trim().isEmpty()) {
            prefs.edit().remove(KEY_API_KEY_ENC).apply();
            return;
        }
        String enc = KeystoreVault.encrypt(rawKey.trim());
        prefs.edit().putString(KEY_API_KEY_ENC, enc).apply();
    }

    public String getDecryptedApiKey() {
        String enc = prefs.getString(KEY_API_KEY_ENC, "");
        return KeystoreVault.decrypt(enc);
    }

    public boolean hasApiKey() {
        return !getDecryptedApiKey().isEmpty();
    }

    public void clearApiKey() {
        prefs.edit().remove(KEY_API_KEY_ENC).apply();
    }

    public static boolean isAiAvailable(Context context) {
        BubblePrefs bp = new BubblePrefs(context);
        if (bp.isOfflineMode()) return false;
        return new AiSettingsStore(context).hasApiKey();
    }
}
