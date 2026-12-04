package dev.pixelos.controls;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/** Read-only launcher preferences, available even if HOME starts before first unlock. */
public class LauncherOptions extends ContentProvider {
    public static final String PIXEL_LAUNCHER = "com.google.android.apps.nexuslauncher";
    public static final int SUPPORTED_LAUNCHER_VERSION = 907;
    public static final int SUPPORTED_ANDROID_API = 37;
    public static final Uri URI = Uri.parse("content://" + BuildConfig.APPLICATION_ID + ".docksearch");
    private static final String MODE = "mode";
    public enum Mode { DEFAULT, ABOVE, HIDDEN }

    private static final String OVERVIEW_ACTIONS = "smooth_overview_actions_fade";

    private static final String TASKBAR_ICON_SCALE = "taskbar_icon_scale";
    private static final String TASKBAR_SCALE = "taskbar_scale";
    private static final String TASKBAR_PINNED_LIMIT = "taskbar_pinned_limit";
    private static final String TASKBAR_DRAWER_MOTION = "taskbar_drawer_motion";
    private static final String TASKBAR_DRAWER_SWIPE = "taskbar_drawer_swipe";
    private static final String TASKBAR_BACKGROUND = "taskbar_background";
    private static final String TASKBAR_NATIVE_PREVIEW = "taskbar_native_preview";
    private static final String TASKBAR_HIDE_OVERVIEW_BUTTONS = "taskbar_hide_overview_buttons";
    private static final String TASKBAR_ALL_APPS_RIGHT = "taskbar_all_apps_right";
    private static final String TASKBAR_HIDE_NAV_HANDLE = "taskbar_hide_nav_handle";
    private static final String TASKBAR_REMOVE_NAV_INSET = "taskbar_remove_nav_inset";

    public static final int MIN_TASKBAR_ICON_SCALE = 80;
    public static final int MAX_TASKBAR_ICON_SCALE = 115;
    public static final int MIN_TASKBAR_SCALE = 65;
    public static final int MAX_TASKBAR_SCALE = 115;
    public static final int MAX_TASKBAR_PINNED_LIMIT = 5;

    public record Taskbar(int iconScale, int scale, int pinnedLimit, boolean drawerMotion, boolean drawerSwipe,
            boolean background, boolean nativePreview, boolean hideOverviewButtons, boolean allAppsRight,
            boolean hideNavHandle, boolean removeNavInset) {
        public Taskbar {
            iconScale = Math.max(MIN_TASKBAR_ICON_SCALE, Math.min(iconScale, MAX_TASKBAR_ICON_SCALE));
            scale = Math.max(MIN_TASKBAR_SCALE, Math.min(scale, MAX_TASKBAR_SCALE));
            pinnedLimit = Math.max(0, Math.min(pinnedLimit, MAX_TASKBAR_PINNED_LIMIT));
        }

        private Bundle toBundle() {
            Bundle result = new Bundle();
            result.putInt(TASKBAR_ICON_SCALE, iconScale);
            result.putInt(TASKBAR_SCALE, scale);
            result.putInt(TASKBAR_PINNED_LIMIT, pinnedLimit);
            result.putBoolean(TASKBAR_DRAWER_MOTION, drawerMotion);
            result.putBoolean(TASKBAR_DRAWER_SWIPE, drawerSwipe);
            result.putBoolean(TASKBAR_BACKGROUND, background);
            result.putBoolean(TASKBAR_NATIVE_PREVIEW, nativePreview);
            result.putBoolean(TASKBAR_HIDE_OVERVIEW_BUTTONS, hideOverviewButtons);
            result.putBoolean(TASKBAR_ALL_APPS_RIGHT, allAppsRight);
            result.putBoolean(TASKBAR_HIDE_NAV_HANDLE, hideNavHandle);
            result.putBoolean(TASKBAR_REMOVE_NAV_INSET, removeNavInset);
            return result;
        }
    }

    private static final Taskbar DEFAULT_TASKBAR = new Taskbar(100, 80, 0, true, true, true,
            false, false, false, false, false);

    private static SharedPreferences taskbarPreferences(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences("taskbar", Context.MODE_PRIVATE);
    }

    public static Taskbar taskbar(Context context) {
        SharedPreferences prefs = taskbarPreferences(context);
        int iconScale = prefs.getInt(TASKBAR_ICON_SCALE, DEFAULT_TASKBAR.iconScale());
        boolean background = prefs.getBoolean(TASKBAR_BACKGROUND, DEFAULT_TASKBAR.background());
        // The old white style applied a fixed 82% factor to the shared size setting.
        int previousScale = 5 * Math.round(iconScale * 0.82f / 5);
        return new Taskbar(
                iconScale, prefs.getInt(TASKBAR_SCALE, previousScale),
                prefs.getInt(TASKBAR_PINNED_LIMIT, DEFAULT_TASKBAR.pinnedLimit()),
                prefs.getBoolean(TASKBAR_DRAWER_MOTION, DEFAULT_TASKBAR.drawerMotion()),
                prefs.getBoolean(TASKBAR_DRAWER_SWIPE, DEFAULT_TASKBAR.drawerSwipe()),
                background,
                prefs.getBoolean(TASKBAR_NATIVE_PREVIEW, DEFAULT_TASKBAR.nativePreview()),
                prefs.getBoolean(TASKBAR_HIDE_OVERVIEW_BUTTONS, DEFAULT_TASKBAR.hideOverviewButtons()),
                prefs.getBoolean(TASKBAR_ALL_APPS_RIGHT, DEFAULT_TASKBAR.allAppsRight()),
                prefs.getBoolean(TASKBAR_HIDE_NAV_HANDLE, DEFAULT_TASKBAR.hideNavHandle()),
                prefs.getBoolean(TASKBAR_REMOVE_NAV_INSET, DEFAULT_TASKBAR.removeNavInset()));
    }

