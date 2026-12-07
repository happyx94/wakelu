package android.content;

/* Wakelu 1.0 lane U (test-only): the slice of android.content.Context that widget/WidgetPrefs.kt calls
 * (createDeviceProtectedStorageContext + getSharedPreferences + MODE_PRIVATE). Test code subclasses it. */
public abstract class Context {
    public static final int MODE_PRIVATE = 0;
    public abstract Context createDeviceProtectedStorageContext();
    public abstract SharedPreferences getSharedPreferences(String name, int mode);
}
