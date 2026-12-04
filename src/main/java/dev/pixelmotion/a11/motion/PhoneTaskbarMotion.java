package dev.pixelmotion.a11.motion;

import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ValueAnimator;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import io.github.libxposed.api.XposedInterface;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

/** Adapts the native gesture and hotseat animations to the compact phone taskbar. */
final class PhoneTaskbarMotion {
    private static final String TAG = "PixelOSRecentsDock";
    private static final int FLAG_LAUNCHER_VISIBLE = 1;
    private final RecentsDock.PhoneTaskbarLayout layout;
    private final Field uiControllers, stateControllers, context, viewController, taskbarView;
    private final Field launcher, launcherActivity, hotseat, hotseatItems, alignment, value, itemId, slot;
    private final Method iconReveal, outlineReveal, alignmentChanged;
    private final Method iconViews, iconBounds, folderBounds;
    private final ClassLoader loader;
    private final PhoneDockBadges badges;
    private final Field iconControllers, handleControllers, handleController, handleHeight;
    private final Method handleReveal, stashAnimator, nestedStashAnimator;
    private final Class<?> bubble, folder, item;
    private final ThreadLocal<Boolean> buildingIconReveal = new ThreadLocal<>();
    private final WeakHashMap<Object, WeakHashMap<View, Correction>> corrections = new WeakHashMap<>();
    private final Rect localBounds = new Rect();
    private final RectF dockIcon = new RectF(), homeIcon = new RectF();
    private final Matrix matrix = new Matrix(), inverse = new Matrix();
    private final int[] rootScreen = new int[2];
    private final float[] point = new float[2];

    PhoneTaskbarMotion(ClassLoader loader, RecentsDock.PhoneTaskbarLayout layout)
            throws ReflectiveOperationException {
        this.layout = layout;
        this.loader = loader;
        var ui = Motion.load("com.android.launcher3.taskbar.LauncherTaskbarUIController", loader);
        uiControllers = Motion.field(ui.getSuperclass(), "mControllers");
        context = Motion.field(uiControllers.getType(), "taskbarActivityContext");
        viewController = Motion.field(uiControllers.getType(), "taskbarViewController");
        var controller = viewController.getType();
        taskbarView = Motion.field(controller, "mTaskbarView");
        iconControllers = Motion.field(controller, "mControllers");
        handleController = Motion.field(uiControllers.getType(), "stashedHandleViewController");
        var handle = handleController.getType();
        handleControllers = Motion.field(handle, "mControllers");
        handleHeight = Motion.field(handle, "mStashedHandleHeight");
        handleReveal = handle.getDeclaredMethod("createRevealAnimToIsStashed", boolean.class);
        var stash = Motion.field(uiControllers.getType(), "taskbarStashController").getType();
        stashAnimator = stash.getDeclaredMethod("createAnimToIsStashed", boolean.class, long.class, int.class,
                boolean.class, String.class);
        nestedStashAnimator = stash.getDeclaredMethod("createAnimToIsStashed", AnimatorSet.class, boolean.class,
                long.class, float.class, int.class);
        iconViews = taskbarView.getType().getMethod("getIconViews");
        iconReveal = controller.getDeclaredMethod("animateIconsForReveal", ViewGroup.class, AnimatorSet.class,
                AnimatorSet.class, boolean.class, int.class, long.class, Rect.class, boolean.class);
        outlineReveal = Motion.load("com.android.launcher3.anim.RoundedRectRevealOutlineProvider", loader)
                .getDeclaredMethod("createRevealAnimator", View.class, boolean.class, float.class);

        var state = Motion.load("com.android.launcher3.taskbar.TaskbarLauncherStateController", loader);
        stateControllers = Motion.field(state, "mControllers");
        alignmentChanged = state.getDeclaredMethod("onIconAlignmentRatioChanged");
        alignment = Motion.field(state, "mIconAlignment");
        value = Motion.field(alignment.getType(), "value");
        launcher = Motion.field(state, "mLauncher");
        launcherActivity = Motion.field(launcher.getType(), "launcher");
        hotseat = Motion.field(Motion.load("com.android.launcher3.Launcher", loader), "mHotseat");
        hotseatItems = Motion.field(Motion.load("com.android.launcher3.CellLayout", loader), "mShortcutsAndWidgets");
        bubble = Motion.load("com.android.launcher3.BubbleTextView", loader);
        iconBounds = bubble.getMethod("getIconBounds", Rect.class);
        folder = Motion.load("com.android.launcher3.folder.FolderIcon", loader);
        folderBounds = folder.getMethod("getPreviewBounds", Rect.class);
        badges = new PhoneDockBadges(bubble, iconBounds);
        item = Motion.load("com.android.launcher3.model.data.ItemInfo", loader);
        itemId = Motion.field(item, "id");
        slot = Motion.field(item, "screenId");
    }

