package dev.pixelmotion.a11.motion;

import android.content.Context;
import android.graphics.Rect;
import android.view.Display;
import android.view.View;
import io.github.libxposed.api.XposedInterface;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

/** Uses the space below the phone carousel when its action buttons are hidden. */
final class PhoneOverviewLayout {
    // Own a separate native hidden flag so Launcher retains its selection and split-screen flags.
    private static final int HIDDEN_BY_PREFERENCE = 1 << 28;

    static void install(XposedInterface framework, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> profiles = Motion.load("com.android.launcher3.DeviceProfile", loader);
        Field properties = Motion.field(profiles, "mDeviceProperties");
        Field isPhone = Motion.field(properties.getType(), "isPhone");
        Field isLandscape = Motion.field(properties.getType(), "isLandscape");
        Field height = Motion.field(properties.getType(), "heightPx");
        Field width = Motion.field(properties.getType(), "widthPx");
        Class<?> launcher = Motion.load("com.android.launcher3.Launcher", loader);
        Class<?> container = Motion.load("com.android.quickstep.views.RecentsViewContainer", loader);
        Method deviceProfile = container.getMethod("getDeviceProfile");

        Class<?> recents = Motion.load("com.android.quickstep.views.RecentsView", loader);
        Method getContainer = Motion.method(recents, "getContainer");
        Field actions = Motion.field(recents, "mActionsView");
        Field clearAll = Motion.field(recents, "mClearAllButton");
        Method setHidden = Motion.method(actions.getType(), "updateHiddenFlags", int.class, boolean.class);
        Field hiddenFlags = Motion.field(actions.getType(), "mHiddenFlags");
        Method getClearAlpha = Motion.method(clearAll.getType(), "getVisibilityAlpha");
        Method setClearAlpha = Motion.method(clearAll.getType(), "setVisibilityAlpha", float.class);
        Method onLayout = Motion.method(recents, "onLayout", boolean.class,
                int.class, int.class, int.class, int.class);
        Class<?> containerInterface = Motion.load("com.android.quickstep.BaseContainerInterface", loader);
        Class<?> launcherInterface = Motion.load("com.android.quickstep.LauncherActivityInterface", loader);
        Method getCreatedContainer = Motion.method(containerInterface, "getCreatedContainer");
        Class<?> orientation = Motion.load("com.android.quickstep.orientation.RecentsPagedOrientationHandler", loader);
        Method calculate = Motion.method(containerInterface, "calculateTaskSize",
                Context.class, profiles, Rect.class, orientation);
        WeakHashMap<View, Float> clearAlpha = new WeakHashMap<>();

        LauncherHooks.hook(setClearAlpha, new LauncherHooks.Callback() {
            @Override protected void before(Call call) {
                View button = (View) call.thisObject;
                if (!clearAlpha.containsKey(button)) return;
                clearAlpha.put(button, (Float) call.args[0]);
                call.args[0] = 0f;
            }
        });
        LauncherHooks.hook(onLayout, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable()) return;
                Object owner = getContainer.invoke(call.thisObject);
                if (!launcher.isInstance(owner)) return;
                Object device = properties.get(deviceProfile.invoke(owner));
                boolean hide = isPortraitPhone((Context) owner, device, isPhone, isLandscape);
                Object row = actions.get(call.thisObject);
                if (row != null && ((hiddenFlags.getInt(row) & HIDDEN_BY_PREFERENCE) != 0) != hide) {
                    setHidden.invoke(row, HIDDEN_BY_PREFERENCE, hide);
                }
                if (!(clearAll.get(call.thisObject) instanceof View button)) return;
                if (hide && !clearAlpha.containsKey(button)) {
                    float previous = (Float) getClearAlpha.invoke(button);
                    LauncherHooks.invokeOriginal(setClearAlpha, button, new Object[]{0f});
                    clearAlpha.put(button, previous);
                } else if (!hide) {
                    Float previous = clearAlpha.remove(button);
                    if (previous != null) setClearAlpha.invoke(button, previous);
                }
            }
        });

        LauncherHooks.hook(calculate, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable()) return;
                Object owner = call.args[0];
                // The gesture simulator supplies a service context for the same launcher strategy.
                if (!launcher.isInstance(owner) && launcherInterface.isInstance(call.thisObject)) {
                    owner = getCreatedContainer.invoke(call.thisObject);
                }
                if (!launcher.isInstance(owner)) return;
                Context context = (Context) owner;
                Object device = properties.get(call.args[1]);
                if (!isPortraitPhone(context, device, isPhone, isLandscape)) return;
                Rect task = (Rect) call.args[2];
                moveCardDown(task, width.getInt(device), height.getInt(device),
                        context.getResources().getDisplayMetrics().density);
            }
        });
        framework.deoptimize(Motion.method(recents, "getTaskSize", Rect.class));
        Class<?> simulator = Motion.load("com.android.quickstep.util.TaskViewSimulator", loader);
        framework.deoptimize(Motion.method(simulator, "calculateTaskSize"));
    }

    private static boolean isPortraitPhone(Context context, Object device, Field phone, Field landscape)
            throws ReflectiveOperationException {
        return context.getDisplay() != null && context.getDisplay().getDisplayId() == Display.DEFAULT_DISPLAY
                && device != null && phone.getBoolean(device) && !landscape.getBoolean(device);
    }

    static void moveCardDown(Rect task, int screenWidth, int screenHeight, float density) {
        if (task.isEmpty() || density <= 0f) return;
        // Keep open space above the bottom taskbar while using part of the removed action row.
        int bottom = screenHeight - Math.round(148f * density);
        int extraSpace = bottom - task.bottom;
        if (extraSpace <= 0) return;
        int offset = Math.min(Math.round(24f * density), extraSpace);
        int horizontalRoom = 2 * Math.min(task.left, screenWidth - task.right);
        float scale = Math.min(1.09f, Math.min(
                1f + (float) Math.max(0, horizontalRoom) / task.width(),
                1f + (float) (extraSpace - offset) / task.height()));
        int width = Math.round(task.width() * scale);
        int height = Math.round(task.height() * scale);
        int left = task.centerX() - width / 2;
        int top = task.top + offset;
        task.set(left, top, left + width, top + height);
    }
}
