package dev.pixelmotion.a11.motion;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.util.Log;
import android.view.animation.LinearInterpolator;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Replays the home-to-overview action row fade on the app-to-overview gesture.
 *
 * <p>From home, NoButtonNavbarToOverviewTouchController starts an atomic NORMAL to OVERVIEW
 * state animation (380 ms with gesture navigation) at motion pause, and
 * RecentsViewStateController.setAlphas() fades the action row and Clear All linearly over it.
 * From an app, BACKGROUND_APP keeps both visibility alphas at 0, the fullscreen alpha only opens
 * in the last 10% of the card shrink, and the gesture controller's end action applies OVERVIEW
 * without animation, so the buttons snap in. Pixel 907's 120 ms animateActionsViewIn() then
 * animates from 1 to 1. Here the same linear fade starts on the same trigger (motion pause),
 * together with the two things home also changes at that moment: the overview scrim tint
 * (only tinted at release on the app path) and the row's enabled state (DISABLED_SCROLLING
 * keeps the text in disabled colours until the card settles).
 */
final class PhoneOverviewActions {
    private static final String LAUNCHER = "com.android.launcher3.";
    private static final String TAG = "PixelOSOverviewActions";
    /** OverviewState.getTransitionDuration() with gesture navigation on Pixel Launcher 907. */
    private static final long FADE_MS = 380;
    private static final long HIDE_MS = 150;
    private static final long HOLD_ENABLED_MS = 600;
    private static final LinearInterpolator LINEAR = new LinearInterpolator();

    private final Method updateAlpha, setClearAllAlpha, getVisibility, getFullscreen;
    private final Method getContainer, getProfile;
    private final Field actions, clearAll, fullscreenProgress, profileProperties, phone, landscape;
    private final Method getScrimView, getScrimColor, setViewEnabled;
    private final Field disabledFlags, updateCallback, floatValue;
    private static final java.util.function.Consumer<Object> NO_UPDATE = v -> { };
    private java.lang.ref.WeakReference<android.view.View> cachedRow, cachedSelect;
    private final android.util.Property<Object, Object> scrimColors;
    private final android.animation.TypeEvaluator<Object> scrimEvaluator;
    private static final android.view.animation.OvershootInterpolator OVERSHOOT_1_2 =
            new android.view.animation.OvershootInterpolator(1.2f);
    private final Object overviewState, backgroundState, noAnimSetter, recentsTarget;
    private final XposedInterface api;
    private Fade current;
    private HeldEnabled held;

    /**
     * After a card launch the next gesture still has DISABLED_NO_THUMBNAIL (4) set when the fade
     * ends; Launcher clears it a frame or two later. Applying the native rule in between turns the
     * text grey for one frame. Keep the buttons enabled until the flags clear, or for at most
     * {@link #HOLD_ENABLED_MS} so a genuinely disabled row still ends up disabled.
     */
    private final class HeldEnabled implements Runnable {
        final android.view.View actionsView, selectButton;

        HeldEnabled(android.view.View actionsView, android.view.View selectButton) {
            this.actionsView = actionsView;
            this.selectButton = selectButton;
            actionsView.postDelayed(this, HOLD_ENABLED_MS);
        }

        void onNativeUpdate() throws ReflectiveOperationException {
            if (disabledFlags.getInt(actionsView) == 0) {
                clear(); // Native just enabled everything itself.
            } else {
                setViewEnabled.invoke(null, actionsView, true);
                if (selectButton != null) setViewEnabled.invoke(null, selectButton, true);
            }
        }

        @Override public void run() {
            if (held != this) return;
            held = null;
            try {
                applyNativeEnabled(actionsView, selectButton);
            } catch (ReflectiveOperationException e) {
                api.log(Log.WARN, TAG, "Overview actions enabled state", e);
            }
        }

        void clear() {
            if (held == this) held = null;
            actionsView.removeCallbacks(this);
        }
    }

    /** The native rules: the row ignores ROTATED (2); Pixel's Select button needs all clear. */
    private void applyNativeEnabled(Object actionsView, android.view.View selectButton)
            throws ReflectiveOperationException {
        int flags = disabledFlags.getInt(actionsView);
        setViewEnabled.invoke(null, actionsView, (flags & ~2) == 0);
        if (selectButton != null) setViewEnabled.invoke(null, selectButton, flags == 0);
    }

