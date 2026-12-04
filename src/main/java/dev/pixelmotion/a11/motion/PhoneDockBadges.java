package dev.pixelmotion.a11.motion;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.view.View;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.WeakHashMap;

/** Draw the matched hotseat badge in its own cell coordinates before the window swap. */
final class PhoneDockBadges {
    private final WeakHashMap<View, Pair> pairs = new WeakHashMap<>();
    private final Method draw, bounds;
    PhoneDockBadges(Class<?> bubble, Method bounds) throws ReflectiveOperationException {
        this.bounds = bounds;
        draw = bubble.getDeclaredMethod("drawDotIfNecessary", Canvas.class);
        draw.setAccessible(true);
    }
    void install(XposedInterface api) throws ReflectiveOperationException {
        api.hook(draw).setPriority(10000).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
            View src = (View) chain.getThisObject();
            Pair p = pairs.get(src);
            Canvas dst = (Canvas) chain.getArg(0);
            View home = p == null || p.mix <= 0 ? null : p.home.get();
            if (home == null || !home.isAttachedToWindow() || !dst.isHardwareAccelerated()
                    || home.getTag() != p.homeTag || src.getTag() != p.srcTag) return chain.proceed();
            bounds.invoke(src, p.a); bounds.invoke(home, p.b);
            if (p.a.isEmpty() || p.b.isEmpty() || home.getWidth() <= 0 || home.getHeight() <= 0) return chain.proceed();
            // DotRenderer clamps to the current canvas clip. Recording in the *home cell*
            // avoids clamping it inward against the smaller taskbar icon a second time.
            p.node.setPosition(0, 0, home.getWidth(), home.getHeight());
            Canvas recording = p.node.beginRecording();
            try { draw.invoke(home, recording); } finally { p.node.endRecording(); }
            if (p.mix < 1) {
                int save = dst.saveLayerAlpha(null, Math.round(255 * (1f - p.mix)));
                try { chain.proceed(); } finally { dst.restoreToCount(save); }
            }
            p.node.setAlpha(p.mix);
            int save = dst.save();
            try {
                dst.translate(p.a.left, p.a.top);
                dst.scale((float) p.a.width()/p.b.width(), (float) p.a.height()/p.b.height());
                dst.translate(-p.b.left, -p.b.top);
                dst.drawRenderNode(p.node);
            } finally { dst.restoreToCount(save); }
            return null;
        });
        api.deoptimize(draw.getDeclaringClass().getDeclaredMethod("onDraw", Canvas.class));
    }
    void match(View src, View target, float mix) {
        Pair p = pairs.get(src);
        if (p == null || p.home.get() != target) { p = new Pair(target); pairs.put(src, p); }
        p.srcTag = src.getTag(); p.homeTag = target.getTag(); p.mix = mix;
        src.invalidate(); // View translations alone reuse the old display list.
    }
    void clear(View src) {
        Pair p = pairs.get(src);
        if (p != null && p.mix != 0f) { p.mix = 0f; src.invalidate(); }
    }
    private static final class Pair {
        final WeakReference<View> home;
        final RenderNode node = new RenderNode("PhoneDockBadge");
        final Rect a = new Rect(), b = new Rect();
        Object srcTag, homeTag;
        float mix;
        Pair(View target) { home = new WeakReference<>(target); }
    }
}