    public static void saveTaskbar(Context context, Taskbar settings) {
        taskbarPreferences(context).edit()
                .putInt(TASKBAR_ICON_SCALE, settings.iconScale())
                .putInt(TASKBAR_SCALE, settings.scale())
                .putInt(TASKBAR_PINNED_LIMIT, settings.pinnedLimit())
                .putBoolean(TASKBAR_DRAWER_MOTION, settings.drawerMotion())
                .putBoolean(TASKBAR_DRAWER_SWIPE, settings.drawerSwipe())
                .putBoolean(TASKBAR_BACKGROUND, settings.background())
                .putBoolean(TASKBAR_NATIVE_PREVIEW, settings.nativePreview())
                .putBoolean(TASKBAR_HIDE_OVERVIEW_BUTTONS, settings.hideOverviewButtons())
                .putBoolean(TASKBAR_ALL_APPS_RIGHT, settings.allAppsRight())
                .putBoolean(TASKBAR_HIDE_NAV_HANDLE, settings.hideNavHandle())
                .putBoolean(TASKBAR_REMOVE_NAV_INSET, settings.removeNavInset())
                .apply();
    }

    public static Taskbar taskbarForLauncher(Context context) {
        try {
            Bundle answer = context.getContentResolver().call(URI, "read", null, null);
            if (answer != null) {
                boolean background = answer.getBoolean(TASKBAR_BACKGROUND, DEFAULT_TASKBAR.background());
                return new Taskbar(answer.getInt(TASKBAR_ICON_SCALE, DEFAULT_TASKBAR.iconScale()),
                        answer.getInt(TASKBAR_SCALE, DEFAULT_TASKBAR.scale()),
                        answer.getInt(TASKBAR_PINNED_LIMIT, DEFAULT_TASKBAR.pinnedLimit()),
                        answer.getBoolean(TASKBAR_DRAWER_MOTION, DEFAULT_TASKBAR.drawerMotion()),
                        answer.getBoolean(TASKBAR_DRAWER_SWIPE, DEFAULT_TASKBAR.drawerSwipe()),
                        background,
                        answer.getBoolean(TASKBAR_NATIVE_PREVIEW, DEFAULT_TASKBAR.nativePreview()),
                        answer.getBoolean(TASKBAR_HIDE_OVERVIEW_BUTTONS, DEFAULT_TASKBAR.hideOverviewButtons()),
                        answer.getBoolean(TASKBAR_ALL_APPS_RIGHT, DEFAULT_TASKBAR.allAppsRight()),
                        answer.getBoolean(TASKBAR_HIDE_NAV_HANDLE, DEFAULT_TASKBAR.hideNavHandle()),
                        answer.getBoolean(TASKBAR_REMOVE_NAV_INSET, DEFAULT_TASKBAR.removeNavInset()));
            }
        } catch (RuntimeException unavailable) {
            return DEFAULT_TASKBAR;
        }
        return DEFAULT_TASKBAR;
    }

    public static boolean smoothOverviewActions(Context context) {
        return taskbarPreferences(context).getBoolean(OVERVIEW_ACTIONS, true);
    }

    public static void saveSmoothOverviewActions(Context context, boolean enabled) {
        taskbarPreferences(context).edit().putBoolean(OVERVIEW_ACTIONS, enabled).apply();
    }

    public static boolean smoothOverviewActionsForLauncher(Context context) {
        Bundle result = context.getContentResolver().call(URI, "read", null, null);
        return result != null && result.getBoolean(OVERVIEW_ACTIONS, false);
    }

    private static Mode decode(String value) {
        if (Mode.ABOVE.name().equals(value)) return Mode.ABOVE;
        if (Mode.HIDDEN.name().equals(value)) return Mode.HIDDEN;
        return Mode.DEFAULT;
    }

    public static Mode read(Context context) {
        return decode(context.createDeviceProtectedStorageContext()
                .getSharedPreferences("dock_search", Context.MODE_PRIVATE).getString(MODE, null));
    }

    public static void save(Context context, Mode mode) {
        context.createDeviceProtectedStorageContext().getSharedPreferences("dock_search", Context.MODE_PRIVATE)
                .edit().putString(MODE, mode.name()).apply();
    }

    public static Mode forLauncher(Context context) {
        Bundle answer = context.getContentResolver().call(URI, "read", null, null);
        return answer == null ? Mode.DEFAULT : decode(answer.getString(MODE));
    }

    protected final void enforceLauncher() {
        if (!PIXEL_LAUNCHER.equals(getCallingPackage())) throw new SecurityException();
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        enforceLauncher();
        if (!"read".equals(method)) throw new UnsupportedOperationException(method);
        Bundle answer = taskbar(getContext()).toBundle();
        answer.putString(MODE, read(getContext()).name());
        answer.putBoolean(OVERVIEW_ACTIONS, smoothOverviewActions(getContext()));
        return answer;
    }
    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { throw new UnsupportedOperationException(); }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
}
