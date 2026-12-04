package dev.pixelos.controls;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;

/** Keeps standalone preferences and reload requests in the independent app's storage. */
public final class StandaloneLauncherOptions extends LauncherOptions {
    public static final Uri RELOAD_URI = URI.buildUpon().appendPath("reload").build();
    private static final String ENABLED = "taskbar_enabled";
    private static final String REQUEST = "reload_generation";
    private static final String ACKNOWLEDGED = "reload_acknowledged";

    private static SharedPreferences settings(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences("launcher_tools", Context.MODE_PRIVATE);
    }

    public static boolean taskbarEnabled(Context context) {
        return settings(context).getBoolean(ENABLED, true);
    }

    public static void setTaskbarEnabled(Context context, boolean enabled) {
        settings(context).edit().putBoolean(ENABLED, enabled).apply();
    }

    public static synchronized long requestReload(Context context) {
        var prefs = settings(context);
        long generation = prefs.getLong(REQUEST, 0) + 1;
        if (!prefs.edit().putLong(REQUEST, generation).commit()) {
            throw new IllegalStateException("Could not save the reload request");
        }
        context.getContentResolver().notifyChange(RELOAD_URI, null);
        return generation;
    }

    public static boolean acknowledged(Context context, long generation) {
        return settings(context).getLong(ACKNOWLEDGED, 0) == generation;
    }

    public static boolean taskbarEnabledForLauncher(Context context) {
        Bundle options = context.getContentResolver().call(URI, "read", null, null);
        return options != null && options.getBoolean(ENABLED);
    }

    public static long reloadGenerationForLauncher(Context context) {
        Bundle result = context.getContentResolver().call(URI, "reload_state", null, null);
        return result == null ? 0 : result.getLong(REQUEST);
    }

    public static boolean acknowledgeFromLauncher(Context context, long generation) {
        Bundle request = new Bundle();
        request.putLong(REQUEST, generation);
        Bundle result = context.getContentResolver().call(URI, "acknowledge_reload", null, request);
        return result != null && result.getBoolean(ACKNOWLEDGED);
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        enforceLauncher();
        var prefs = settings(getContext());
        if ("read".equals(method)) {
            Bundle answer = super.call(method, arg, extras);
            answer.putBoolean(ENABLED, prefs.getBoolean(ENABLED, true));
            return answer;
        }
        Bundle answer = new Bundle();
        synchronized (StandaloneLauncherOptions.class) {
            if ("reload_state".equals(method)) {
                answer.putLong(REQUEST, prefs.getLong(REQUEST, 0));
            } else if ("acknowledge_reload".equals(method)) {
                long generation = extras == null ? 0 : extras.getLong(REQUEST);
                boolean current = generation > 0 && generation == prefs.getLong(REQUEST, 0)
                        && generation > prefs.getLong(ACKNOWLEDGED, 0);
                answer.putBoolean(ACKNOWLEDGED,
                        current && prefs.edit().putLong(ACKNOWLEDGED, generation).commit());
            } else {
                throw new UnsupportedOperationException(method);
            }
        }
        return answer;
    }
}
