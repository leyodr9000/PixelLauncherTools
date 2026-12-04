package dev.pixelmotion.a11.motion;

import android.graphics.RectF;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import io.github.libxposed.api.XposedInterface;
import java.util.WeakHashMap;

/** Keep native short-swipe preview independent of the recents gesture. */
final class PhoneTaskbarPreview {
    private static final long IN_APP = 1L;
    private static final long AUTO_STASH = 256L;
    private record BlankTap(long downTime, float x, float y) {}

    static void enableNativeShortSwipe(XposedInterface api, ClassLoader cl, RecentsDock.PhoneTaskbarLayout layout)
            throws ReflectiveOperationException {
        var context = Motion.load("com.android.launcher3.taskbar.TaskbarActivityContext", cl);
        var controllers = Motion.field(context, "mControllers");
        var stash = Motion.field(controllers.getType(), "taskbarStashController").getType();
        var activity = Motion.field(stash, "mActivity");
        var allow = Motion.method(stash, "shouldAllowTaskbarToAutoStash");
        var contextAllow = Motion.method(context, "shouldAllowTaskbarToAutoStash");
        var isTransient = Motion.method(context, "isTransientTaskbar$1");
        var showingDesktop = Motion.method(context, "isTaskbarShowingDesktopTasks");
        var consumer = Motion.load("com.android.quickstep.inputconsumers.TaskbarUnstashInputConsumer", cl);
        var dispatch = Motion.method(consumer, "onMotionEvent", MotionEvent.class);

        LauncherHooks.hook(allow, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable() || Boolean.TRUE.equals(call.getResult())) return;
                Object owner = activity.get(call.thisObject);
                // Pixel's transient policy exempts tablets from the desktop pinning preference.
                // Apply that same policy to the phone taskbar while native preview is enabled.
                if (layout.phoneProperties(owner) != null && Boolean.TRUE.equals(isTransient.invoke(owner))
                        && Boolean.FALSE.equals(showingDesktop.invoke(owner))) call.setResult(true);
            }
        });
        api.deoptimize(contextAllow);
        api.deoptimize(dispatch);
        api.log(Log.INFO, "PixelOSRecentsDock", "Native phone taskbar short swipe ready");
    }

    static void installTapToDismiss(ClassLoader cl, RecentsDock.PhoneTaskbarLayout layout,
            PhoneTaskbarStyle.NativeScale scaling) throws ReflectiveOperationException {
        var layer = Motion.load("com.android.launcher3.taskbar.TaskbarDragLayer", cl);
        var context = Motion.load("com.android.launcher3.taskbar.TaskbarActivityContext", cl);
        var controllers = Motion.field(context, "mControllers");
        var fullscreen = Motion.field(context, "mTaskbarFullscreenFlags");
        var isTransient = Motion.method(context, "isTransientTaskbar$1");
        var stash = Motion.field(controllers.getType(), "taskbarStashController");
        var flags = Motion.field(stash.getType(), "mState");
        var stashed = Motion.field(stash.getType(), "mIsStashed");
        var collapse = Motion.method(stash.getType(), "updateAndAnimateTransientTaskbar", boolean.class);
        var renderer = Motion.field(layer, "mBackgroundRenderer");
        var pillBounds = Motion.field(renderer.getType(), "lastDrawnTransientRect");
        var taps = new WeakHashMap<View, BlankTap>();

        LauncherHooks.hook(Motion.method(layer, "dispatchTouchEvent", MotionEvent.class),
                new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable()) return;
                View view = (View) call.thisObject;
                var event = (MotionEvent) call.args[0];
                Object owner = view.getContext();
                if (layout.phoneProperties(owner) == null || fullscreen.getInt(owner) != 0
                        || !Boolean.TRUE.equals(isTransient.invoke(owner))) {
                    taps.remove(view);
                    return;
                }
                Object holder = controllers.get(owner);
                Object controller = holder == null ? null : stash.get(holder);
                // In app, currently visible, and not already being stashed by native Launcher.
                if (controller == null || stashed.getBoolean(controller)
                        || (flags.getLong(controller) & (IN_APP | AUTO_STASH)) != IN_APP) {
                    taps.remove(view);
                    return;
                }
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_OUTSIDE) {
                    taps.remove(view);
                    // ViewGroup dispatch need not send ACTION_OUTSIDE through its touch controllers.
                    collapse.invoke(controller, true);
                } else if (action == MotionEvent.ACTION_DOWN) {
                    taps.remove(view);
                    Object background = renderer.get(view);
                    if (background == null || !(pillBounds.get(background) instanceof RectF area)
                            || area.isEmpty()) return;
                    float scale = scaling == null ? 1f : scaling.scaleFor(view);
                    float x = PhoneTaskbarStyle.NativeScale.unscale(event.getX(), view.getWidth() / 2f, scale);
                    float y = PhoneTaskbarStyle.NativeScale.unscale(event.getY(), view.getHeight(), scale);
                    if (!area.contains(x, y)) taps.put(view, new BlankTap(event.getDownTime(), event.getX(), event.getY()));
                } else {
                    BlankTap tap = taps.get(view);
                    if (tap == null) return;
                    float distance = (float) Math.hypot(event.getX() - tap.x(), event.getY() - tap.y());
                    int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
                    if (tap.downTime() != event.getDownTime() || distance > slop
                            || action != MotionEvent.ACTION_MOVE) taps.remove(view);
                    if (action == MotionEvent.ACTION_UP && tap.downTime() == event.getDownTime()
                            && event.getEventTime() - tap.downTime() < ViewConfiguration.getLongPressTimeout()
                            && distance <= slop) collapse.invoke(controller, true);
                }
            }
        });
    }

    static void configureGesture(XposedInterface api, ClassLoader cl, RecentsDock.PhoneTaskbarLayout layout,
            boolean allowPreview)
            throws ReflectiveOperationException {
        var wrapper = Motion.load("com.android.quickstep.inputconsumers.TaskbarUnstashInputConsumer", cl);
        var other = Motion.load("com.android.quickstep.inputconsumers.OtherActivityInputConsumer", cl);
        var proxyField = Motion.field(wrapper, "mTaskbarApiProxy");
        var context = Motion.field(proxyField.getType(), "taskbarActivityContext");
        var controllers = Motion.field(context.getType(), "mControllers");
        var stash = Motion.field(controllers.getType(), "taskbarStashController");
        var flags = Motion.field(stash.getType(), "mState");
        var uiController = Motion.field(controllers.getType(), "uiController");
        var overview = uiController.getType().getMethod("isInOverviewUi");
        var ui = Motion.field(wrapper, "mTaskbarUiState");
        var stashed = Motion.field(ui.getType(), "isTaskbarStashed");
        var drawerOpen = Motion.field(ui.getType(), "isTaskbarAllAppsOpen");
        var transientBar = Motion.field(wrapper, "mIsTransientTaskbar");
        var find = wrapper.getMethod("getInputConsumerOfClass", Class.class);
        var passed = Motion.field(other, "mPassedWindowMoveSlop");
        var trackpad = Motion.field(wrapper, "mGestureState");
        var isTrackpad = trackpad.getType().getMethod("isTrackpadGesture");
        var defer = other.getDeclaredMethod("needDeferDown");
        var swipe = proxyField.getType().getDeclaredMethod("onSwipeToUnstashTaskbar", boolean.class);
        var dispatch = wrapper.getDeclaredMethod("onMotionEvent", MotionEvent.class);
        var otherDispatch = other.getDeclaredMethod("onMotionEvent", MotionEvent.class);
        var switched = wrapper.getDeclaredMethod("onConsumerAboutToBeSwitched");

        // InputConsumer dispatch is serialized. Only change decisions inside the matching
        // native dispatch; don't drop, synthesize or replay any pointer or cancellation event.
        var streams = new WeakHashMap<Object, Object>();
        var active = new ThreadLocal<Object>();
        var blockedPreview = new ThreadLocal<Object>();
        api.hook(defer).intercept(chain -> {
            if (active.get() == chain.getThisObject()) return true;
            return chain.proceed();
        });
        if (!allowPreview) {
            api.hook(swipe).intercept(chain -> {
                Object proxy = chain.getThisObject();
                if (blockedPreview.get() == proxy && Boolean.TRUE.equals(chain.getArg(0))) {
                    Object owner = context.get(proxy);
                    if (layout.phoneProperties(owner) != null) {
                        Object holder = controllers.get(owner);
                        Object controller = holder == null ? null : stash.get(holder);
                        Object uiOwner = holder == null ? null : uiController.get(holder);
                        if (controller != null && (flags.getLong(controller) & IN_APP) != 0
                                && uiOwner != null && Boolean.FALSE.equals(overview.invoke(uiOwner))) return null;
                    }
                }
                return chain.proceed();
            });
        }
        api.deoptimize(otherDispatch);
        api.deoptimize(dispatch);
        api.hook(switched).intercept(chain -> {
            streams.remove(chain.getThisObject());
            return chain.proceed();
        });
        api.hook(dispatch).intercept(chain -> {
            var ev = (MotionEvent) chain.getArg(0);
            Object owner = chain.getThisObject();
            int action = ev.getActionMasked();
            boolean finger = ev.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)
                    && ev.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER;
            if (action == MotionEvent.ACTION_DOWN) {
                streams.remove(owner);
                Object proxy = proxyField.get(owner), state = ui.get(owner);
                if (proxy != null && state != null && finger && transientBar.getBoolean(owner)
                        && stashed.getBoolean(state) && !drawerOpen.getBoolean(state)
                        && Boolean.FALSE.equals(isTrackpad.invoke(trackpad.get(owner)))) {
                    Object ctx = context.get(proxy);
                    if (ctx != null && layout.phoneProperties(ctx) != null) {
                        Object holder = controllers.get(ctx);
                        Object sc = holder == null ? null : stash.get(holder);
                        Object consumer = find.invoke(owner, other);
                        // IN_APP + STASHED_IN_APP_AUTO. Continuing a previous recents transition
                        // starts with passed slop; deferring that stream would break quick-switch.
                        if (consumer != null && !passed.getBoolean(consumer) && sc != null
                                && (flags.getLong(sc) & (IN_APP | AUTO_STASH)) == (IN_APP | AUTO_STASH)) {
                            streams.put(owner, consumer);
                        }
                    }
                }
            }
            Object deferred = streams.get(owner);
            // A continuing gesture may already have passed slop. Honor the preview
            // switch on that path too without changing how the gesture is delivered.
            Object blocked = !allowPreview && finger && transientBar.getBoolean(owner)
                    ? proxyField.get(owner) : null;
            if (deferred == null && blocked == null) return chain.proceed();
            Object previous = active.get();
            Object previousBlocked = blockedPreview.get();
            active.set(deferred);
            blockedPreview.set(blocked);
            try { return chain.proceed(); }
            finally {
                if (previous == null) active.remove(); else active.set(previous);
                if (previousBlocked == null) blockedPreview.remove(); else blockedPreview.set(previousBlocked);
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) streams.remove(owner);
            }
        });
        api.log(Log.INFO, "PixelOSRecentsDock", "Phone recents deferred down ready; preview=" + allowPreview);
    }
}
