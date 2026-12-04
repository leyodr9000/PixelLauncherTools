package dev.pixelmotion.a11.motion;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import io.github.libxposed.api.XposedInterface;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Scales the native taskbar at draw time, or hides only its background paint. */
final class PhoneTaskbarStyle {
    static final class NativeScale {
        private final Class<?> dragLayer;
        private final Method isTransient;
        private final Field transientBounds, contextLayer;
        private final Class<?> launcherUi;
        private final Field controllers, ui, launcherState, stateControllers, iconAlignment, alignmentValue;
        private final RecentsDock.PhoneTaskbarLayout layout;
        private final float requestedScale;
        private final Matrix matrix = new Matrix();

        NativeScale(ClassLoader loader, RecentsDock.PhoneTaskbarLayout layout, int size)
                throws ReflectiveOperationException {
            this.layout = layout;
            requestedScale = size / 100f;
            dragLayer = Motion.load("com.android.launcher3.taskbar.TaskbarDragLayer", loader);
            var context = Motion.load("com.android.launcher3.taskbar.TaskbarActivityContext", loader);
            isTransient = Motion.method(context, "isTransientTaskbar$1");
            transientBounds = Motion.field(context, "mTransientTaskbarBounds");
            contextLayer = Motion.field(context, "mDragLayer");
            controllers = Motion.field(context, "mControllers");
            ui = Motion.field(controllers.getType(), "uiController");
            launcherUi = Motion.load("com.android.launcher3.taskbar.LauncherTaskbarUIController", loader);
            launcherState = Motion.field(launcherUi, "mTaskbarLauncherStateController");
            stateControllers = Motion.field(launcherState.getType(), "mControllers");
            iconAlignment = Motion.field(launcherState.getType(), "mIconAlignment");
            alignmentValue = Motion.field(iconAlignment.getType(), "value");
        }

        float scaleFor(View layer) throws ReflectiveOperationException {
            Object context = layer.getContext();
            if (!applies(context)) return 1f;
            Object holder = controllers.get(context);
            Object controller = holder == null ? null : ui.get(holder);
            float progress = 0f;
            if (launcherUi.isInstance(controller)) {
                Object state = launcherState.get(controller);
                if (state != null) progress = alignmentValue.getFloat(iconAlignment.get(state));
            }
            return scaleAtAlignment(fittedScale(layer), progress);
        }

        private float fittedScale(View layer) throws IllegalAccessException {
            Object context = layer.getContext();
            Rect bounds = (Rect) transientBounds.get(context);
            float pivot = layer.getWidth() / 2f;
            if (pivot <= 0f || bounds == null || bounds.isEmpty()) return requestedScale;
            float extent = Math.max(pivot - bounds.left, bounds.right - pivot);
            float padding = Math.min(6f * layer.getResources().getDisplayMetrics().density, pivot / 4f);
            return Math.min(requestedScale, (pivot - padding) / extent);
        }

        static float scaleAtAlignment(float scale, float progress) {
            float fraction = Math.max(0f, Math.min(1f, progress));
            return fraction == 1f ? 1f : scale + (1f - scale) * fraction;
        }

        private boolean applies(Object context) throws ReflectiveOperationException {
            return layout.phoneProperties(context) != null && Boolean.TRUE.equals(isTransient.invoke(context));
        }

        void unscaleHotseatTarget(Object owner, RectF target, int[] location)
                throws ReflectiveOperationException {
            if (!(contextLayer.get(owner) instanceof View layer)) return;
            float scale = scaleFor(layer);
            if (scale == 1f) return;
            layer.getLocationOnScreen(location);
            matrix.setScale(1f / scale, 1f / scale, location[0] + layer.getWidth() / 2f,
                    location[1] + layer.getHeight());
            matrix.mapRect(target);
        }

        float drawnScreenX(Object owner, float x, int[] location) throws ReflectiveOperationException {
            if (!(contextLayer.get(owner) instanceof View layer)) return x;
            float scale = scaleFor(layer);
            if (scale == 1f) return x;
            layer.getLocationOnScreen(location);
            float pivot = location[0] + layer.getWidth() / 2f;
            return pivot + (x - pivot) * scale;
        }

