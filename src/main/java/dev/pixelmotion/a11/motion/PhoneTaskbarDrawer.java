package dev.pixelmotion.a11.motion;

import android.animation.ValueAnimator;
import android.view.View;

import io.github.libxposed.api.XposedInterface;

import java.lang.reflect.Field;
import java.util.WeakHashMap;

/** Styles the native All Apps button and follows the existing overlay's slide progress. */
final class PhoneTaskbarDrawer {
    private static final String TASKBAR = "com.android.launcher3.taskbar.";

    static void install(XposedInterface framework, ClassLoader loader, RecentsDock.PhoneTaskbarLayout layout,
            PhoneTaskbarStyle.NativeScale nativeScale, boolean animate)
            throws ReflectiveOperationException {
        if (!animate) return;
        Class<?> buttonType = Motion.load(TASKBAR + "customization.TaskbarAllAppsButtonContainer", loader);
        Field buttonContext = Motion.field(buttonType, "activityContext");
        installAnimation(framework, loader, layout, nativeScale, buttonType, buttonContext);
    }

    private static void installAnimation(XposedInterface framework, ClassLoader loader,
            RecentsDock.PhoneTaskbarLayout layout,
            PhoneTaskbarStyle.NativeScale nativeScale,
            Class<?> buttonType, Field buttonContext) throws ReflectiveOperationException {
        var click = Motion.load(buttonType.getName() + "$setUpCallbacks$1", loader);
        Field clickedButton = Motion.field(click, "$tmp0");
        var overlay = Motion.load(TASKBAR + "overlay.TaskbarOverlayContext", loader);
        Field overlayOwner = Motion.field(overlay, "mTaskbarContext");
        var sheet = Motion.load(TASKBAR + "allapps.TaskbarAllAppsSlideInView", loader);
        Field apps = Motion.field(sheet, "mAppsView");
        var onClick = Motion.method(click, "onClick", View.class);
        var show = Motion.method(sheet, "show", boolean.class);
        var controller = Motion.load(TASKBAR + "allapps.TaskbarAllAppsController", loader);
        var showOverlay = Motion.method(controller, "show", boolean.class, boolean.class);
        var shift = Motion.method(sheet, "setTranslationShift", float.class);
        var detach = Motion.method(sheet, "onDetachedFromWindow");
        ThreadLocal<Tap> opening = new ThreadLocal<>();
        WeakHashMap<View, Reveal> reveals = new WeakHashMap<>();

        LauncherHooks.hook(onClick, new LauncherHooks.Callback() {
            @Override protected void before(Call call) throws Throwable {
                View button = (View) clickedButton.get(call.thisObject);
                Object owner = buttonContext.get(button);
                if (layout.phoneProperties(owner) == null || !ValueAnimator.areAnimatorsEnabled()) return;
                int[] location = new int[2];
                button.getLocationOnScreen(location);
                var metrics = button.getResources().getDisplayMetrics();
                float center = location[0] + button.getWidth() / 2f;
                if (nativeScale != null) center = nativeScale.drawnScreenX(owner, center, location);
                float offset = Math.max(-20f, Math.min(20f, (center - metrics.widthPixels / 2f)
                        / metrics.density * 0.16f)) * metrics.density;
                call.setObjectExtra("previousDrawerTap", opening.get());
                call.setObjectExtra("drawerTapActive", true);
                opening.set(new Tap(owner, offset));
            }
            @Override protected void after(Call call) {
                if (!Boolean.TRUE.equals(call.getObjectExtra("drawerTapActive"))) return;
                if (call.getObjectExtra("previousDrawerTap") instanceof Tap previous) opening.set(previous);
                else opening.remove();
            }
        });

        LauncherHooks.hook(show, new LauncherHooks.Callback() {
            @Override protected void before(Call call) throws Throwable {
                Tap tap = opening.get();
                View slide = (View) call.thisObject;
                if (tap == null || !Boolean.TRUE.equals(call.args[0]) || slide.isAttachedToWindow()
                        || !overlay.isInstance(slide.getContext())
                        || overlayOwner.get(slide.getContext()) != tap.owner()
                        || !(apps.get(slide) instanceof View panel)) return;
                Reveal reveal = new Reveal(panel.getTranslationX(), panel.getTransitionAlpha(), tap.offset());
                reveals.put(slide, reveal);
                reveal.apply(panel, 1f);
            }

            @Override protected void after(Call call) throws Throwable {
                if (!call.hasThrowable()) return;
                View slide = (View) call.thisObject;
                Reveal reveal = reveals.remove(slide);
                if (reveal != null && apps.get(slide) instanceof View panel) reveal.apply(panel, 0f);
            }
        });

        LauncherHooks.hook(shift, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable()) return;
                Reveal reveal = reveals.get((View) call.thisObject);
                if (reveal != null && apps.get(call.thisObject) instanceof View panel) {
                    float hidden = Math.max(0f, Math.min(1f, (Float) call.args[0]));
                    // The native slide controls Y, focus, scrim and Back. Add a short lateral
                    // reveal and fade to the existing drawer content using the same progress.
                    reveal.apply(panel, hidden);
                }
            }
        });

        LauncherHooks.hook(detach, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                Reveal reveal = reveals.remove((View) call.thisObject);
                if (reveal != null && apps.get(call.thisObject) instanceof View panel) reveal.apply(panel, 0f);
            }
        });
        framework.deoptimize(showOverlay);
    }

    private record Tap(Object owner, float offset) {}

    private record Reveal(float translation, float alpha, float offset) {
        private void apply(View panel, float hidden) {
            panel.setTranslationX(translation + offset * hidden * hidden);
            panel.setTransitionAlpha(alpha * (1f - 0.30f * hidden));
        }
    }
}
