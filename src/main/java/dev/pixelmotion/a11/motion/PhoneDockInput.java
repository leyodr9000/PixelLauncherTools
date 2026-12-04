package dev.pixelmotion.a11.motion;

import android.app.KeyguardManager;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Region;
import android.view.View;
import android.view.WindowInsets;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** During return to HOME the stock touch region only contains nav buttons. Add only
 * visible app icons, not the whole (possibly fullscreen) taskbar input window. */
final class PhoneDockInput {
    static void install(ClassLoader cl, PhoneTaskbarMotion motion, PhoneTaskbarStyle.NativeScale nativeScale)
            throws ReflectiveOperationException {
        var listener = Motion.load("com.android.launcher3.taskbar.TaskbarDragLayer$$ExternalSyntheticLambda0", cl);
        var info = Motion.load("android.view.ViewTreeObserver$InternalInsetsInfo", cl);
        Field region = Motion.field(info, "touchableRegion");
        Field layer = Motion.field(listener, "a");
        var ctx = Motion.load("com.android.launcher3.taskbar.TaskbarActivityContext", cl);
        Method getControllers = ctx.getMethod("getControllers");
        var holder = getControllers.getReturnType();
        Field insets = Motion.field(holder, "taskbarInsetsController");
        Field debug = Motion.field(insets.getType(), "debugTouchableRegion");
        Field reason = Motion.field(debug.getType(), "lastSetTouchableReason");
        Field ui = Motion.field(holder, "uiController");
        var launcherUi = Motion.load("com.android.launcher3.taskbar.LauncherTaskbarUIController", cl);
        Field state = Motion.field(launcherUi, "mTaskbarLauncherStateController");
        Field launcherState = Motion.field(state.getType(), "mLauncherState");
        Object home = Motion.field(launcherState.getType(), "NORMAL").get(null);
        Field vc = Motion.field(holder, "taskbarViewController");
        Method icons = vc.getType().getMethod("getAllAppIcons");
        Rect cell = new Rect();
        RectF bounds = new RectF();
        Matrix transform = new Matrix();
        Matrix toRoot = new Matrix();
        int[] origin = new int[2];
        LauncherHooks.hook(listener.getDeclaredMethod("onComputeInternalInsets", info), new LauncherHooks.Callback() {
            @Override protected void after(Call c) throws Throwable {
                if (c.hasThrowable()) return;
                View root = (View) layer.get(c.thisObject);
                if (root == null || !root.isShown() || !ctx.isInstance(root.getContext())) return;
                Object h = getControllers.invoke(root.getContext());
                if (h == null || insets.get(h) == null || !"Taskbar is not touchable".equals(reason.get(debug.get(insets.get(h))))) return;
                Object controller = ui.get(h);
                if (!launcherUi.isInstance(controller) || launcherState.get(state.get(controller)) != home || !motion.isPhone(h)) return;
                Object viewController = vc.get(h);
                if (viewController == null) return;
                WindowInsets wi = root.getRootWindowInsets();
                KeyguardManager kg = root.getContext().getSystemService(KeyguardManager.class);
                if (wi == null || wi.isVisible(WindowInsets.Type.ime()) || kg == null || kg.isKeyguardLocked()) return;
                Region touch = (Region) region.get(c.args[0]);
                transform.reset();
                root.transformMatrixToGlobal(transform);
                if (!transform.invert(toRoot)) return;
                float scale = nativeScale == null ? 1f : nativeScale.scaleFor(root);
                toRoot.postScale(scale, scale, root.getWidth() / 2f, root.getHeight());
                root.getLocationInWindow(origin);
                toRoot.postTranslate(origin[0], origin[1]);
                for (View icon : (View[]) icons.invoke(viewController)) {
                    if (icon.getWindowToken() != root.getWindowToken() || !icon.isShown() || !icon.isEnabled() || !icon.isClickable()) continue;
                    float alpha = 1f;
                    for (View v=icon; v!=null; v=v.getParent() instanceof View parent ? parent : null) alpha *= v.getAlpha();
                    if (alpha < .05f || !icon.isLaidOut()) continue;
                    bounds.set(0, 0, icon.getWidth(), icon.getHeight());
                    transform.reset();
                    icon.transformMatrixToGlobal(transform);
                    transform.postConcat(toRoot);
                    transform.mapRect(bounds);
                    bounds.roundOut(cell);
                    if (cell.intersect(origin[0], origin[1], origin[0] + root.getWidth(),
                            origin[1] + root.getHeight())) touch.op(cell, Region.Op.UNION);
                }
            }
        });
    }
}
