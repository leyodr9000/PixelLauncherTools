package dev.pixelmotion.a11.motion;

import android.app.Application;
import android.database.ContentObserver;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import dev.pixelos.controls.LauncherOptions;
import dev.pixelos.controls.StandaloneLauncherOptions;
import io.github.libxposed.api.XposedModule;

public final class LauncherToolsModule extends XposedModule {
    private static final String TAG = "PixelLauncherTools";
    private boolean launcherProcess;
    private boolean initialized;

    @Override public void onModuleLoaded(ModuleLoadedParam param) {
        launcherProcess = !param.isSystemServer()
                && LauncherOptions.PIXEL_LAUNCHER.equals(param.getProcessName());
    }

    @Override public void onPackageReady(PackageReadyParam param) {
        if (Build.VERSION.SDK_INT != LauncherOptions.SUPPORTED_ANDROID_API || !launcherProcess
                || !param.isFirstPackage() || !LauncherOptions.PIXEL_LAUNCHER.equals(param.getPackageName())) return;
        try {
            LauncherHooks.initialize(this);
            ClassLoader loader = param.getClassLoader();
            var application = Motion.load("com.android.launcher3.LauncherApplication", loader);
            LauncherHooks.hook(Motion.method(application, "onCreate"), new LauncherHooks.Callback() {
                @Override protected void before(Call call) {
                    initialize((Application) call.thisObject, loader);
                }
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            log(Log.WARN, TAG, "Launcher startup unavailable", error);
        }
    }

    private void initialize(Application app, ClassLoader loader) {
        if (initialized) return;
        initialized = true;
        try {
            long version = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).getLongVersionCode();
            if (version != LauncherOptions.SUPPORTED_LAUNCHER_VERSION) {
                log(Log.WARN, TAG, "Unsupported Pixel Launcher version " + version);
                return;
            }
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException error) {
            log(Log.WARN, TAG, "Could not verify Pixel Launcher version", error);
            return;
        }
        try {
            observeReload(app);
        } catch (RuntimeException error) {
            log(Log.WARN, TAG, "Launcher reload observer unavailable", error);
        }
        try {
            DockSearch.install(this, loader, app);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            log(Log.WARN, TAG, "Dock search unavailable", error);
        }
        try {
            if (StandaloneLauncherOptions.taskbarEnabledForLauncher(app)) {
                var options = LauncherOptions.taskbarForLauncher(app);
                RecentsDock.install(this, loader, options);
                if (!options.hideOverviewButtons() && LauncherOptions.smoothOverviewActionsForLauncher(app)) {
                    PhoneOverviewActions.install(this, loader);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            log(Log.WARN, TAG, "Overview taskbar unavailable", error);
        }
    }

    private void observeReload(Application app) {
        long startupGeneration = StandaloneLauncherOptions.reloadGenerationForLauncher(app);
        Handler main = new Handler(Looper.getMainLooper());
        ContentObserver listener = new ContentObserver(main) {
            @Override public void onChange(boolean selfChange) {
                try {
                    long generation = StandaloneLauncherOptions.reloadGenerationForLauncher(app);
                    if (generation > startupGeneration
                            && StandaloneLauncherOptions.acknowledgeFromLauncher(app, generation)) {
                        Process.killProcess(Process.myPid());
                    }
                } catch (RuntimeException error) {
                    log(Log.WARN, TAG, "Launcher reload request unavailable", error);
                }
            }
        };
        app.getContentResolver().registerContentObserver(StandaloneLauncherOptions.RELOAD_URI, false, listener);
        // Read once more after registering to cover a request sent while the process starts.
        main.post(() -> listener.onChange(false));
    }
}
