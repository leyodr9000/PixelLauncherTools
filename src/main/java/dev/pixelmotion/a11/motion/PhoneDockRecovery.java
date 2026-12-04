package dev.pixelmotion.a11.motion;

import android.util.Log;
import android.view.View;
import io.github.libxposed.api.XposedInterface;
import java.util.Collections;
import java.util.WeakHashMap;

/** Reconciles native taskbar visibility after an interrupted gesture returns to Home. */
final class PhoneDockRecovery {
    private static final String TAG = "PixelOSRecentsDock";
    private static final int LAUNCHER_VISIBLE = 1;
    private static final int TRANSITION_TO_VISIBLE = 2;
    private static final int AWAKE = 8;

    static void install(XposedInterface api, ClassLoader loader, PhoneTaskbarMotion motion)
            throws ReflectiveOperationException {
        var launcher = Motion.load("com.android.launcher3.Launcher", loader);
        var quickstep = Motion.load("com.android.launcher3.uioverrides.QuickstepLauncher", loader);
        var homeState = Motion.field(Motion.load("com.android.launcher3.LauncherState", loader), "NORMAL").get(null);
        var baseState = Motion.load("com.android.launcher3.statemanager.BaseState", loader);
        var hotseat = Motion.field(launcher, "mHotseat");
        var resumed = launcher.getMethod("hasBeenResumed");
        var stateManager = launcher.getMethod("getStateManager");
        var stable = stateManager.getReturnType().getMethod("isInStableState", baseState);
        var inTransition = stateManager.getReturnType().getMethod("isInTransition");
        var interactor = quickstep.getMethod("getTaskbarInteractor");
        var interactorUi = Motion.field(interactor.getReturnType(), "taskbarUIController");
        var ui = Motion.load("com.android.launcher3.taskbar.LauncherTaskbarUIController", loader);
        var stateController = Motion.field(ui, "mTaskbarLauncherStateController");
        var visibility = Motion.field(ui, "mHomeState");
        var homeVisible = visibility.getType().getMethod("isHomeVisible");
        var homeBehindDesktop = visibility.getType().getMethod("isHomeBehindDesktop");
        var state = stateController.getType();
        var controllers = Motion.field(state, "mControllers");
        var flags = Motion.field(state, "mState");
        var destroyed = Motion.field(state, "mIsDestroyed");
        var animating = Motion.field(state, "mIsAnimatingToLauncher");
        var activeGesture = Motion.field(state, "mTaskBarRecentsAnimationListener");
        var gestureController = Motion.field(activeGesture.getType(), "this$0");
        var gestureEnd = Motion.method(activeGesture.getType(), "endGestureStateOverride", boolean.class, boolean.class);
        var launcherState = Motion.field(state, "mLauncherState");
        var launcherOwner = Motion.field(state, "mLauncher");
        var uiLauncher = Motion.field(ui, "mLauncher");
        var activity = Motion.field(launcherOwner.getType(), "launcher");
        var setFlag = state.getMethod("updateStateForFlag", int.class, boolean.class);
        var apply = state.getMethod("applyState", long.class, boolean.class);
        var visibilityChanged = Motion.method(ui, "onLauncherVisibilityChanged",
                int.class, boolean.class, boolean.class, boolean.class);
        var pending = Collections.newSetFromMap(new WeakHashMap<Object, Boolean>());

        class Recovery {
            boolean needsHome(Object controller) throws IllegalAccessException {
                int current = flags.getInt(controller);
                return (current & (LAUNCHER_VISIBLE | TRANSITION_TO_VISIBLE | AWAKE)) == AWAKE
                        && !destroyed.getBoolean(controller);
            }

            void scheduleForInteractor(Object owner) throws IllegalAccessException {
                if (owner != null) schedule(activity.get(owner));
            }

            void schedule(Object home) throws IllegalAccessException {
                if (!quickstep.isInstance(home) || !(hotseat.get(home) instanceof View seat)
                        || !seat.isAttachedToWindow() || !pending.add(home)) return;
                // Focus changes and late cancellation callbacks can arrive in either order.
                seat.postOnAnimation(() -> {
                    pending.remove(home);
                    try {
                        if (!seat.hasWindowFocus() || !Boolean.TRUE.equals(resumed.invoke(home))) return;
                        Object manager = stateManager.invoke(home);
                        if (!Boolean.TRUE.equals(stable.invoke(manager, homeState))
                                || Boolean.TRUE.equals(inTransition.invoke(manager))) return;
                        Object bridge = interactor.invoke(home);
                        Object controllerUi = bridge == null ? null : interactorUi.get(bridge);
                        if (!ui.isInstance(controllerUi)) return;
                        Object controller = stateController.get(controllerUi);
                        if (controller == null || !needsHome(controller) || animating.getBoolean(controller)
                                || activeGesture.get(controller) != null || launcherState.get(controller) != homeState
                                || !motion.isPhone(controllers.get(controller))) return;
                        Object homeVisibility = visibility.get(controllerUi);
                        if (!Boolean.TRUE.equals(homeVisible.invoke(homeVisibility))
                                || Boolean.TRUE.equals(homeBehindDesktop.invoke(homeVisibility))) return;
                        setFlag.invoke(controller, LAUNCHER_VISIBLE, true);
                        apply.invoke(controller, 0L, true);
                        api.log(Log.INFO, TAG, "Restored desktop Dock after inconsistent taskbar visibility");
                    } catch (ReflectiveOperationException | RuntimeException error) {
                        api.log(Log.WARN, TAG, "Desktop Dock recovery unavailable", error);
                    }
                });
            }
        }

        var recovery = new Recovery();
        LauncherHooks.hook(Motion.method(launcher, "onWindowFocusChanged", boolean.class),
                new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (!call.hasThrowable() && Boolean.TRUE.equals(call.args[0])) recovery.schedule(call.thisObject);
            }
        });
        LauncherHooks.hook(Motion.method(quickstep, "onStateSetEnd", baseState), new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (!call.hasThrowable() && call.args[0] == homeState) recovery.schedule(call.thisObject);
            }
        });
        LauncherHooks.hook(gestureEnd, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable() || !Motion.onUiThread()) return;
                Object controller = gestureController.get(call.thisObject);
                if (recovery.needsHome(controller)) recovery.scheduleForInteractor(launcherOwner.get(controller));
            }
        });
        LauncherHooks.hook(visibilityChanged, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable() || !Motion.onUiThread() || !Boolean.TRUE.equals(call.args[1])) return;
                Object controller = stateController.get(call.thisObject);
                if (controller != null && recovery.needsHome(controller)) {
                    recovery.scheduleForInteractor(uiLauncher.get(call.thisObject));
                }
            }
        });
        api.log(Log.INFO, TAG, "Desktop Dock recovery ready");
    }
}
