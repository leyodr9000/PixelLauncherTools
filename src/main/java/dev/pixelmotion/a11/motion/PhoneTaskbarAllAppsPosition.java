package dev.pixelmotion.a11.motion;

import android.view.View;
import android.view.ViewGroup;

/** Places the native button and divider together while keeping app order and touch targets. */
final class PhoneTaskbarAllAppsPosition {
    static void install(ClassLoader loader, RecentsDock.PhoneTaskbarLayout layout, boolean right)
            throws ReflectiveOperationException {
        var view = Motion.load("com.android.launcher3.taskbar.TaskbarView", loader);
        var apps = Motion.field(view, "mAllAppsButtonContainer");
        var divider = Motion.field(view, "mTaskbarDividerContainer");
        var pinned = Motion.field(view, "mHotseatIconsContainer");
        var nativeRtl = Motion.field(view, "mIsRtl");
        var controller = Motion.load("com.android.launcher3.taskbar.TaskbarViewController", loader);
        var controllerView = Motion.field(controller, "mTaskbarView");
        var pinningRtl = Motion.field(controller, "mIsRtl");
        int direction = right ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR;

        LauncherHooks.hook(Motion.method(view, "onLayout", boolean.class,
                int.class, int.class, int.class, int.class), new LauncherHooks.Callback() {
            @Override protected void before(Call call) throws Throwable {
                var bar = (ViewGroup) call.thisObject;
                if (layout.phoneProperties(bar.getContext()) == null || nativeRtl.getBoolean(bar) == right) return;
                View button = (View) apps.get(bar);
                if (button == null || button.getParent() != bar) return;
                View separator = (View) divider.get(bar);
                if (separator != null && separator.getParent() != bar) separator = null;

                if (bar.getLayoutDirection() != direction) {
                    if (pinned.get(bar) instanceof View icons) icons.setLayoutDirection(icons.getLayoutDirection());
                    bar.setLayoutDirection(direction);
                }
                // TaskbarView lays out its child list from right to left.
                int edge = right ? bar.getChildCount() - 1 : 0;
                int dividerIndex = right ? edge - 1 : 1;
                if (bar.indexOfChild(button) == edge
                        && (separator == null || bar.indexOfChild(separator) == dividerIndex)) return;
                if (right) {
                    if (separator != null) bar.bringChildToFront(separator);
                    bar.bringChildToFront(button);
                } else {
                    if (separator != null) moveToStart(bar, separator);
                    moveToStart(bar, button);
                }
            }
        });
        LauncherHooks.hook(Motion.method(controller, "updateTaskbarIconTranslationXForPinning"),
                new LauncherHooks.Callback() {
            @Override protected void before(Call call) throws Throwable {
                if (!(controllerView.get(call.thisObject) instanceof View bar)
                        || layout.phoneProperties(bar.getContext()) == null) return;
                boolean previous = pinningRtl.getBoolean(call.thisObject);
                if (previous == right) return;
                call.setObjectExtra("previousRtl", previous);
                pinningRtl.setBoolean(call.thisObject, right);
            }

            @Override protected void after(Call call) throws Throwable {
                if (call.getObjectExtra("previousRtl") instanceof Boolean previous) {
                    pinningRtl.setBoolean(call.thisObject, previous);
                }
            }
        });
    }

    private static void moveToStart(ViewGroup bar, View child) {
        var params = child.getLayoutParams();
        bar.removeView(child);
        bar.addView(child, 0, params);
    }
}