    void install(XposedInterface framework, PhoneTaskbarStyle.NativeScale nativeScale) {
        try {
            PhoneOverviewGesture.install(loader, this);
            framework.log(Log.INFO, TAG, "Phone overview window separation ready");
        } catch (ReflectiveOperationException | RuntimeException e) {
            framework.log(Log.WARN, TAG, "Phone overview gesture unavailable", e);
        }
        boolean handoffBadges = false;
        try {
            badges.install(framework);
            handoffBadges = true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            framework.log(Log.WARN, TAG, "Badge handoff unavailable", e);
        }
        installHotseatAlignment(nativeScale, handoffBadges);
        try {
            installHotseatSwapSync(framework);
        } catch (ReflectiveOperationException | RuntimeException e) {
            framework.log(Log.WARN, TAG, "Hotseat window synchronization unavailable", e);
        }
        try {
            installBackHomeDock(framework);
        } catch (ReflectiveOperationException | RuntimeException e) {
            framework.log(Log.WARN, TAG, "Back-to-home Dock alignment unavailable", e);
        }
        try {
            PhoneDockRecovery.install(framework, loader, this);
        } catch (ReflectiveOperationException | RuntimeException e) {
            framework.log(Log.WARN, TAG, "Desktop Dock recovery installation unavailable", e);
        }
        try {
            PhoneDockInput.install(loader, this, nativeScale);
        } catch (ReflectiveOperationException | RuntimeException e) {
            framework.log(Log.WARN, TAG, "Dock input unavailable", e);
        }
        installIconRevealProtection(framework);
    }

    private void installIconRevealProtection(XposedInterface framework) {
        // Launcher animates two layers independently: the icons are squeezed into slots,
        // and the handle itself morphs from the dock bounds. With a 0px handle, neither
        // morph has a visible endpoint. Keep the native parent's fade, spring and lifecycle.
        LauncherHooks.hook(handleReveal, new LauncherHooks.Callback() {
            @Override protected void before(Call call) throws Throwable {
                if (handleHeight.getInt(call.thisObject) == 0 && isPhone(handleControllers.get(call.thisObject))) {
                    // Native callers assign this child's duration and play it with the rest.
                    call.setResult(ValueAnimator.ofFloat(0f, 1f));
                }
            }
        });
        LauncherHooks.hook(iconReveal, new LauncherHooks.Callback() {
            @Override protected void before(Call call) throws Throwable {
                call.setObjectExtra("previousReveal", buildingIconReveal.get());
                buildingIconReveal.remove();
                Object holder = iconControllers.get(call.thisObject);
                if (!isPhone(holder)) return;
                Object handle = handleController.get(holder);
                if (handle != null && handleHeight.getInt(handle) == 0) {
                    // Skip the symmetric per-icon crop and translation on stash/unstash.
                    // No transform is written, so a canceled/reversed launch needs no reset.
                    call.setResult(null);
                    return;
                }
                buildingIconReveal.set(true);
            }

            @Override protected void after(Call call) {
                if (Boolean.TRUE.equals(call.getObjectExtra("previousReveal"))) buildingIconReveal.set(true);
                else buildingIconReveal.remove();
            }
        });
        LauncherHooks.hook(outlineReveal, new LauncherHooks.Callback() {
            @Override protected void before(Call call) {
                if (!Boolean.TRUE.equals(buildingIconReveal.get())
                        || (!bubble.isInstance(call.args[0]) && !folder.isInstance(call.args[0]))) return;
                // Preserve the app icon's shape in both background modes while the taskbar
                // animates into the handle, including during the handoff to the desktop Dock.
                ValueAnimator placeholder = ValueAnimator.ofFloat(0f, 1f);
                // The caller may explicitly iterate the animator's start listeners.
                placeholder.addListener(new AnimatorListenerAdapter() {});
                call.setResult(placeholder);
            }
        });
        framework.deoptimize(iconReveal);
        framework.deoptimize(stashAnimator);
        framework.deoptimize(nestedStashAnimator);
        framework.log(Log.INFO, TAG, "Phone taskbar icon reveal protection ready");
    }

