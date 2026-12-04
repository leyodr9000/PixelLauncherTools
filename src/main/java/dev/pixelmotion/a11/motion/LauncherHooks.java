package dev.pixelmotion.a11.motion;

import android.util.Log;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/** Runs the animation callbacks around a single libxposed interceptor. */
final class LauncherHooks {
    private static final String TAG = "PixelMotionLauncher";
    private static XposedInterface api;

    private LauncherHooks() {}

    static void initialize(XposedInterface framework) {
        api = framework;
    }

    static void hook(Executable target, Callback callback) {
        api.hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH)
                .intercept(chain -> intercept(chain, callback));
    }

    static Object invokeOriginal(Method target, Object receiver, Object[] args)
            throws ReflectiveOperationException {
        return api.getInvoker(target).setType(XposedInterface.Invoker.Type.ORIGIN)
                .invoke(receiver, args);
    }

    private static Object intercept(XposedInterface.Chain chain, Callback callback) throws Throwable {
        Callback.Call call = new Callback.Call(chain);
        try {
            callback.before(call);
        } catch (Throwable error) {
            call.result = null;
            call.skipOriginal = false;
            api.log(Log.ERROR, TAG, "Before callback failed for " + chain.getExecutable(), error);
        }

        if (!call.skipOriginal) {
            try {
                call.result = call.args.length == 0 ? chain.proceed() : chain.proceed(call.args);
            } catch (Throwable error) {
                call.failure = error;
            }
        }

        Object result = call.result;
        Throwable failure = call.failure;
        try {
            callback.after(call);
            result = call.result;
            failure = call.failure;
        } catch (Throwable error) {
            api.log(Log.ERROR, TAG, "After callback failed for " + chain.getExecutable(), error);
        }

        if (failure != null) throw failure;
        return result;
    }

    abstract static class Callback {
        protected void before(Call call) throws Throwable {}
        protected void after(Call call) throws Throwable {}

        static final class Call {
            private static final Object[] NO_ARGS = new Object[0];
            final Object thisObject;
            final Object[] args;
            private Object result;
            private Throwable failure;
            private boolean skipOriginal;
            private Map<String, Object> extras;

            private Call(XposedInterface.Chain chain) {
                thisObject = chain.getThisObject();
                var arguments = chain.getArgs();
                args = arguments.isEmpty() ? NO_ARGS : arguments.toArray();
            }

            Object getResult() { return result; }
            boolean hasThrowable() { return failure != null; }

            void setResult(Object value) {
                result = value;
                failure = null;
                skipOriginal = true;
            }

            Object getObjectExtra(String key) {
                return extras == null ? null : extras.get(key);
            }

            void setObjectExtra(String key, Object value) {
                if (extras == null) extras = new HashMap<>();
                extras.put(key, value);
            }
        }
    }
}
