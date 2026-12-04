package dev.pixelmotion.a11.motion;

import android.graphics.Rect;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import dev.pixelos.controls.LauncherOptions;
import io.github.libxposed.api.XposedInterface;

import java.lang.ref.WeakReference;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

/** Enables the launcher's own phone taskbar and adds a swipe shortcut to its drawer. */
final class RecentsDock {
    private static final String TAG = "PixelOSRecentsDock";

    static void install(XposedInterface framework, ClassLoader loader, LauncherOptions.Taskbar settings)
            throws ReflectiveOperationException {
        Class<?> builder = Motion.load("com.android.launcher3.DeviceProfile$Builder", loader);
        Class<?> configuration = Motion.load("com.android.launcher3.deviceprofile.TaskbarConfiguration", loader);
        Field bounds = Motion.field(builder, "mWindowBounds");
        Field external = Motion.field(builder, "mIsExternalDisplay");
        Field gestureMode = Motion.field(builder, "mIsGestureMode");
        Field windowManager = Motion.field(builder, "mWMProxy");
        Method drawnInLauncher = windowManager.getType().getMethod("isTaskbarDrawnInProcess");
        Method landscape = bounds.getType().getMethod("isLandscape");
        Method buildProfile = Motion.method(builder, "build");
        ThreadLocal<Object> buildingProfile = new ThreadLocal<>();

        var phoneLayout = new PhoneTaskbarLayout(loader, settings);
        try {
            PhoneTaskbarStyle.installBackground(framework, loader, phoneLayout, settings.background());
            framework.log(Log.INFO, TAG, "Native phone taskbar background enabled=" + settings.background());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            framework.log(Log.WARN, TAG, "Taskbar background visibility unavailable", e);
        }
        PhoneTaskbarStyle.NativeScale nativeScale = null;
        try {
            // The unbacked style gets its requested icon size from the layout.
            // Fit that completed row only when it would extend off screen.
            int scale = settings.background() ? settings.scale() : 100;
            var scaling = new PhoneTaskbarStyle.NativeScale(loader, phoneLayout, scale);
            scaling.install(loader, settings.background());
            nativeScale = scaling;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            framework.log(Log.WARN, TAG, "Taskbar row scaling unavailable", e);
        }
        phoneLayout.install(framework, nativeScale != null);
        if (settings.hideNavHandle() || settings.removeNavInset()) {
            try {
                PhoneTaskbarStyle.installHideNavigationHandle(loader, phoneLayout);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                framework.log(Log.WARN, TAG, "Taskbar navigation handle visibility unavailable", e);
            }
        }
        if (settings.removeNavInset()) {
            try {
                PhoneTaskbarStyle.removeNavigationInset(loader, phoneLayout, framework);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                framework.log(Log.WARN, TAG, "Taskbar navigation inset unavailable", e);
            }
        }
        try {
            PhoneTaskbarAllAppsPosition.install(loader, phoneLayout, settings.allAppsRight());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            framework.log(Log.WARN, TAG, "All Apps button position unavailable", e);
        }
        if (settings.hideOverviewButtons()) {
            try {
                PhoneOverviewLayout.install(framework, loader);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                framework.log(Log.WARN, TAG, "Overview card layout unavailable", e);
            }
        }
        try {
            PhoneTaskbarDrawer.install(framework, loader, phoneLayout, nativeScale, settings.drawerMotion());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            framework.log(Log.WARN, TAG, "Phone taskbar drawer enhancement unavailable", e);
        }
        try {
            new PhoneTaskbarLaunch(loader, phoneLayout).install(framework);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            framework.log(Log.WARN, TAG, "Taskbar launch transition unavailable", e);
        }
        try {
            PhoneTaskbarPreview.configureGesture(framework, loader, phoneLayout, settings.nativePreview());
            if (settings.nativePreview()) {
                PhoneTaskbarPreview.enableNativeShortSwipe(framework, loader, phoneLayout);
                PhoneTaskbarPreview.installTapToDismiss(loader, phoneLayout, nativeScale);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            framework.log(Log.WARN, TAG, "Phone taskbar preview configuration unavailable", e);
        }
        try {
            PhoneTaskbarStashRecovery.install(framework, loader, phoneLayout);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            framework.log(Log.WARN, TAG, "Phone taskbar stash recovery unavailable", e);
        }
        try {
            new PhoneTaskbarMotion(loader, phoneLayout).install(framework, nativeScale);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            framework.log(Log.WARN, TAG, "Phone taskbar motion unavailable", e);
        }
        if (settings.drawerSwipe()) {
            try {
                DrawerSwipe swipe = new DrawerSwipe(loader, phoneLayout, nativeScale);
                LauncherHooks.hook(swipe.dispatch, swipe);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                framework.log(Log.WARN, TAG, "Phone taskbar drawer swipe unavailable", e);
            }
        }

        LauncherHooks.hook(configuration.getDeclaredConstructor(boolean.class), new LauncherHooks.Callback() {
            @Override protected void before(Call call) throws Throwable {
                Object profile = buildingProfile.get();
                if (Boolean.TRUE.equals(call.args[0]) || profile == null || external.getBoolean(profile)
                        || !Boolean.TRUE.equals(gestureMode.get(profile))) return;
                Object windowBounds = bounds.get(profile);
                if (windowBounds != null && Boolean.FALSE.equals(landscape.invoke(windowBounds))
                        && Boolean.TRUE.equals(drawnInLauncher.invoke(windowManager.get(profile)))) {
                    call.args[0] = true;
                }
            }
        });
        LauncherHooks.hook(buildProfile, new LauncherHooks.Callback() {
            @Override protected void before(Call call) {
                call.setObjectExtra("previousBuilder", buildingProfile.get());
                buildingProfile.set(call.thisObject);
            }

            @Override protected void after(Call call) {
                Object previous = call.getObjectExtra("previousBuilder");
                if (previous == null) buildingProfile.remove();
                else buildingProfile.set(previous);
            }
        });
        framework.log(Log.INFO, TAG, "Native overview taskbar enabled");
    }

    static final class PhoneTaskbarLayout {
        private final Field profile, primary, navigationMode, properties, phone, landscape, width;
        private final Field viewContext, evaluatorContext, evaluator, touchSize, margin, testLimit;
        private final Method iconSize, iconTouchSize, hotseatCount, capacity, bindPinnedApps, isTransient;
        private final Object gestureMode, compactIconSize;
        private final int pinnedLimit;

        PhoneTaskbarLayout(ClassLoader loader, LauncherOptions.Taskbar settings)
                throws ReflectiveOperationException {
            var context = Motion.load("com.android.launcher3.taskbar.TaskbarActivityContext", loader);
            var specs = Motion.load("com.android.launcher3.taskbar.customization.TaskbarSpecsEvaluator", loader);
            var view = Motion.load("com.android.launcher3.taskbar.TaskbarView", loader);
            primary = Motion.field(context.getSuperclass(), "mIsPrimaryDisplay");
            navigationMode = Motion.field(context, "mNavMode");
            gestureMode = Motion.field(navigationMode.getType(), "NO_BUTTON").get(null);
            profile = Motion.field(context, "mDeviceProfile");
            isTransient = Motion.method(context, "isTransientTaskbar$1");
            properties = Motion.field(profile.getType(), "mDeviceProperties");
            phone = Motion.field(properties.getType(), "isPhone");
            landscape = Motion.field(properties.getType(), "isLandscape");
            width = Motion.field(properties.getType(), "widthPx");
            evaluator = Motion.field(context, "mTaskbarSpecsEvaluator");
            evaluatorContext = Motion.field(specs, "taskbarActivityContext");
            iconSize = specs.getDeclaredMethod("getTaskbarIconSize");
            iconTouchSize = specs.getDeclaredMethod("getTaskbarIconTouchSize");
            hotseatCount = specs.getMethod("getNumShownHotseatIcons");
            var sizes = Motion.load("com.android.launcher3.taskbar.customization.TaskbarIconSpecs", loader);
            Object baselineSize = Motion.field(sizes, "defaultPersistentIconSize").get(null);
            Class<?> sizeType = iconSize.getReturnType();
            int baseline = Motion.field(sizeType, "size").getInt(baselineSize);
            var sizeConstructor = sizeType.getDeclaredConstructor(int.class);
            sizeConstructor.setAccessible(true);
            compactIconSize = settings.background() ? null
                    : sizeConstructor.newInstance(Math.round(baseline * settings.iconScale() / 100f));
            pinnedLimit = settings.pinnedLimit();
            viewContext = Motion.field(view, "mActivityContext");
            touchSize = Motion.field(view, "mIconTouchSize");
            margin = Motion.field(view, "mItemMarginLeftRight");
            testLimit = Motion.field(view, "mMaxNumIconsLimitForTest");
            capacity = view.getDeclaredMethod("calculateMaxNumIcons");
            Class<?> item = Motion.load("com.android.launcher3.model.data.ItemInfo", loader);
            bindPinnedApps = pinnedLimit == 0 ? null
                    : view.getDeclaredMethod("updateHotseatItems", boolean.class, Array.newInstance(item, 0).getClass());
        }

        void install(XposedInterface framework, boolean fitOnDraw) {
            if (compactIconSize != null) {
                LauncherHooks.hook(iconSize, new LauncherHooks.Callback() {
                    @Override protected void before(Call call) throws Throwable {
                        if (phoneProperties(evaluatorContext.get(call.thisObject)) != null) {
                            call.setResult(compactIconSize);
                        }
                    }
                });
                framework.deoptimize(iconTouchSize);
            }
            LauncherHooks.hook(capacity, new LauncherHooks.Callback() {
                @Override protected void after(Call call) throws Throwable {
                    if (call.hasThrowable() || testLimit.getInt(call.thisObject) > 0) return;
                    Object context = viewContext.get(call.thisObject);
                    Object device = phoneProperties(context);
                    if (device == null) return;
                    int wanted = (Integer) hotseatCount.invoke(evaluator.get(context));
                    // The native counter includes the All Apps button, divider and a spare slot.
                    boolean fitsOnDraw = fitOnDraw && Boolean.TRUE.equals(isTransient.invoke(context));
                    int fitted = fitsOnDraw ? wanted + 3
                            : 2 + Math.min(wanted, fittedPinnedSlots((View) call.thisObject, device));
                    if (fitted > (Integer) call.getResult()) call.setResult(fitted);
                }
            });
            if (bindPinnedApps != null) {
                LauncherHooks.hook(bindPinnedApps, new LauncherHooks.Callback() {
                    @Override protected void before(Call call) throws Throwable {
                        if (testLimit.getInt(call.thisObject) > 0) return;
                        Object context = viewContext.get(call.thisObject);
                        Object device = phoneProperties(context);
                        if (device == null || !(call.args[1] instanceof Object[] items)) return;
                        boolean fitsOnDraw = fitOnDraw && Boolean.TRUE.equals(isTransient.invoke(context));
                        int limit = fitsOnDraw ? pinnedLimit
                                : Math.min(pinnedLimit, fittedPinnedSlots((View) call.thisObject, device));
                        if (items.length > limit) call.args[1] = Arrays.copyOf(items, limit);
                    }
                });
            }
        }

        private int fittedPinnedSlots(View view, Object device) throws IllegalAccessException {
            int touch = touchSize.getInt(view);
            int gap = margin.getInt(view);
            int stride = touch + 2 * gap;
            if (stride <= 0) return 0;
            int edgePadding = Math.round(6 * view.getResources().getDisplayMetrics().density);
            // Keep room for the native All Apps button and its divider.
            int space = width.getInt(device) - 2 * edgePadding - stride - Math.max(0, touch - 2 * gap);
            return Math.max(0, space / stride);
        }

        Object phoneProperties(Object context) throws ReflectiveOperationException {
            if (context == null || !primary.getBoolean(context) || navigationMode.get(context) != gestureMode) return null;
            Object deviceProfile = profile.get(context);
            if (deviceProfile == null) return null;
            Object device = properties.get(deviceProfile);
            return phone.getBoolean(device) && !landscape.getBoolean(device) ? device : null;
        }
    }

    private static final class DrawerSwipe extends LauncherHooks.Callback {
        private final Class<?> taskbarContext;
        private final PhoneTaskbarLayout layout;
        private final PhoneTaskbarStyle.NativeScale nativeScale;
        private final Field taskbarViewController, taskbarView, iconBounds, uiController;
        private final Method controllers, inOverview, toggleAllApps, dispatch;
        private final int[] screenLocation = new int[2];
        private WeakReference<ViewGroup> target;
        private float downX, downY;
        private long downTime;
        private boolean intercepted;

        DrawerSwipe(ClassLoader loader, PhoneTaskbarLayout layout, PhoneTaskbarStyle.NativeScale nativeScale)
                throws ReflectiveOperationException {
            this.layout = layout;
            this.nativeScale = nativeScale;
            taskbarContext = Motion.load("com.android.launcher3.taskbar.TaskbarActivityContext", loader);
            controllers = taskbarContext.getMethod("getControllers");
            Class<?> holder = controllers.getReturnType();
            taskbarViewController = Motion.field(holder, "taskbarViewController");
            taskbarView = Motion.field(taskbarViewController.getType(), "mTaskbarView");
            iconBounds = Motion.field(taskbarView.getType(), "mIconLayoutBounds");
            uiController = Motion.field(holder, "uiController");
            inOverview = uiController.getType().getMethod("isInOverviewUi");
            toggleAllApps = uiController.getType().getMethod("toggleAllApps", boolean.class);
            Class<?> dragLayer = Motion.load("com.android.launcher3.taskbar.TaskbarDragLayer", loader);
            dispatch = dragLayer.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class);
        }

        @Override protected void before(Call call) throws Throwable {
            if (!(call.thisObject instanceof ViewGroup root) || !taskbarContext.isInstance(root.getContext())) return;
            MotionEvent event = (MotionEvent) call.args[0];
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                target = null;
                intercepted = false;
                if (layout.phoneProperties(root.getContext()) == null) return;
                Object holder = controllers.invoke(root.getContext());
                if (!isInOverview(holder)) return;
                var view = (View) taskbarView.get(taskbarViewController.get(holder));
                if (view == null || !view.isShown()) return;
                float x = event.getRawX();
                float y = event.getRawY();
                if (nativeScale != null) {
                    float scale = nativeScale.scaleFor(root);
                    root.getLocationOnScreen(screenLocation);
                    x = PhoneTaskbarStyle.NativeScale.unscale(x, screenLocation[0] + root.getWidth() / 2f, scale);
                    y = PhoneTaskbarStyle.NativeScale.unscale(y, screenLocation[1] + root.getHeight(), scale);
                }
                view.getLocationOnScreen(screenLocation);
                Rect area = (Rect) iconBounds.get(view);
                if (!area.contains((int) (x - screenLocation[0]), (int) (y - screenLocation[1]))) return;
                target = new WeakReference<>(root);
                downTime = event.getDownTime();
                downX = event.getRawX();
                downY = event.getRawY();
                return;
            }
            if (target == null || root != target.get() || event.getDownTime() != downTime) return;

            float distance = downY - event.getRawY();
            float sideways = Math.abs(event.getRawX() - downX);
            int slop = ViewConfiguration.get(root.getContext()).getScaledTouchSlop();
            if (action == MotionEvent.ACTION_MOVE && !intercepted && distance > slop && distance > sideways) {
                intercepted = true;
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                call.args[0] = cancel;
                call.setObjectExtra("cancelEvent", cancel);
                return;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                target = null;
                if (intercepted && action == MotionEvent.ACTION_UP
                        && distance > Math.max(slop * 2, 42 * root.getResources().getDisplayMetrics().density)
                        && distance > sideways) {
                    Object holder = controllers.invoke(root.getContext());
                    if (isInOverview(holder)) toggleAllApps.invoke(uiController.get(holder), false);
                }
            }
            if (intercepted) call.setResult(true);
        }

        @Override protected void after(Call call) {
            if (call.getObjectExtra("cancelEvent") instanceof MotionEvent event) {
                event.recycle();
                if (!call.hasThrowable()) call.setResult(true);
            }
        }

        private boolean isInOverview(Object holder) throws ReflectiveOperationException {
            Object ui = uiController.get(holder);
            return ui != null && Boolean.TRUE.equals(inOverview.invoke(ui));
        }
    }
}
