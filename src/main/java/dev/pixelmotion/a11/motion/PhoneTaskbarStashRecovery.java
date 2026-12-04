package dev.pixelmotion.a11.motion;

import android.animation.Animator;
import android.animation.AnimatorSet;
import android.util.Log;
import android.view.View;
import io.github.libxposed.api.XposedInterface;
import java.util.Collections;
import java.util.WeakHashMap;

/** Completes an abandoned native stash when the app is still supposed to hide the taskbar. */
final class PhoneTaskbarStashRecovery {
    private static final String TAG = "PixelOSRecentsDock";
    private static final long APP_AUTO_STASH = 1L | 256L;

    static void install(XposedInterface api, ClassLoader loader, RecentsDock.PhoneTaskbarLayout layout)
            throws ReflectiveOperationException {
        var stash = Motion.load("com.android.launcher3.taskbar.TaskbarStashController", loader);
        var owner = Motion.field(stash, "mActivity");
        var destroyed = Motion.field(owner.getType(), "mIsDestroyed");
        var dragLayer = Motion.field(owner.getType(), "mDragLayer");
        var fullscreen = Motion.field(owner.getType(), "mTaskbarFullscreenFlags");
        var transientTaskbar = Motion.method(owner.getType(), "isTransientTaskbar$1");
        var flags = Motion.field(stash, "mState");
        var stashed = Motion.field(stash, "mIsStashed");
        var animator = Motion.field(stash, "mAnimator");
        var iconAlpha = Motion.field(stash, "mIconAlphaForStash");
        var alphaValue = Motion.field(iconAlpha.getType(), "mValue");
        var holders = Motion.field(stash, "mControllers");
        var uiController = Motion.field(holders.getType(), "uiController");
        var inOverview = uiController.getType().getMethod("isInOverviewUi");
        var create = stash.getMethod("createAnimToIsStashed",
                boolean.class, long.class, int.class, boolean.class, String.class);
        var listener = Motion.load(stash.getName() + "$1", loader);
        var listenerOwner = Motion.field(listener, "this$0");
        var pending = Collections.newSetFromMap(new WeakHashMap<Object, Boolean>());

        class Repair {
            boolean hasResidue(Object controller) throws IllegalAccessException {
                Object iconChannel = iconAlpha.get(controller);
                return (flags.getLong(controller) & APP_AUTO_STASH) == APP_AUTO_STASH
                        && stashed.getBoolean(controller) && iconChannel != null
                        && alphaValue.getFloat(iconChannel) > 0f;
            }

            void schedule(Object controller) throws ReflectiveOperationException {
                if (!hasResidue(controller)) return;
                Object context = owner.get(controller);
                if (layout.phoneProperties(context) == null || !(dragLayer.get(context) instanceof View layer)
                        || !layer.isAttachedToWindow() || !pending.add(controller)) return;
                // A cancelled animator can have a replacement later in the same native call.
                layer.postOnAnimation(() -> {
                    try {
                        if (!layer.isAttachedToWindow() || destroyed.getBoolean(context)
                                || fullscreen.getInt(context) != 0 || !hasResidue(controller)
                                || !Boolean.TRUE.equals(transientTaskbar.invoke(context))) return;
                        Object ui = uiController.get(holders.get(controller));
                        if (ui == null || Boolean.TRUE.equals(inOverview.invoke(ui))
                                || animator.get(controller) instanceof Animator running && running.isStarted()) return;
                        // Use the regular stash target for the icon, pill and handle together.
                        create.invoke(controller, true, 0L, 0, false, "Finish interrupted app stash");
                        if (animator.get(controller) instanceof AnimatorSet settle) {
                            settle.start();
                            settle.end();
                            api.log(Log.INFO, TAG, "Finished an interrupted in-app taskbar stash");
                        }
                    } catch (ReflectiveOperationException | RuntimeException error) {
                        api.log(Log.WARN, TAG, "In-app taskbar stash recovery unavailable", error);
                    } finally {
                        pending.remove(controller);
                    }
                });
            }
        }

        var repair = new Repair();
        LauncherHooks.hook(listener.getDeclaredMethod("onAnimationEnd", Animator.class),
                new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (!call.hasThrowable() && Motion.onUiThread()) repair.schedule(listenerOwner.get(call.thisObject));
            }
        });
        LauncherHooks.hook(stash.getMethod("applyState", long.class), new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (!call.hasThrowable() && Motion.onUiThread()) repair.schedule(call.thisObject);
            }
        });
        api.log(Log.INFO, TAG, "In-app taskbar stash recovery ready");
    }
}