    private void installHotseatAlignment(PhoneTaskbarStyle.NativeScale nativeScale, boolean handoffBadges) {
        LauncherHooks.hook(alignmentChanged, new LauncherHooks.Callback() {
            @Override protected void before(Call call) {
                var icons = corrections.remove(call.thisObject);
                if (icons != null) icons.forEach((view, correction) -> {
                    correction.restore(view);
                    if (handoffBadges) badges.clear(view);
                });
            }

            @Override protected void after(Call call) throws Throwable {
                // The hotseat contributes while alignment is nonzero, even after state changes to Overview.
                if (!call.hasThrowable()) alignToHotseat(call.thisObject, nativeScale, handoffBadges);
            }
        });
    }

    private void installHotseatSwapSync(XposedInterface api) throws ReflectiveOperationException {
        var state = alignmentChanged.getDeclaringClass();
        var channel = Motion.field(state, "mTaskbarAlphaForHome");
        var alpha = Motion.field(channel.getType(), "mValue");
        var transientAnimation = Motion.method(state, "shouldShowTransientTaskbarAnimation");
        var updateAlpha = Motion.method(state, "updateIconAlphaForHome", float.class, boolean.class);
        var dragLayer = Motion.field(context.getType(), "mDragLayer");
        var sync = Motion.load("com.android.systemui.animation.ViewRootSync", loader)
                .getMethod("synchronizeNextDraw", View.class, View.class, Runnable.class);
        Runnable complete = () -> {};
        LauncherHooks.hook(updateAlpha, new LauncherHooks.Callback() {
            @Override protected void before(Call call) throws Throwable {
                Object property = channel.get(call.thisObject);
                if (property != null) call.setObjectExtra("taskbarWasHidden", alpha.getFloat(property) <= 0f);
            }

            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable() || !(call.getObjectExtra("taskbarWasHidden") instanceof Boolean hidden)
                        || hidden == (alpha.getFloat(channel.get(call.thisObject)) <= 0f)) return;
                Object holder = stateControllers.get(call.thisObject);
                if (!isPhone(holder) || !Boolean.TRUE.equals(transientAnimation.invoke(call.thisObject))) return;
                View seat = homeHotseat(call.thisObject);
                Object owner = context.get(holder);
                if (seat != null && seat.isAttachedToWindow() && seat.isShown()
                        && dragLayer.get(owner) instanceof View layer && layer.isAttachedToWindow() && layer.isShown()
                        && seat.getRootView() != layer.getRootView()) {
                    sync.invoke(null, seat, layer, complete);
                }
            }
        });
        api.deoptimize(alignmentChanged);
    }

    private void installBackHomeDock(XposedInterface api) throws ReflectiveOperationException {
        var back = Motion.load("com.android.quickstep.LauncherBackAnimationController", loader);
        var backLauncher = Motion.field(back, "mLauncher");
        var startTransition = Motion.method(back, "startTransition");
        var getInteractor = backLauncher.getType().getMethod("getTaskbarInteractor");
        var interactorUi = Motion.field(getInteractor.getReturnType(), "taskbarUIController");
        var ui = Motion.load("com.android.launcher3.taskbar.LauncherTaskbarUIController", loader);
        var stateController = Motion.field(ui, "mTaskbarLauncherStateController");
        var state = stateController.getType();
        var launcherState = Motion.field(state, "mLauncherState");
        var home = Motion.field(launcherState.getType(), "NORMAL").get(null);
        var flags = Motion.field(state, "mState");
        var transientAnimation = Motion.method(state, "shouldShowTransientTaskbarAnimation");
        var updateAlpha = Motion.method(state, "updateIconAlphaForHome", float.class, boolean.class);
        var deviceState = Motion.field(backLauncher.getType(), "mRecentsAnimationDeviceState");
        var predictiveBack = Motion.method(deviceState.getType(), "isPredictiveBackToHomeInProgress");
        var returning = new WeakHashMap<Object, WeakReference<Object>>();

        LauncherHooks.hook(updateAlpha, new LauncherHooks.Callback() {
            @Override protected void before(Call call) throws Throwable {
                Object controller = call.thisObject;
                var reference = returning.get(controller);
                if (reference == null) return;
                View seat = homeHotseat(controller);
                Object stateOfDevice = reference.get();
                boolean backInProgress = stateOfDevice != null && Boolean.TRUE.equals(predictiveBack.invoke(stateOfDevice));
                if (seat == null || !seat.isAttachedToWindow() || launcherState.get(controller) != home
                        || value.getFloat(alignment.get(controller)) >= 1f
                        || (!backInProgress && !seat.hasWindowFocus()
                                && (flags.getInt(controller) & FLAG_LAUNCHER_VISIBLE) == 0)) {
                    returning.remove(controller);
                    return;
                }
                // Launcher already reveals its workspace during side-back. Keep its Dock
                // visible while the separate taskbar window finishes aligning out of sight.
                call.args[0] = 0f;
                call.args[1] = true;
            }
        });
        LauncherHooks.hook(startTransition, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable() || !Motion.onUiThread()) return;
                Object owner = backLauncher.get(call.thisObject);
                Object stateOfDevice = deviceState.get(owner);
                if (stateOfDevice == null || !Boolean.TRUE.equals(predictiveBack.invoke(stateOfDevice))) return;
                Object interactor = getInteractor.invoke(owner);
                Object controllerUi = interactor == null ? null : interactorUi.get(interactor);
                if (!ui.isInstance(controllerUi)) return;
                Object controller = stateController.get(controllerUi);
                if (launcherState.get(controller) != home || !isPhone(stateControllers.get(controller))
                        || !Boolean.TRUE.equals(transientAnimation.invoke(controller))) return;
                returning.put(controller, new WeakReference<>(stateOfDevice));
                updateAlpha.invoke(controller, 0f, true);
            }
        });
        api.deoptimize(alignmentChanged);
        api.log(Log.INFO, TAG, "Native back-to-home keeps the desktop Dock");
    }

    boolean isPhone(Object holder) throws ReflectiveOperationException {
        if (holder == null) return false;
        Object activityContext = context.get(holder);
        return activityContext != null && layout.phoneProperties(activityContext) != null;
    }

    private View homeHotseat(Object state) throws IllegalAccessException {
        Object interactor = launcher.get(state);
        Object activity = interactor == null ? null : launcherActivity.get(interactor);
        return activity == null ? null : (View) hotseat.get(activity);
    }

    private void alignToHotseat(Object state, PhoneTaskbarStyle.NativeScale nativeScale, boolean handoffBadges)
            throws ReflectiveOperationException {
        // Arrive shortly before Launcher swaps the two windows' icon alpha at fraction 1.
        float fraction = value.getFloat(alignment.get(state));
        float progress = Math.max(0f, Math.min(1f, (fraction - .32f) / .61f));
        if (progress == 0f) return;
        progress = progress * progress * (3f - 2f * progress);
        Object holder = stateControllers.get(state);
        if (!isPhone(holder)) return;
        View seat = homeHotseat(state);
        if (seat == null || !(hotseatItems.get(seat) instanceof ViewGroup row) || !row.isAttachedToWindow()) return;
        Object controller = viewController.get(holder);
        Object taskbar = controller == null ? null : taskbarView.get(controller);
        if (taskbar == null) return;
        for (View icon : (View[]) iconViews.invoke(taskbar)) {
            if (icon == null) continue;
            Object tag = icon.getTag();
            boolean isFolder = folder.isInstance(icon);
            if ((!isFolder && !bubble.isInstance(icon)) || !item.isInstance(tag)
                    || !(icon.getParent() instanceof View parent)) continue;
            Method bounds = isFolder ? folderBounds : iconBounds;
            View target = matchingIcon(row, tag, isFolder ? folder : bubble);
            if (target == null || !screenIconBounds(icon, bounds, dockIcon)
                    || !screenIconBounds(target, bounds, homeIcon)) continue;
            if (nativeScale != null) nativeScale.unscaleHotseatTarget(context.get(holder), homeIcon, rootScreen);

            matrix.reset();
            parent.transformMatrixToGlobal(matrix);
            if (!matrix.invert(inverse)) continue;
            float centerX = lerp(dockIcon.centerX(), homeIcon.centerX(), progress);
            float centerY = lerp(dockIcon.centerY(), homeIcon.centerY(), progress);
            Correction correction = new Correction(icon);
            icon.setScaleX(correction.sx * lerp(1f, homeIcon.width() / dockIcon.width(), progress));
            icon.setScaleY(correction.sy * lerp(1f, homeIcon.height() / dockIcon.height(), progress));
            if (screenIconBounds(icon, bounds, dockIcon)) {
                point[0] = centerX - dockIcon.centerX();
                point[1] = centerY - dockIcon.centerY();
                inverse.mapVectors(point);
                icon.setTranslationX(correction.x + point[0]);
                icon.setTranslationY(correction.y + point[1]);
            }
            if (handoffBadges && !isFolder && fraction < 1f) badges.match(icon, target, progress);
            correction.captureApplied(icon);
            corrections.computeIfAbsent(state, ignored -> new WeakHashMap<>()).put(icon, correction);
        }
    }

    private View matchingIcon(ViewGroup row, Object tag, Class<?> iconType) throws IllegalAccessException {
        int id = itemId.getInt(tag);
        int rank = slot.getInt(tag);
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            Object candidate = child.getTag();
            if (!iconType.isInstance(child) || !item.isInstance(candidate)) continue;
            int otherId = itemId.getInt(candidate);
            if (candidate == tag || (id >= 0 ? id == otherId : otherId < 0 && rank == slot.getInt(candidate))) {
                return child;
            }
        }
        return null;
    }

    private boolean screenIconBounds(View view, Method bounds, RectF out) throws ReflectiveOperationException {
        if (!view.isAttachedToWindow() || !view.isLaidOut()) return false;
        localBounds.setEmpty();
        bounds.invoke(view, localBounds);
        if (localBounds.isEmpty()) return false;
        out.set(localBounds);
        matrix.reset();
        view.transformMatrixToGlobal(matrix);
        matrix.mapRect(out);

        // Normalize the two windows' matrices against their respective screen origins.
        View root = view.getRootView();
        matrix.reset();
        root.transformMatrixToGlobal(matrix);
        point[0] = point[1] = 0f;
        matrix.mapPoints(point);
        root.getLocationOnScreen(rootScreen);
        out.offset(rootScreen[0] - point[0], rootScreen[1] - point[1]);
        return !out.isEmpty();
    }

    private static float lerp(float start, float end, float fraction) {
        return start + (end - start) * fraction;
    }

    private static final class Correction {
        final float x, y, sx, sy;
        float appliedX, appliedY, appliedSx, appliedSy;

        Correction(View view) {
            x = view.getTranslationX();
            y = view.getTranslationY();
            sx = view.getScaleX();
            sy = view.getScaleY();
        }

        void captureApplied(View view) {
            appliedX = view.getTranslationX();
            appliedY = view.getTranslationY();
            appliedSx = view.getScaleX();
            appliedSy = view.getScaleY();
        }

        void restore(View view) {
            // Leave any properties that native animators have updated since our last frame.
            if (view.getTranslationX() == appliedX) view.setTranslationX(x);
            if (view.getTranslationY() == appliedY) view.setTranslationY(y);
            if (view.getScaleX() == appliedSx) view.setScaleX(sx);
            if (view.getScaleY() == appliedSy) view.setScaleY(sy);
        }
    }
}
