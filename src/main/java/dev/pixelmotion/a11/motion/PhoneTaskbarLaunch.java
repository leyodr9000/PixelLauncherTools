package dev.pixelmotion.a11.motion;

import android.graphics.Rect;
import android.util.Log;
import android.view.View;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

/** Single-app launch from the portrait phone taskbar or its All Apps overlay, Launcher 907. */
final class PhoneTaskbarLaunch {
    private static final String TAG = "PixelOSTaskbarLaunch";
    private final RecentsDock.PhoneTaskbarLayout layout;
    private final Field owner, interactor, pair, items, rv, key, id;
    private final Class<?> desktopCard;
    private final Method clickListener, resolved, desktop, desktopTasks, split, cardById, visible, expand, open;

    PhoneTaskbarLaunch(ClassLoader cl, RecentsDock.PhoneTaskbarLayout layout) throws ReflectiveOperationException {
        this.layout = layout;
        String prefix = "com.android.launcher3.taskbar.";
        var ctx = Motion.load(prefix + "TaskbarActivityContext", cl);
        // This is the result consumer of findLastActiveTasksAndRunCallback in the exact 907 APK.
        var callback = Motion.load(ctx.getName() + "$$ExternalSyntheticLambda29", cl);
        owner = Motion.field(callback, "a"); interactor = Motion.field(callback, "b");
        pair = Motion.field(callback, "c"); items = Motion.field(callback, "e");
        rv = Motion.field(interactor.getType(), "recentsView");
        var recents = rv.getType();
        var task = Motion.load("com.android.systemui.shared.recents.model.Task", cl);
        key = Motion.field(task, "key"); id = Motion.field(key.getType(), "id");
        var item = Motion.load("com.android.launcher3.model.data.ItemInfo", cl);
        clickListener = Motion.load(ctx.getName() + "$$ExternalSyntheticLambda0", cl).getMethod("onClick", View.class);
        resolved = callback.getDeclaredMethod("accept", Object.class);
        desktop = ctx.getMethod("isInDesktopMode"); desktopTasks = ctx.getMethod("isTaskbarShowingDesktopTasks");
        split = recents.getMethod("isSplitSelectionActive"); cardById = recents.getMethod("getTaskViewByTaskId", int.class);
        var card = cardById.getReturnType(); visible = recents.getMethod("isTaskViewVisible", card);
        desktopCard = Motion.load("com.android.quickstep.views.DesktopTaskView", cl);
        expand = card.getMethod("launchWithAnimation"); open = ctx.getMethod("startItemInfoActivity", task, item);
    }

    private boolean supported(Object ctx) throws ReflectiveOperationException {
        return Motion.onUiThread() && layout.phoneProperties(ctx) != null && !Boolean.TRUE.equals(desktop.invoke(ctx))
                && !Boolean.TRUE.equals(desktopTasks.invoke(ctx));
    }

    void install(XposedInterface api) {
        api.hook(resolved).intercept(chain -> {
            Object callback = chain.getThisObject(), ctx = owner.get(callback);
            if (pair.getBoolean(callback) || !supported(ctx) || !(items.get(callback) instanceof List<?> list)
                    || list.size() != 1 || !(chain.getArg(0) instanceof Object[] found) || found.length != 1)
                return chain.proceed();
            Object recents = rv.get(interactor.get(callback));
            if (recents == null || Boolean.TRUE.equals(split.invoke(recents))) return chain.proceed();
            Object task = found[0];
            if (task == null) return chain.proceed(); // Pixel has only the ordinary launch in this case.
            int taskId = id.getInt(key.get(task));
            View card = (View) cardById.invoke(recents, taskId);
            boolean useCard = card != null && !desktopCard.isInstance(card) && card.isShown()
                    && card.getWindowVisibility() == View.VISIBLE && card.getGlobalVisibleRect(new Rect())
                    && Boolean.TRUE.equals(visible.invoke(recents, card));
            // 907 queues a card launch AND falls through to startItemInfoActivity. Like crDroid,
            // consume the resolved result exactly once. The enclosing click still closes the
            // drawer/folder and applies the launcher's own stash policy and click logging.
            Log.d(TAG, "Resolved single task " + taskId + (useCard ? " -> card" : " -> activity"));
            try {
                if (useCard) expand.invoke(card);
                else open.invoke(ctx, task, list.get(0));
            } catch (InvocationTargetException error) {
                Log.w(TAG, "Task launch did not complete", error.getCause()); // do not issue a second launch
            }
            return null;
        });
        api.deoptimize(clickListener);
        api.log(Log.INFO, TAG, "Single-task card routing ready");
    }
}