        void install(ClassLoader loader, boolean scaleContentInsets) throws ReflectiveOperationException {
            var draw = Motion.method(dragLayer, "dispatchDraw", Canvas.class);
            var dispatch = Motion.method(dragLayer.getSuperclass(), "dispatchTouchEvent", MotionEvent.class);
            var renderer = Motion.field(dragLayer, "mBackgroundRenderer");
            var pillBounds = Motion.field(renderer.getType(), "lastDrawnTransientRect");
            var insetsListener = Motion.load(dragLayer.getName() + "$$ExternalSyntheticLambda0", loader);
            var insetsLayer = Motion.field(insetsListener, "a");
            var insetsInfo = Motion.load("android.view.ViewTreeObserver$InternalInsetsInfo", loader);
            var computeInsets = Motion.method(insetsListener, "onComputeInternalInsets", insetsInfo);
            var contextInHolder = Motion.field(controllers.getType(), "taskbarActivityContext");
            var alignmentChanged = Motion.method(launcherState.getType(), "onIconAlignmentRatioChanged");
            if (scaleContentInsets) installContentHeightScale(loader);

            LauncherHooks.hook(alignmentChanged, new LauncherHooks.Callback() {
                @Override protected void after(Call call) throws Throwable {
                    if (call.hasThrowable()) return;
                    Object holder = stateControllers.get(call.thisObject);
                    Object context = holder == null ? null : contextInHolder.get(holder);
                    if (applies(context) && contextLayer.get(context) instanceof View layer) layer.invalidate();
                }
            });
            LauncherHooks.hook(draw, new LauncherHooks.Callback() {
                @Override protected void before(Call call) throws Throwable {
                    View layer = (View) call.thisObject;
                    float scale = scaleFor(layer);
                    if (scale == 1f) return;
                    Canvas canvas = (Canvas) call.args[0];
                    call.setObjectExtra("canvas", canvas.save());
                    canvas.scale(scale, scale, layer.getWidth() / 2f, layer.getHeight());
                }

                @Override protected void after(Call call) {
                    if (call.getObjectExtra("canvas") instanceof Integer saved) {
                        ((Canvas) call.args[0]).restoreToCount(saved);
                    }
                }
            });
            LauncherHooks.hook(dispatch, new LauncherHooks.Callback() {
                @Override protected void before(Call call) throws Throwable {
                    if (!dragLayer.isInstance(call.thisObject)) return;
                    View layer = (View) call.thisObject;
                    var original = (MotionEvent) call.args[0];
                    if (original.getActionMasked() == MotionEvent.ACTION_OUTSIDE) return;
                    float scale = scaleFor(layer);
                    if (scale == 1f) return;
                    float inverse = 1f / scale;
                    matrix.setScale(inverse, inverse, layer.getWidth() / 2f, layer.getHeight());
                    var event = MotionEvent.obtain(original);
                    call.setObjectExtra("scaledEvent", event);
                    event.transform(matrix);
                    call.args[0] = event;
                }

                @Override protected void after(Call call) {
                    if (call.getObjectExtra("scaledEvent") instanceof MotionEvent event) event.recycle();
                }
            });
            LauncherHooks.hook(computeInsets, new LauncherHooks.Callback() {
                @Override protected void before(Call call) throws Throwable {
                    View layer = (View) insetsLayer.get(call.thisObject);
                    if (layer == null) return;
                    float scale = scaleFor(layer);
                    if (scale == 1f) return;
                    Object background = renderer.get(layer);
                    if (background == null || !(pillBounds.get(background) instanceof RectF bounds)
                            || bounds.isEmpty()) return;
                    // The native inset callback uses this rectangle in Overview and unions
                    // the navigation button region separately.
                    call.setObjectExtra("bounds", bounds);
                    call.setObjectExtra("originalBounds", new RectF(bounds));
                    matrix.setScale(scale, scale, layer.getWidth() / 2f, layer.getHeight());
                    matrix.mapRect(bounds);
                }

                @Override protected void after(Call call) {
                    if (call.getObjectExtra("bounds") instanceof RectF bounds
                            && call.getObjectExtra("originalBounds") instanceof RectF original) bounds.set(original);
                }
            });
        }