    private PhoneOverviewActions(XposedInterface api, ClassLoader loader)
            throws ReflectiveOperationException {
        this.api = api;
        Class<?> recents = Motion.load("com.android.quickstep.views.RecentsView", loader);
        getContainer = Motion.method(recents, "getContainer");
        getProfile = Motion.load("com.android.quickstep.views.RecentsViewContainer", loader)
                .getMethod("getDeviceProfile");
        profileProperties = Motion.field(
                Motion.load(LAUNCHER + "DeviceProfile", loader), "mDeviceProperties");
        phone = Motion.field(profileProperties.getType(), "isPhone");
        landscape = Motion.field(profileProperties.getType(), "isLandscape");
        actions = Motion.field(recents, "mActionsView");
        clearAll = Motion.field(recents, "mClearAllButton");
        fullscreenProgress = Motion.field(recents, "mFullscreenProgress");
        getVisibility = Motion.method(actions.getType(), "getVisibilityAlpha");
        getFullscreen = Motion.method(actions.getType(), "getFullscreenAlpha");
        setClearAllAlpha = Motion.method(clearAll.getType(), "setVisibilityAlpha", float.class);
        Class<?> animatedFloat = Motion.load(LAUNCHER + "anim.AnimatedFloat", loader);
        updateAlpha = Motion.method(animatedFloat, "updateValue", float.class);
        disabledFlags = Motion.field(actions.getType(), "mDisabledFlags");
        updateCallback = Motion.field(animatedFloat, "mUpdateCallback");
        floatValue = Motion.field(animatedFloat, "value");
        setViewEnabled = Motion.method(Motion.load("com.android.quickstep.util.LayoutUtils", loader),
                "setViewEnabled", android.view.View.class, boolean.class);
        Class<?> state = Motion.load(LAUNCHER + "LauncherState", loader);
        overviewState = Motion.field(state, "OVERVIEW").get(null);
        backgroundState = Motion.field(state, "BACKGROUND_APP").get(null);
        noAnimSetter = Motion.field(Motion.load(LAUNCHER + "anim.PropertySetter", loader),
                "NO_ANIM_PROPERTY_SETTER").get(null);
        Class<?> target = Motion.load("com.android.quickstep.GestureState$GestureEndTarget", loader);
        recentsTarget = Motion.field(target, "RECENTS").get(null);
        getScrimView = Motion.load("com.android.quickstep.views.RecentsViewContainer", loader)
                .getMethod("getScrimView");
        getScrimColor = Motion.method(state, "getWorkspaceScrimColor", Motion.load(LAUNCHER + "Launcher", loader));
        @SuppressWarnings("unchecked")
        android.util.Property<Object, Object> colors = (android.util.Property<Object, Object>)
                Motion.field(Motion.load(LAUNCHER + "LauncherAnimUtils", loader), "SCRIM_COLORS").get(null);
        scrimColors = colors;
        @SuppressWarnings("unchecked")
        android.animation.TypeEvaluator<Object> evaluator = (android.animation.TypeEvaluator<Object>)
                Motion.field(Motion.load(LAUNCHER + "views.ScrimColorsEvaluator", loader), "INSTANCE").get(null);
        scrimEvaluator = evaluator;
    }
    static void install(XposedInterface api, ClassLoader loader) throws ReflectiveOperationException {
        PhoneOverviewActions self = new PhoneOverviewActions(api, loader);
        Class<?> recents = Motion.load("com.android.quickstep.views.RecentsView", loader);
        Class<?> target = self.recentsTarget.getClass();
        Class<?> handler = Motion.load("com.android.quickstep.AbsSwipeUpHandler", loader);
        Class<?> pauseListener = Motion.load("com.android.quickstep.AbsSwipeUpHandler$2", loader);
        Class<?> stateController = Motion.load(LAUNCHER + "uioverrides.RecentsViewStateController", loader);
        Method gestureStart = Motion.method(recents, "onGestureAnimationStart",
                Motion.load("com.android.wm.shell.shared.GroupedTaskInfo", loader));
        Method gestureEnd = Motion.method(recents, "onGestureAnimationEnd");
        Method animateIn = Motion.method(recents, "animateActionsViewIn");
        Method prepareEnd = Motion.method(recents, "onPrepareGestureEndAnimation",
                android.animation.AnimatorSet.class, target,
                Motion.load("[Lcom.android.quickstep.RemoteTargetGluer$RemoteTargetHandle;", loader),
                boolean.class);
        Method pauseChanged = Motion.method(pauseListener, "onMotionPauseChanged", boolean.class);
        Field listenerOwner = Motion.field(pauseListener, "this$0");
        Field handlerRecents = Motion.field(handler, "mRecentsView");
        Method setAlphas = Motion.method(stateController, "setAlphas",
                Motion.load(LAUNCHER + "LauncherState", loader),
                Motion.load(LAUNCHER + "anim.PropertySetter", loader),
                Motion.load(LAUNCHER + "states.StateAnimationConfig", loader));

        LauncherHooks.hook(gestureStart, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable() || !Motion.onUiThread()) return;
                if (self.current != null) self.current.release();
                if (self.isPhonePortrait(call.thisObject)) self.current = self.new Fade(call.thisObject);
            }
        });
        LauncherHooks.hook(pauseChanged, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                Fade fade = self.current;
                if (fade == null || fade.endTargetKnown) return;
                Object owner = listenerOwner.get(call.thisObject);
                if (owner == null || handlerRecents.get(owner) != fade.recents) return;
                boolean paused = (Boolean) call.args[0];
                fade.animateTo(paused ? 1f : 0f, paused ? FADE_MS : HIDE_MS);
            }
        });
        LauncherHooks.hook(prepareEnd, new LauncherHooks.Callback() {
            @Override protected void before(Call call) throws Throwable {
                Fade fade = self.current;
                if (fade == null || fade.recents != call.thisObject) return;
                fade.endTargetKnown = true;
                boolean toRecents = call.args[1] == self.recentsTarget;
                if (toRecents) fade.handOffScrim();
                // Continue the pause fade from wherever it is; a slow release to overview
                // without a detected pause starts it here.
                fade.animateTo(toRecents ? 1f : 0f, toRecents ? FADE_MS : HIDE_MS);
            }
        });
        LauncherHooks.hook(animateIn, new LauncherHooks.Callback() {
            @Override protected void before(Call call) throws Throwable {
                Fade fade = self.current;
                // The native 120 ms ObjectAnimator would restart the row from its current alpha.
                if (fade != null && fade.recents == call.thisObject) call.setResult(null);
            }
        });
        LauncherHooks.hook(gestureEnd, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                Fade fade = self.current;
                if (fade == null || fade.recents != call.thisObject) return;
                fade.gestureEnded = true;
                if (!fade.endTargetKnown) fade.release();
                else fade.releaseIfSettled();
            }
        });
        LauncherHooks.hook(setAlphas, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                Fade fade = self.current;
                Object state = call.args[0];
                if (fade == null) return;
                // BACKGROUND_APP at gesture start and the controller's non-animated OVERVIEW at
                // gesture end would snap the row to 0 or 1 mid-fade; keep the fade's value.
                if (state == self.backgroundState
                        || (state == self.overviewState && call.args[1] == self.noAnimSetter)) {
                    fade.apply();
                } else {
                    fade.release(); // Any other state change owns the alphas again.
                }
            }
        });

        // Pixel's NexusOverviewActionsView override runs after the base method and disables the
        // Select button again (it requires all flags clear), so hook the most-derived override.
        Class<?> actionsClass = self.actions.getType();
        try {
            actionsClass = Motion.load(
                    "com.google.android.apps.nexuslauncher.overview.NexusOverviewActionsView", loader);
        } catch (ClassNotFoundException ignored) {
            // AOSP-style launchers use OverviewActionsView itself.
        }
        Method updateDisabled = Motion.method(actionsClass, "updateDisabledFlags",
                int.class, boolean.class);
        LauncherHooks.hook(updateDisabled, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                Fade fade = self.current;
                if (fade != null && fade.forcedEnabled && fade.actionsView == call.thisObject) {
                    fade.forceEnabled();
                } else if (self.held != null && self.held.actionsView == call.thisObject) {
                    self.held.onNativeUpdate();
                }
            }
        });
        deoptimizeAll(api, recents, "onPageBeginTransition");
        deoptimizeAll(api, recents, "onPageEndTransition");

        // Callers that may inline a hooked callee (deoptimizing the hooked method itself is
        // unnecessary). gestureEnd inlines the private animateActionsViewIn().
        api.deoptimize(gestureEnd);
        deoptimizeAll(api, Motion.load("com.android.quickstep.views.LauncherRecentsView", loader),
                "onGestureAnimationEnd");
        deoptimizeAll(api, stateController, "setState");
        deoptimizeAll(api, stateController, "setStateWithAnimation");
        deoptimizeAll(api, handler, "animateToProgressInternal");
        deoptimizeAll(api, Motion.load("com.android.quickstep.util.MotionPauseDetector", loader),
                "updatePaused");
        api.log(Log.INFO, TAG, "Phone overview actions: home-matched " + FADE_MS
                + " ms fade from motion pause ready");
    }

    private static void deoptimizeAll(XposedInterface api, Class<?> type, String name) {
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(name)) api.deoptimize(method);
        }
    }

    /** Resource lookup by name once per action row, not on every gesture's first frame. */
    private android.view.View selectButtonOf(android.view.View row) {
        if (cachedRow != null && cachedRow.get() == row) {
            return cachedSelect == null ? null : cachedSelect.get();
        }
        int id = row.getResources().getIdentifier("action_select", "id", row.getContext().getPackageName());
        android.view.View select = id == 0 ? null : row.findViewById(id);
        cachedRow = new java.lang.ref.WeakReference<>(row);
        cachedSelect = select == null ? null : new java.lang.ref.WeakReference<>(select);
        return select;
    }

    private boolean isPhonePortrait(Object recentsView) throws ReflectiveOperationException {
        Object container = getContainer.invoke(recentsView);
        if (container == null) return false;
        Object profile = getProfile.invoke(container);
        if (profile == null) return false;
        Object device = profileProperties.get(profile);
        return phone.getBoolean(device) && !landscape.getBoolean(device);
    }

    /** One app-origin gesture; all calls arrive on the Launcher UI thread. */
    private final class Fade implements android.view.View.OnAttachStateChangeListener {
        final Object recents, visibility, fullscreen, clearAllButton, actionsView;
        // DISABLED_SCROLLING (and similar) stays set until the card settles, so the row would
        // fade in with disabled text colours and turn dark at release. From home it is enabled.
        boolean forcedEnabled;
        android.view.View selectButton;
        boolean endTargetKnown, gestureEnded;
        float value, target;
        ValueAnimator animator;
        // The home path tints the scrim in the same state animation as the buttons; the app path
        // only tints it at release (BaseContainerInterface parallel RECENTS animation).
        Object scrimView, scrimFrom, scrimTo;
        boolean scrimOwned;
        // Native rewrites fullscreenAlpha every frame of the card shrink; muting its update
        // callback keeps those writes from reaching the MultiValueAlpha (and toggling the row's
        // visibility) without a per-frame hook. Restored on release.
        Object fullscreenCallback;

        Fade(Object recents) throws ReflectiveOperationException {
            this.recents = recents;
            if (held != null) held.clear();
            actionsView = actions.get(recents);
            visibility = getVisibility.invoke(actionsView);
            selectButton = selectButtonOf((android.view.View) actionsView);
            fullscreen = getFullscreen.invoke(actionsView);
            clearAllButton = clearAll.get(recents);
            try {
                Object container = getContainer.invoke(recents);
                scrimView = getScrimView.invoke(container);
                scrimTo = getScrimColor.invoke(overviewState, container);
                scrimFrom = scrimView == null ? null : scrimColors.get(scrimView);
                scrimOwned = scrimView != null && scrimFrom != null && scrimTo != null;
            } catch (ReflectiveOperationException | RuntimeException e) {
                api.log(Log.WARN, TAG, "Overview scrim unavailable", e);
            }
            apply();
            updateAlpha.invoke(fullscreen, 1f);
            // Last step, so a failure above cannot leave the channel muted without an owner.
            fullscreenCallback = updateCallback.get(fullscreen);
            updateCallback.set(fullscreen, NO_UPDATE);
            ((android.view.View) recents).addOnAttachStateChangeListener(this);
        }

        @Override public void onViewAttachedToWindow(android.view.View v) {}

        /** A gesture interrupted by Launcher recreation must not keep the old views. */
        @Override public void onViewDetachedFromWindow(android.view.View v) {
            release();
        }

        void animateTo(float to, long fullRangeMs) throws ReflectiveOperationException {
            if (to == target && (animator != null || value == to)) return;
            target = to;
            if (to > 0f && !forcedEnabled) {
                forcedEnabled = true;
                forceEnabled();
            }
            stopAnimator();
            float from = value;
            long ms = Math.round(fullRangeMs * Math.abs(to - from));
            if (ms <= 0) {
                value = to;
                apply();
                applyScrim();
                releaseIfSettled();
                return;
            }
            ValueAnimator fade = ValueAnimator.ofFloat(from, to);
            fade.setDuration(ms);
            fade.setInterpolator(LINEAR);
            fade.addUpdateListener(a -> {
                value = (Float) a.getAnimatedValue();
                applySafely();
                applyScrim();
            });
            fade.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    if (animator != a) return;
                    animator = null;
                    value = target;
                    applySafely();
                    applyScrim();
                    try {
                        releaseIfSettled();
                    } catch (ReflectiveOperationException e) {
                        api.log(Log.WARN, TAG, "Overview actions release", e);
                    }
                }
            });
            animator = fade;
            fade.start();
        }

        /** Home NORMAL to OVERVIEW scrim curve: OVERSHOOT_1_2 clamped at 1 over the same fade. */
        private void applyScrim() {
            if (!scrimOwned) return;
            float t = Math.max(0f, Math.min(1f, value));
            scrimColors.set(scrimView, scrimEvaluator.evaluate(
                    Math.min(1f, OVERSHOOT_1_2.getInterpolation(t)), scrimFrom, scrimTo));
        }

        /** Native animates the scrim from its current colors once RECENTS is the end target. */
        void handOffScrim() {
            scrimOwned = false;
        }

        void forceEnabled() throws ReflectiveOperationException {
            setViewEnabled.invoke(null, actionsView, true);
            if (selectButton != null) setViewEnabled.invoke(null, selectButton, true);
        }

        void apply() throws ReflectiveOperationException {
            updateAlpha.invoke(visibility, value);
            if (clearAllButton != null) setClearAllAlpha.invoke(clearAllButton, value);
        }

        private void applySafely() {
            try {
                apply();
            } catch (ReflectiveOperationException e) {
                api.log(Log.WARN, TAG, "Overview actions fade", e);
                release();
            }
        }

        void releaseIfSettled() throws ReflectiveOperationException {
            if (gestureEnded && animator == null) release();
        }

        /** Stops owning the alphas and puts the native fullscreen mask back. */
        void release() {
            if (current != this) return;
            current = null;
            stopAnimator();
            try {
                if (forcedEnabled) {
                    forcedEnabled = false;
                    int flags = disabledFlags.getInt(actionsView);
                    if (flags == 0 || value == 0f) {
                        applyNativeEnabled(actionsView, selectButton);
                    } else {
                        held = new HeldEnabled((android.view.View) actionsView, selectButton);
                    }
                }
                // Put the native callback back and push the native value once
                // (RecentsView.setFullscreenProgress maps progress 0..0.1 to alpha 1..0).
                float p = fullscreenProgress.getFloat(recents);
                float alpha = Math.max(0f, Math.min(1f, 1f - p / 0.1f));
                if (fullscreenCallback != null) updateCallback.set(fullscreen, fullscreenCallback);
                floatValue.setFloat(fullscreen, alpha);
                @SuppressWarnings("unchecked")
                java.util.function.Consumer<Object> callback =
                        (java.util.function.Consumer<Object>) fullscreenCallback;
                if (callback != null) callback.accept(alpha);
            } catch (ReflectiveOperationException e) {
                api.log(Log.WARN, TAG, "Overview actions restore", e);
            }
            ((android.view.View) recents).removeOnAttachStateChangeListener(this);
        }

        private void stopAnimator() {
            ValueAnimator running = animator;
            animator = null; // onAnimationEnd ignores animators that are no longer current
            if (running != null) running.cancel();
        }
    }
}
