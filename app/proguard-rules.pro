# FloatSketch v5.0 Release ProGuard / R8 Rules

# Keep all Manifest-declared components
-keep public class com.floatsketch.app.MainActivity { *; }
-keep public class com.floatsketch.app.NoteStudioActivity { *; }
-keep public class com.floatsketch.app.PdfAnnotatorActivity { *; }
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

# Keep enums persisted via SharedPreferences / JSON
-keepclassmembers enum com.floatsketch.app.BubblePrefs$Style { *; }
-keepclassmembers enum com.floatsketch.app.BubblePrefs$AppTheme { *; }
-keepclassmembers enum com.floatsketch.app.BubblePrefs$BoardMode { *; }
-keepclassmembers enum com.floatsketch.app.BubblePrefs$BoardPattern { *; }
-keepclassmembers enum com.floatsketch.app.BubblePrefs$PageGuideMode { *; }
-keepclassmembers enum com.floatsketch.app.BubblePrefs$DockEdge { *; }
-keepclassmembers enum com.floatsketch.app.BubblePrefs$LibraryViewMode { *; }
-keepclassmembers enum com.floatsketch.app.BubblePrefs$LibrarySortMode { *; }
-keepclassmembers enum com.floatsketch.app.SmartDarkFilter$Mode { *; }
-keepclassmembers enum com.floatsketch.app.AiSettingsStore$Provider { *; }
-keepclassmembers enum com.floatsketch.app.FontRegistry$FontStyle { *; }
-keepclassmembers enum com.floatsketch.app.SketchView$Tool { *; }
-keepclassmembers enum com.floatsketch.app.SketchView$PenEngine { *; }
-keepclassmembers enum com.floatsketch.app.SketchView$LineStyle { *; }
-keepclassmembers enum com.floatsketch.app.SketchView$HighlighterEngine { *; }
-keepclassmembers enum com.floatsketch.app.SketchView$EraserMode { *; }

# Keep ML Kit Digital Ink Recognition & GMS Tasks runtime classes
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.tasks.** { *; }
-keep class com.google.android.gms.common.** { *; }
-keep class com.google.firebase.components.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn javax.annotation.**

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
