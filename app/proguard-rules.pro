# FloatSketch v4.0 Release ProGuard / R8 Rules

# Keep all Manifest-declared components
-keep public class com.floatsketch.app.MainActivity { *; }
-keep public class com.floatsketch.app.CapturePermissionActivity { *; }
-keep public class com.floatsketch.app.OverlayService { *; }
-keep public class com.floatsketch.app.ScreenCaptureService { *; }
-keep public class com.floatsketch.app.FloatSketchTileService { *; }
-keep public class androidx.core.content.FileProvider { *; }

# Keep public View constructors for framework stability
-keepclassmembers class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# Keep enums used by SharedPreferences persistence (name() / values())
-keepclassmembers enum com.floatsketch.app.BubblePrefs$Style { *; }
-keepclassmembers enum com.floatsketch.app.BubblePrefs$BoardMode { *; }
-keepclassmembers enum com.floatsketch.app.BubblePrefs$BoardPattern { *; }

# Strip android.util.Log calls in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static boolean isLoggable(java.lang.String, int);
}
