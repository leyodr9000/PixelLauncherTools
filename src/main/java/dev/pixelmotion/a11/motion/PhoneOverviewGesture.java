package dev.pixelmotion.a11.motion;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Keeps the taskbar window off the moving app surface during the native recents gesture. */
final class PhoneOverviewGesture {
    static void install(ClassLoader loader, PhoneTaskbarMotion motion) throws ReflectiveOperationException {
        var handler = Motion.load("com.android.quickstep.AbsSwipeUpHandler", loader);
        var controller = Motion.load("com.android.quickstep.RecentsAnimationController", loader);
        var targets = Motion.load("com.android.quickstep.RecentsAnimationTargets", loader);
        var transition = Motion.load("android.window.TransitionInfo", loader);
        Method start = Motion.method(handler, "onRecentsAnimationStart", controller, targets, transition);
        Method detach = Motion.method(controller, "detachNavigationBarFromApp", boolean.class);
        Field container = Motion.field(handler, "mContainerInterface");
        Method getInteractor = Motion.method(container.getType(), "getTaskbarInteractor");
        Field interactorUi = Motion.field(getInteractor.getReturnType(), "taskbarUIController");
        Field holders = Motion.field(interactorUi.getType(), "mControllers");

        LauncherHooks.hook(start, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable() || !Motion.onUiThread()) return;
                Object owner = container.get(call.thisObject);
                Object interactor = owner == null ? null : getInteractor.invoke(owner);
                Object ui = interactor == null ? null : interactorUi.get(interactor);
                if (ui != null && motion.isPhone(holders.get(ui))) detach.invoke(call.args[0], false);
            }
        });
    }
}