        private void installContentHeightScale(ClassLoader loader) throws ReflectiveOperationException {
            var stash = Motion.load("com.android.launcher3.taskbar.TaskbarStashController", loader);
            var stashContext = Motion.field(stash, "mActivity");
            LauncherHooks.hook(Motion.method(stash, "getContentHeightToReportToApps"), new LauncherHooks.Callback() {
                @Override protected void after(Call call) throws Throwable {
                    if (call.hasThrowable()) return;
                    Object context = stashContext.get(call.thisObject);
                    if (applies(context) && contextLayer.get(context) instanceof View layer) {
                        call.setResult(Math.round((Integer) call.getResult() * fittedScale(layer)));
                    }
                }
            });
        }

        static float unscale(float coordinate, float pivot, float scale) {
            return pivot + (coordinate - pivot) / scale;
        }
    }

    static void installHideNavigationHandle(ClassLoader loader, RecentsDock.PhoneTaskbarLayout layout)
            throws ReflectiveOperationException {
        var handle = Motion.load("com.android.launcher3.taskbar.StashedHandleView", loader);
        var constructor = handle.getDeclaredConstructor(Context.class, AttributeSet.class, int.class, int.class);
        LauncherHooks.hook(constructor, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (!call.hasThrowable() && layout.phoneProperties(call.args[0]) != null) {
                    // Keep the native view alpha, dimensions and outline available to gesture logic.
                    ((View) call.thisObject).setTransitionAlpha(0f);
                }
            }
        });
    }

    static void removeNavigationInset(ClassLoader loader, RecentsDock.PhoneTaskbarLayout layout,
            XposedInterface api) throws ReflectiveOperationException {
        var controller = Motion.load("com.android.launcher3.taskbar.TaskbarInsetsController", loader);
        var provider = Motion.load("android.view.InsetsFrameProvider", loader);
        var context = Motion.field(controller, "context");
        var isTransient = Motion.method(context.getType(), "isTransientTaskbar$1");
        var set = Motion.method(controller, "setProviderInsets", provider, int.class, int.class);
        var type = provider.getMethod("getType");
        var size = provider.getMethod("setInsetsSize", Insets.class);
        LauncherHooks.hook(set, new LauncherHooks.Callback() {
            @Override protected void after(Call call) throws Throwable {
                if (call.hasThrowable()) return;
                int source = (Integer) type.invoke(call.args[0]);
                if (source != WindowInsets.Type.navigationBars() && source != WindowInsets.Type.tappableElement()) return;
                Object owner = context.get(call.thisObject);
                if (layout.phoneProperties(owner) != null && Boolean.TRUE.equals(isTransient.invoke(owner))) {
                    // Leave the native mandatory-system-gesture provider and taskbar profile intact.
                    size.invoke(call.args[0], Insets.NONE);
                }
            }
        });
        api.deoptimize(Motion.method(controller, "onTaskbarOrBubblebarWindowHeightOrInsetsChanged"));
    }

    static void installBackground(XposedInterface api, ClassLoader loader, RecentsDock.PhoneTaskbarLayout layout,
            boolean showBackground)
            throws ReflectiveOperationException {
        var renderer = Motion.load("com.android.launcher3.taskbar.TaskbarBackgroundRenderer", loader);
        Field context = Motion.field(renderer, "context");
        var isTransient = Motion.method(context.getType(), "isTransientTaskbar$1");
        var draw = Motion.method(renderer, "draw", Canvas.class);
        var originalDraw = api.getInvoker(draw).setType(XposedInterface.Invoker.Type.ORIGIN);
        api.hook(draw)
                .setPriority(XposedInterface.PRIORITY_HIGHEST)
                .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH)
                .intercept(chain -> {
                    Object taskbar = context.get(chain.getThisObject());
                    if (layout.phoneProperties(taskbar) == null
                            || !Boolean.TRUE.equals(isTransient.invoke(taskbar))) return chain.proceed();
                    Canvas canvas = (Canvas) chain.getArg(0);
                    if (showBackground) {
                        // Immersive navigation can clip this same renderer. Use Launcher’s paint
                        // before that clip, while leaving the separate navigation surface alone.
                        return originalDraw.invoke(chain.getThisObject(), canvas);
                    }
                    // Run the native geometry with an empty clip so hit bounds still update.
                    int saved = canvas.save();
                    try {
                        canvas.clipRect(0, 0, 0, 0);
                        return chain.proceed();
                    } finally {
                        canvas.restoreToCount(saved);
                    }
                });
        var layer = Motion.load("com.android.launcher3.taskbar.TaskbarDragLayer", loader);
        api.deoptimize(Motion.method(layer, "dispatchDraw", Canvas.class));
    }
}
