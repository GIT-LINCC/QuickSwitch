package dev.codex.qsrecentscompat;

import android.app.Application;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.ContentResolver;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.lang.reflect.Array;
import java.util.function.Consumer;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public final class LegacyToastEntry implements IXposedHookLoadPackage {
    private static final String TAG = "QSRecentsCompat";
    private static final String DEFAULT_TARGET_PACKAGE = "app.lawnchair.play";
    private static final String LAWNCHAIR_APP_CLASS = "app.lawnchair.LawnchairApp";
    private static final String LAWNCHAIR_OVERVIEW_ACTIONS_CLASS =
            "app.lawnchair.overview.LawnchairOverviewActionsView";
    private static final String STOCK_PACKAGE = "com.zte.mifavor.launcher";
    private static final String SYSTEMUI_PACKAGE = "com.android.systemui";
    private static final String TARGET_ACTIVITY = "com.android.quickstep.RecentsActivity";
    private static final String TARGET_SERVICE = "com.android.quickstep.TouchInteractionService";
    private static final String QUICKSTEP_SERVICE_ACTION = "android.intent.action.QUICKSTEP_SERVICE";
    private static final int CONFIG_RECENTS_COMPONENT_ID = 0x010402ab;
    private static final String PERMISSION_MANAGE_TASKS = "android.permission.MANAGE_ACTIVITY_TASKS";
    private static final String PERMISSION_MANAGE_STACKS = "android.permission.MANAGE_ACTIVITY_STACKS";
    private static final String PERMISSION_INPUT_CONSUMER = "android.permission.INPUT_CONSUMER";
    private static final String PERMISSION_MONITOR_INPUT = "android.permission.MONITOR_INPUT";
    private static final String PERMISSION_READ_FRAME_BUFFER = "android.permission.READ_FRAME_BUFFER";
    private static final String PERMISSION_CONTROL_REMOTE_APP_TRANSITION_ANIMATIONS =
            "android.permission.CONTROL_REMOTE_APP_TRANSITION_ANIMATIONS";
    private static final String PERMISSION_CLOSE_SYSTEM_DIALOGS =
            "android.permission.BROADCAST_CLOSE_SYSTEM_DIALOGS";
    private static final String PERMISSION_START_TASKS_FROM_RECENTS =
            "android.permission.START_TASKS_FROM_RECENTS";
    private static final int MATCH_SYSTEM_ONLY = 0x00100000;
    private static final AtomicBoolean ATTACH_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean SETTINGS_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean RESOURCE_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean SYSTEM_SERVER_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean SYSTEMUI_BIND_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean SYSTEMUI_PM_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean SYSTEMUI_OVERVIEW_CONSTRUCTORS_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean SYSTEMUI_OVERVIEW_PATCH_SCHEDULED = new AtomicBoolean(false);
    private static final AtomicBoolean SYSTEMUI_OVERVIEW_METHODS_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean STOCK_LAUNCHER_HOOKED = new AtomicBoolean(false);
    private static final AtomicBoolean NOTIFIED = new AtomicBoolean(false);
    private static final ThreadLocal<Integer> RECENTS_DEVICE_STATE_IS_RECENTS_COUNT =
            new ThreadLocal<>();
    private static final ThreadLocal<Boolean> UID_LOOKUP_IN_PROGRESS =
            ThreadLocal.withInitial(() -> false);
    private static final ConcurrentHashMap<Integer, Boolean> UID_MATCH_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, Boolean> INPUT_CONSUMER_UID_MATCH_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Integer> PACKAGE_UID_CACHE = new ConcurrentHashMap<>();
    private static final Set<String> LOGGED_EVENTS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final AtomicReference<String> RESOLVED_TARGET_PACKAGE = new AtomicReference<>();

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        logInfo("legacy package loaded package=" + lpparam.packageName
                + " process=" + lpparam.processName
                + " uid=" + android.os.Process.myUid()
                + " loader=" + lpparam.classLoader);

        if (isSystemServerPackage(lpparam)) {
            hookSystemServer(lpparam.classLoader);
            return;
        }

        if (SYSTEMUI_PACKAGE.equals(lpparam.packageName)) {
            logInfo("installing SystemUI overview patch");
            hookRecentsConfigString(lpparam.packageName);
            hookSystemUiQuickstepBind(lpparam.classLoader);
            hookSystemUiPackageManagerResolve(lpparam.classLoader);
            hookSystemUiShellPermissionChecks(lpparam.classLoader);
            hookOverviewProxyServiceConstructors(lpparam.classLoader);
            scheduleSystemUiOverviewPatch(lpparam.classLoader);
        } else if (isRecentsConfigOwner(lpparam.packageName)) {
            hookRecentsConfigString(lpparam.packageName);
        }

        if (STOCK_PACKAGE.equals(lpparam.packageName)) {
            hookStockLauncherRecentsIntent(lpparam.classLoader);
        }

        if (!DEFAULT_TARGET_PACKAGE.equals(lpparam.packageName)) {
            return;
        }
        rememberTargetPackage(lpparam.packageName, "loaded-package");
        hookRecentsConfigString(lpparam.packageName);
        hookLawnchairActivityManagerWrapper(lpparam.classLoader);
        hookLawnchairGestureExclusionManager(lpparam.classLoader);
        hookLawnchairRecentsAnimationDeviceState(lpparam.classLoader);
        hookLawnchairRecentsAnimationController(lpparam.classLoader);
        hookLawnchairTaskbarInsetsCompat(lpparam.classLoader);
        hookLawnchairTaskbarConfigurationCompat(lpparam.classLoader);
        hookLawnchairInputMonitorCompat(lpparam.classLoader);
        hookLawnchairTouchInteractionService(lpparam.classLoader);
        hookSecureSettingsFallback();
        hookApplicationAttach(lpparam.packageName);
    }

    private void hookApplicationAttach(String loadedPackageName) {
        if (!ATTACH_HOOKED.compareAndSet(false, true)) {
            return;
        }

        try {
            XposedHelpers.findAndHookMethod(
                    Application.class,
                    "attach",
                    Context.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!(param.args[0] instanceof Context)) {
                                return;
                            }
                            notifyInjected((Context) param.args[0], loadedPackageName);
                        }
                    });
            logInfo("hooked Application.attach for package=" + loadedPackageName);
        } catch (Throwable t) {
            logError("hook Application.attach failed for package=" + loadedPackageName, t);
        }
    }

    private void hookStockLauncherRecentsIntent(ClassLoader loader) {
        if (!STOCK_LAUNCHER_HOOKED.compareAndSet(false, true)) {
            return;
        }

        try {
            Class<?> overviewObserver = XposedHelpers.findClass(
                    "com.android.quickstep.OverviewComponentObserver",
                    loader);
            XposedHelpers.findAndHookMethod(
                    overviewObserver,
                    "getOverviewIntent",
                    redirectReturnedIntentHook("OverviewComponentObserver.getOverviewIntent"));
            XposedHelpers.findAndHookMethod(
                    overviewObserver,
                    "getOverviewIntentIgnoreSysUiState",
                    redirectReturnedIntentHook(
                            "OverviewComponentObserver.getOverviewIntentIgnoreSysUiState"));

            Class<?> gestureState = XposedHelpers.findClass(
                    "com.android.quickstep.GestureState",
                    loader);
            XposedHelpers.findAndHookMethod(
                    gestureState,
                    "getOverviewIntent",
                    redirectReturnedIntentHook("GestureState.getOverviewIntent"));

            Class<?> taskAnimationManager = XposedHelpers.findClass(
                    "com.android.quickstep.TaskAnimationManager",
                    loader);
            Class<?> recentsAnimationListener = XposedHelpers.findClass(
                    "com.android.quickstep.RecentsAnimationCallbacks$RecentsAnimationListener",
                    loader);
            XposedHelpers.findAndHookMethod(
                    taskAnimationManager,
                    "preloadRecentsAnimation",
                    Intent.class,
                    redirectIntentArgHook("TaskAnimationManager.preloadRecentsAnimation", 0));
            XposedHelpers.findAndHookMethod(
                    taskAnimationManager,
                    "startRecentsAnimation",
                    gestureState,
                    Intent.class,
                    recentsAnimationListener,
                    redirectIntentArgHook("TaskAnimationManager.startRecentsAnimation", 1));

            Class<?> systemUiProxy = XposedHelpers.findClass(
                    "com.android.quickstep.SystemUiProxy",
                    loader);
            Class<?> sharedRecentsAnimationListener = XposedHelpers.findClass(
                    "com.android.systemui.shared.system.RecentsAnimationListener",
                    loader);
            XposedHelpers.findAndHookMethod(
                    systemUiProxy,
                    "startRecentsActivity",
                    Intent.class,
                    ActivityOptions.class,
                    sharedRecentsAnimationListener,
                    redirectIntentArgHook("SystemUiProxy.startRecentsActivity", 0));

            Class<?> activityManagerWrapper = XposedHelpers.findClass(
                    "com.android.systemui.shared.system.ActivityManagerWrapper",
                    loader);
            XposedHelpers.findAndHookMethod(
                    activityManagerWrapper,
                    "startRecentsActivity",
                    Intent.class,
                    long.class,
                    sharedRecentsAnimationListener,
                    redirectIntentArgHook("ActivityManagerWrapper.startRecentsActivity/3", 0));
            XposedHelpers.findAndHookMethod(
                    activityManagerWrapper,
                    "startRecentsActivity",
                    Intent.class,
                    long.class,
                    sharedRecentsAnimationListener,
                    Consumer.class,
                    Handler.class,
                    redirectIntentArgHook("ActivityManagerWrapper.startRecentsActivity/5", 0));

            logInfo("hooked stock launcher recents intent redirect for " + STOCK_PACKAGE);
        } catch (Throwable t) {
            STOCK_LAUNCHER_HOOKED.set(false);
            logError("hook stock launcher recents intent redirect failed", t);
        }
    }

    private XC_MethodHook redirectReturnedIntentHook(String source) {
        return new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.getResult() instanceof Intent) {
                    Intent redirected = redirectStockRecentsIntent((Intent) param.getResult(), source);
                    if (redirected != param.getResult()) {
                        param.setResult(redirected);
                    }
                }
            }
        };
    }

    private XC_MethodHook redirectIntentArgHook(String source, int argIndex) {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args != null
                        && param.args.length > argIndex
                        && param.args[argIndex] instanceof Intent) {
                    Intent redirected = redirectStockRecentsIntent((Intent) param.args[argIndex], source);
                    if (redirected != param.args[argIndex]) {
                        param.args[argIndex] = redirected;
                    }
                }
            }
        };
    }

    private Intent redirectStockRecentsIntent(Intent intent, String source) {
        if (intent == null) {
            return null;
        }
        ComponentName component = intent.getComponent();
        if (!isStockRecentsComponent(component)) {
            return intent;
        }
        Intent redirected = new Intent(intent);
        redirected.setComponent(targetComponent());
        logOnce("redirect-stock-recents-" + source,
                "redirect " + source + " "
                        + component.flattenToShortString() + " -> " + targetComponentText());
        return redirected;
    }

    private static boolean isStockRecentsComponent(ComponentName component) {
        return component != null
                && STOCK_PACKAGE.equals(component.getPackageName())
                && TARGET_ACTIVITY.equals(component.getClassName());
    }

    private void scheduleSystemUiOverviewPatch(ClassLoader reportedLoader) {
        if (!SYSTEMUI_OVERVIEW_PATCH_SCHEDULED.compareAndSet(false, true)) {
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(
                () -> patchSystemUiOverviewProxy(reportedLoader, "delayed-start"),
                2000L);
        new Handler(Looper.getMainLooper()).postDelayed(
                () -> patchSystemUiOverviewProxy(reportedLoader, "delayed-retry"),
                6000L);
        scheduleSystemUiOverviewPatchThread(reportedLoader, "thread-delayed-start", 2500L);
        scheduleSystemUiOverviewPatchThread(reportedLoader, "thread-delayed-retry", 7000L);
        logInfo("scheduled SystemUI OverviewProxyService patch");
    }

    private void scheduleSystemUiOverviewPatchThread(
            ClassLoader reportedLoader,
            String source,
            long delayMs) {
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(delayMs);
                patchSystemUiOverviewProxy(reportedLoader, source);
            } catch (Throwable t) {
                logOnce("systemui-overview-thread-failed-" + source,
                        "SystemUI OverviewProxyService thread patch failed source="
                                + source + " error=" + t);
            }
        }, "QSRecentsCompat-" + source);
        thread.setDaemon(true);
        thread.start();
    }

    private void patchSystemUiOverviewProxy(ClassLoader reportedLoader, String source) {
        for (ClassLoader loader : candidateLoaders(reportedLoader)) {
            try {
                Class<?> overviewClass = XposedHelpers.findClass(
                        "com.android.systemui.recents.OverviewProxyService",
                        loader);
                Object service = getSystemUiDependency(loader, overviewClass);
                hookOverviewProxyServiceMethods(overviewClass);
                if (service == null) {
                    logOnce("systemui-overview-null-" + source + "-" + loader,
                            "OverviewProxyService dependency is null source="
                                    + source + " loader=" + loader);
                    continue;
                }
                logOnce("systemui-overview-found-" + source,
                        "found OverviewProxyService instance source="
                                + source + " classLoader=" + service.getClass().getClassLoader());
                int changes = patchOverviewProxyServiceFields(service, source);
                if (changes > 0) {
                    invokeOverviewReconnect(service, source);
                } else {
                    logOnce("systemui-overview-reconnect-skipped-" + source,
                            "skip OverviewProxyService reconnect source="
                                    + source + " changes=0");
                }
                return;
            } catch (Throwable t) {
                logOnce("systemui-overview-patch-failed-" + source + "-" + loader,
                        "SystemUI OverviewProxyService patch failed source="
                                + source + " loader=" + loader + " error=" + t);
            }
        }
    }

    private Object getSystemUiDependency(ClassLoader loader, Class<?> dependencyClass) throws Exception {
        Class<?> dependency = XposedHelpers.findClass("com.android.systemui.Dependency", loader);
        Method get = dependency.getDeclaredMethod("get", Class.class);
        get.setAccessible(true);
        return get.invoke(null, dependencyClass);
    }

    private int patchOverviewProxyServiceFields(Object service, String source) {
        if (service == null) {
            return 0;
        }
        int changes = 0;
        StringBuilder seen = new StringBuilder();
        for (Field field : service.getClass().getDeclaredFields()) {
            try {
                field.setAccessible(true);
                Object value = field.get(service);
                if (value instanceof Intent) {
                    Intent intent = (Intent) value;
                    appendSeen(seen, field.getName() + "=" + describeIntent(intent));
                    Intent redirected = redirectQuickstepServiceIntent(
                            intent, "OverviewProxyService." + field.getName());
                    if (redirected != intent) {
                        field.set(service, redirected);
                        changes++;
                    }
                } else if (value instanceof ComponentName) {
                    ComponentName component = (ComponentName) value;
                    appendSeen(seen, field.getName() + "=" + component.flattenToShortString());
                    ComponentName redirected = redirectOverviewComponent(component);
                    if (redirected != component) {
                        field.set(service, redirected);
                        changes++;
                        logOnce("systemui-component-field-" + field.getName(),
                                "redirect OverviewProxyService field " + field.getName()
                                        + " " + component.flattenToShortString()
                                        + " -> " + redirected.flattenToShortString());
                    }
                }
            } catch (Throwable t) {
                logOnce("systemui-field-read-failed-" + field.getName(),
                        "read OverviewProxyService field " + field.getName() + " failed: " + t);
            }
        }
        logOnce("systemui-overview-fields-" + source,
                "OverviewProxyService fields source=" + source
                        + " changes=" + changes + " seen=" + seen);
        return changes;
    }

    private void hookOverviewProxyServiceMethods(Class<?> overviewClass) {
        if (!SYSTEMUI_OVERVIEW_METHODS_HOOKED.compareAndSet(false, true)) {
            return;
        }
        int hooked = 0;
        StringBuilder names = new StringBuilder();
        for (Method method : overviewClass.getDeclaredMethods()) {
            String name = method.getName();
            if (!isOverviewMethodWorthWatching(name)) {
                continue;
            }
            try {
                method.setAccessible(true);
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        patchOverviewProxyServiceFields(param.thisObject,
                                "before-" + method.getName());
                    }
                });
                hooked++;
                appendSeen(names, name + "/" + method.getParameterTypes().length);
            } catch (Throwable t) {
                logOnce("systemui-method-hook-failed-" + name,
                        "hook OverviewProxyService method " + name + " failed: " + t);
            }
        }
        logInfo("hooked OverviewProxyService watched methods count="
                + hooked + " methods=" + names);
    }

    private void hookOverviewProxyServiceConstructors(ClassLoader reportedLoader) {
        if (!hookOnceInProcess("systemui-overview-constructors")) {
            return;
        }

        for (ClassLoader loader : candidateLoaders(reportedLoader)) {
            try {
                Class<?> overviewClass = XposedHelpers.findClass(
                        "com.android.systemui.recents.OverviewProxyService",
                        loader);
                int hooked = 0;
                for (Constructor<?> constructor : overviewClass.getDeclaredConstructors()) {
                    constructor.setAccessible(true);
                    XposedBridge.hookMethod(constructor, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            patchOverviewProxyServiceFields(param.thisObject,
                                    "after-constructor");
                        }
                    });
                    hooked++;
                }
                logInfo("hooked OverviewProxyService constructors count=" + hooked);
                return;
            } catch (Throwable t) {
                logOnce("systemui-overview-constructor-hook-failed-" + loader,
                        "hook OverviewProxyService constructors failed loader="
                                + loader + " error=" + t);
            }
        }
    }

    private static boolean isOverviewMethodWorthWatching(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase();
        return lower.contains("connect")
                || lower.contains("launcher")
                || lower.contains("proxy")
                || lower.contains("user")
                || lower.contains("enabled")
                || lower.contains("service");
    }

    private void hookSystemUiShellPermissionChecks(ClassLoader reportedLoader) {
        if (!hookOnceInProcess("systemui-shell-permissions")) {
            return;
        }

        int hooked = 0;
        StringBuilder seen = new StringBuilder();
        for (ClassLoader loader : candidateLoaders(reportedLoader)) {
            hooked += hookContextPermissionMethods(
                    "android.app.ContextImpl",
                    loader,
                    "SystemUI.ContextImpl",
                    seen);
            hooked += hookContextPermissionMethods(
                    "android.content.ContextWrapper",
                    loader,
                    "SystemUI.ContextWrapper",
                    seen);
        }

        if (hooked > 0) {
            logInfo("hooked SystemUI shell permission checks count="
                    + hooked + " methods=" + seen);
        } else {
            logOnce("systemui-shell-permissions-no-hooks",
                    "no SystemUI shell permission hooks installed");
        }
    }

    private int hookContextPermissionMethods(
            String className,
            ClassLoader loader,
            String label,
            StringBuilder seen) {
        try {
            Class<?> contextClass = XposedHelpers.findClass(className, loader);
            int hooked = 0;
            for (Method method : contextClass.getDeclaredMethods()) {
                if (!isPermissionCheckMethod(method)) {
                    continue;
                }
                method.setAccessible(true);
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        String permission = String.valueOf(param.args[0]);
                        int uid = permissionMethodUid(method, param.args);
                        if (!isTaskPermission(permission) || !isTargetUid(uid)) {
                            return;
                        }
                        logOnce("systemui-shell-grant-" + uid + "-"
                                        + permission + "-" + method.getName(),
                                "allow context " + permission
                                        + " method=" + label + "." + method.getName()
                                        + " uid=" + uid);
                        if (method.getReturnType() == int.class) {
                            param.setResult(0);
                        } else {
                            param.setResult(null);
                        }
                    }
                });
                hooked++;
                appendSeen(seen, label + "." + method.getName()
                        + "/" + method.getParameterTypes().length);
            }
            return hooked;
        } catch (Throwable t) {
            logOnce("systemui-shell-permissions-hook-failed-" + label + "-" + loader,
                    "hook " + label + " permission methods failed loader="
                            + loader + " error=" + t);
            return 0;
        }
    }

    private static boolean isPermissionCheckMethod(Method method) {
        if (method.getParameterTypes().length == 0
                || method.getParameterTypes()[0] != String.class) {
            return false;
        }
        String name = method.getName();
        if (!"checkPermission".equals(name)
                && !"checkCallingPermission".equals(name)
                && !"checkCallingOrSelfPermission".equals(name)
                && !"enforcePermission".equals(name)
                && !"enforceCallingPermission".equals(name)
                && !"enforceCallingOrSelfPermission".equals(name)) {
            return false;
        }
        Class<?> returnType = method.getReturnType();
        return returnType == int.class || returnType == void.class;
    }

    private static int permissionMethodUid(Method method, Object[] args) {
        String name = method.getName();
        Class<?>[] parameterTypes = method.getParameterTypes();
        if (("checkPermission".equals(name) || "enforcePermission".equals(name))
                && parameterTypes.length >= 3
                && parameterTypes[2] == int.class
                && args.length >= 3
                && args[2] instanceof Integer) {
            return (Integer) args[2];
        }
        return Binder.getCallingUid();
    }

    private void invokeOverviewReconnect(Object service, String source) {
        StringBuilder invoked = new StringBuilder();
        String[] candidates = {
                "updateEnabledState",
                "startConnectionToCurrentUser",
                "internalConnectToCurrentUser",
                "connectToCurrentUser",
                "onUserChanged"
        };
        for (String name : candidates) {
            Method method = findNoArgMethod(service.getClass(), name);
            if (method == null) {
                continue;
            }
            try {
                method.setAccessible(true);
                method.invoke(service);
                appendSeen(invoked, name);
            } catch (Throwable t) {
                logOnce("systemui-invoke-failed-" + name,
                        "invoke OverviewProxyService." + name + " failed: " + t);
            }
        }
        logOnce("systemui-overview-invoked-" + source,
                "OverviewProxyService reconnect attempts source="
                        + source + " methods=" + invoked);
    }

    private static Method findNoArgMethod(Class<?> clazz, String name) {
        for (Method method : clazz.getDeclaredMethods()) {
            if (name.equals(method.getName()) && method.getParameterTypes().length == 0) {
                return method;
            }
        }
        return null;
    }

    private static ComponentName redirectOverviewComponent(ComponentName component) {
        if (isStockRecentsComponent(component)) {
            return targetComponent();
        }
        if (isTouchInteractionComponent(component)
                && STOCK_PACKAGE.equals(component.getPackageName())) {
            return targetServiceComponent();
        }
        return component;
    }

    private static void appendSeen(StringBuilder builder, String value) {
        if (builder.length() > 2800) {
            return;
        }
        if (builder.length() > 0) {
            builder.append("; ");
        }
        builder.append(value);
    }

    private void hookSystemUiQuickstepBind(ClassLoader loader) {
        if (!hookOnceInProcess("systemui-bind")) {
            return;
        }

        boolean hooked = false;
        hooked |= hookBindServiceAsUser("android.app.ContextImpl", loader);
        hooked |= hookBindServiceAsUser("android.content.ContextWrapper", loader);
        hooked |= hookBindService("android.app.ContextImpl", loader);
        hooked |= hookBindService("android.content.ContextWrapper", loader);

        if (hooked) {
            logInfo("hooked SystemUI quickstep bind redirect");
        } else {
            logOnce("systemui-bind-no-hooks", "no SystemUI bindService hooks installed");
        }
    }

    private boolean hookBindServiceAsUser(String className, ClassLoader loader) {
        try {
            Class<?> clazz = XposedHelpers.findClass(className, loader);
            int hooked = hookIntentFirstMethods(
                    clazz,
                    "bindServiceAsUser",
                    className + ".bindServiceAsUser");
            if (hooked == 0) {
                logOnce("bindServiceAsUser-no-overload-" + className,
                        "no Intent-first bindServiceAsUser overloads found in " + className);
            } else {
                logInfo("hooked " + className + ".bindServiceAsUser overloads=" + hooked);
            }
            return hooked > 0;
        } catch (Throwable t) {
            logOnce("bindServiceAsUser-hook-failed-" + className,
                    "hook " + className + ".bindServiceAsUser failed: " + t);
            return false;
        }
    }

    private boolean hookBindService(String className, ClassLoader loader) {
        try {
            Class<?> clazz = XposedHelpers.findClass(className, loader);
            int hooked = hookIntentFirstMethods(
                    clazz,
                    "bindService",
                    className + ".bindService");
            if (hooked == 0) {
                logOnce("bindService-no-overload-" + className,
                        "no Intent-first bindService overloads found in " + className);
            } else {
                logInfo("hooked " + className + ".bindService overloads=" + hooked);
            }
            return hooked > 0;
        } catch (Throwable t) {
            logOnce("bindService-hook-failed-" + className,
                    "hook " + className + ".bindService failed: " + t);
            return false;
        }
    }

    private int hookIntentFirstMethods(Class<?> clazz, String methodName, String sourcePrefix) {
        int hooked = 0;
        for (Method method : clazz.getDeclaredMethods()) {
            Class<?>[] parameterTypes = method.getParameterTypes();
            if (!methodName.equals(method.getName())
                    || parameterTypes.length == 0
                    || !Intent.class.isAssignableFrom(parameterTypes[0])) {
                continue;
            }
            try {
                method.setAccessible(true);
                XposedBridge.hookMethod(method, redirectQuickstepServiceHook(
                        sourcePrefix + "/" + parameterTypes.length, 0));
                hooked++;
            } catch (Throwable t) {
                logOnce("intent-first-hook-failed-" + sourcePrefix
                                + "-" + parameterTypes.length,
                        "hook " + sourcePrefix + " overload args="
                                + parameterTypes.length + " failed: " + t);
            }
        }
        return hooked;
    }

    private void hookSystemUiPackageManagerResolve(ClassLoader loader) {
        if (!hookOnceInProcess("systemui-pm-resolve")) {
            return;
        }

        boolean hooked = false;
        hooked |= hookResolveServiceMethods("android.app.ApplicationPackageManager", loader);
        hooked |= hookResolveServiceMethods("android.content.pm.PackageManager", loader);
        if (hooked) {
            logInfo("hooked SystemUI quickstep service resolver redirect");
        } else {
            logOnce("systemui-pm-no-hooks", "no SystemUI resolveService hooks installed");
        }
    }

    private boolean hookResolveServiceMethods(String className, ClassLoader loader) {
        try {
            Class<?> clazz = XposedHelpers.findClass(className, loader);
            int hooked = 0;
            for (Method method : clazz.getDeclaredMethods()) {
                Class<?>[] parameterTypes = method.getParameterTypes();
                if (!method.getName().startsWith("resolveService")
                        || parameterTypes.length == 0
                        || !Intent.class.isAssignableFrom(parameterTypes[0])) {
                    continue;
                }
                try {
                    method.setAccessible(true);
                    XposedBridge.hookMethod(method, redirectQuickstepResolveHook(
                            className + "." + method.getName() + "/" + parameterTypes.length));
                    hooked++;
                } catch (Throwable t) {
                    logOnce("resolveService-overload-hook-failed-" + className
                                    + "-" + method.getName() + "-" + parameterTypes.length,
                            "hook " + className + "." + method.getName()
                                    + " args=" + parameterTypes.length + " failed: " + t);
                }
            }
            if (hooked == 0) {
                logOnce("resolveService-no-overload-" + className,
                        "no Intent-first resolveService overloads found in " + className);
            } else {
                logInfo("hooked " + className + ".resolveService overloads=" + hooked);
            }
            return hooked > 0;
        } catch (Throwable t) {
            logOnce("resolveService-hook-failed-" + className,
                    "hook " + className + ".resolveService failed: " + t);
            return false;
        }
    }

    private XC_MethodHook redirectQuickstepResolveHook(String source) {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param.args == null
                        || param.args.length == 0
                        || !(param.args[0] instanceof Intent)) {
                    return;
                }
                Intent intent = (Intent) param.args[0];
                if (!isQuickstepServiceIntent(intent)) {
                    return;
                }
                Intent redirected = redirectQuickstepServiceIntent(intent, source);
                logOnce("systemui-resolve-seen-" + source + "-" + intentKey(intent),
                        "SystemUI resolve " + source + " intent=" + describeIntent(intent)
                                + " redirected=" + (redirected != intent));
                if (redirected != intent) {
                    param.args[0] = redirected;
                }
                clearSystemOnlyResolveFlag(param, source);
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.args == null
                        || param.args.length == 0
                        || !(param.args[0] instanceof Intent)
                        || !isQuickstepServiceIntent((Intent) param.args[0])) {
                    return;
                }
                logOnce("systemui-resolve-result-" + source,
                        "SystemUI resolve " + source + " result=" + param.getResult());
            }
        };
    }

    private void clearSystemOnlyResolveFlag(XC_MethodHook.MethodHookParam param, String source) {
        if (param.args == null || param.args.length < 2 || param.args[1] == null) {
            return;
        }

        Object flags = param.args[1];
        if (flags instanceof Integer) {
            int value = (Integer) flags;
            int updated = value & ~MATCH_SYSTEM_ONLY;
            if (updated != value) {
                param.args[1] = updated;
                logOnce("resolve-clear-system-only-" + source + "-" + value,
                        "SystemUI resolve " + source + " flags " + value + " -> " + updated);
            }
            return;
        }

        if (flags instanceof Long) {
            long value = (Long) flags;
            long updated = value & ~((long) MATCH_SYSTEM_ONLY);
            if (updated != value) {
                param.args[1] = updated;
                logOnce("resolve-clear-system-only-long-" + source + "-" + value,
                        "SystemUI resolve " + source + " flags " + value + " -> " + updated);
            }
            return;
        }

        if ("android.content.pm.PackageManager$ResolveInfoFlags".equals(flags.getClass().getName())) {
            try {
                Method getValue = flags.getClass().getMethod("getValue");
                long value = (Long) getValue.invoke(flags);
                long updated = value & ~((long) MATCH_SYSTEM_ONLY);
                if (updated != value) {
                    Method of = flags.getClass().getMethod("of", long.class);
                    param.args[1] = of.invoke(null, updated);
                    logOnce("resolve-clear-system-only-object-" + source + "-" + value,
                            "SystemUI resolve " + source + " flags " + value + " -> " + updated);
                }
            } catch (Throwable t) {
                logOnce("resolve-clear-system-only-object-failed-" + source,
                        "clear ResolveInfoFlags failed for " + source + ": " + t);
            }
        }
    }

    private XC_MethodHook redirectQuickstepServiceHook(String source, int argIndex) {
        return new XC_MethodHook() {
            private boolean shouldLogResult;

            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                shouldLogResult = false;
                if (param.args == null
                        || param.args.length <= argIndex
                        || !(param.args[argIndex] instanceof Intent)) {
                    return;
                }
                Intent intent = (Intent) param.args[argIndex];
                if (!isQuickstepServiceIntent(intent)) {
                    return;
                }
                Intent redirected = redirectQuickstepServiceIntent(intent, source);
                logOnce("systemui-bind-seen-" + source + "-" + intentKey(intent),
                        "SystemUI bind " + source + " intent=" + describeIntent(intent)
                                + " redirected=" + (redirected != intent));
                shouldLogResult = true;
                if (redirected != intent) {
                    param.args[argIndex] = redirected;
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (shouldLogResult) {
                    logOnce("systemui-bind-result-" + source,
                            "SystemUI bind " + source + " result="
                                    + param.getResult() + " throwable=" + param.getThrowable());
                }
            }
        };
    }

    private Intent redirectQuickstepServiceIntent(Intent intent, String source) {
        ComponentName component = intent.getComponent();
        String packageName = intent.getPackage();
        boolean needsRedirect = QUICKSTEP_SERVICE_ACTION.equals(intent.getAction())
                || isTouchInteractionComponent(component)
                || STOCK_PACKAGE.equals(packageName);
        if (!needsRedirect) {
            return intent;
        }
        if (targetServiceComponent().equals(component)
                && targetPackage().equals(packageName)) {
            return intent;
        }
        Intent redirected = new Intent(intent);
        redirected.setPackage(targetPackage());
        redirected.setComponent(targetServiceComponent());
        logOnce("redirect-systemui-quickstep-service-" + source,
                "redirect SystemUI quickstep service via " + source + " "
                        + describeIntent(intent) + " -> " + targetServiceComponentText());
        return redirected;
    }

    private static boolean isQuickstepServiceIntent(Intent intent) {
        if (intent == null) {
            return false;
        }
        return QUICKSTEP_SERVICE_ACTION.equals(intent.getAction())
                || isTouchInteractionComponent(intent.getComponent())
                || STOCK_PACKAGE.equals(intent.getPackage())
                || targetPackage().equals(intent.getPackage());
    }

    private static boolean isTouchInteractionComponent(ComponentName component) {
        return component != null
                && TARGET_SERVICE.equals(component.getClassName())
                && (STOCK_PACKAGE.equals(component.getPackageName())
                || targetPackage().equals(component.getPackageName()));
    }

    private void hookSecureSettingsFallback() {
        if (!SETTINGS_HOOKED.compareAndSet(false, true)) {
            return;
        }

        try {
            XposedHelpers.findAndHookMethod(
                    Settings.Secure.class,
                    "getInt",
                    ContentResolver.class,
                    String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            String key = String.valueOf(param.args[1]);
                            if (isRestrictedSecureFallbackKey(key)) {
                                Integer fallback = secureIntFallback(key, null);
                                if (fallback != null) {
                                    logOnce("secure-getInt-before-" + key,
                                            "fallback Settings.Secure.getInt before "
                                                    + key + "=" + fallback);
                                    param.setResult(fallback);
                                }
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!isSecuritySettingsThrowable(param.getThrowable())) {
                                return;
                            }
                            String key = String.valueOf(param.args[1]);
                            Integer fallback = secureIntFallback(key, null);
                            if (fallback != null) {
                                logOnce("secure-getInt-" + key,
                                        "fallback Settings.Secure.getInt " + key + "=" + fallback);
                                param.setResult(fallback);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    Settings.Secure.class,
                    "getInt",
                    ContentResolver.class,
                    String.class,
                    int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            String key = String.valueOf(param.args[1]);
                            if (isRestrictedSecureFallbackKey(key)) {
                                int defaultValue = (Integer) param.args[2];
                                Integer fallback = secureIntFallback(key, defaultValue);
                                if (fallback != null) {
                                    logOnce("secure-getInt-default-before-" + key,
                                            "fallback Settings.Secure.getInt before "
                                                    + key + "=" + fallback);
                                    param.setResult(fallback);
                                }
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!isSecuritySettingsThrowable(param.getThrowable())) {
                                return;
                            }
                            String key = String.valueOf(param.args[1]);
                            int defaultValue = (Integer) param.args[2];
                            Integer fallback = secureIntFallback(key, defaultValue);
                            if (fallback != null) {
                                logOnce("secure-getInt-default-" + key,
                                        "fallback Settings.Secure.getInt " + key + "=" + fallback);
                                param.setResult(fallback);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    Settings.Secure.class,
                    "getIntForUser",
                    ContentResolver.class,
                    String.class,
                    int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            String key = String.valueOf(param.args[1]);
                            if (isRestrictedSecureFallbackKey(key)) {
                                Integer fallback = secureIntFallback(key, null);
                                if (fallback != null) {
                                    logOnce("secure-getIntForUser-before-" + key,
                                            "fallback Settings.Secure.getIntForUser before "
                                                    + key + "=" + fallback);
                                    param.setResult(fallback);
                                }
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!isSecuritySettingsThrowable(param.getThrowable())) {
                                return;
                            }
                            String key = String.valueOf(param.args[1]);
                            Integer fallback = secureIntFallback(key, null);
                            if (fallback != null) {
                                logOnce("secure-getIntForUser-" + key,
                                        "fallback Settings.Secure.getIntForUser "
                                                + key + "=" + fallback);
                                param.setResult(fallback);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    Settings.Secure.class,
                    "getIntForUser",
                    ContentResolver.class,
                    String.class,
                    int.class,
                    int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            String key = String.valueOf(param.args[1]);
                            if (isRestrictedSecureFallbackKey(key)) {
                                int defaultValue = (Integer) param.args[2];
                                Integer fallback = secureIntFallback(key, defaultValue);
                                if (fallback != null) {
                                    logOnce("secure-getIntForUser-default-before-" + key,
                                            "fallback Settings.Secure.getIntForUser before "
                                                    + key + "=" + fallback);
                                    param.setResult(fallback);
                                }
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!isSecuritySettingsThrowable(param.getThrowable())) {
                                return;
                            }
                            String key = String.valueOf(param.args[1]);
                            int defaultValue = (Integer) param.args[2];
                            Integer fallback = secureIntFallback(key, defaultValue);
                            if (fallback != null) {
                                logOnce("secure-getIntForUser-default-" + key,
                                        "fallback Settings.Secure.getIntForUser "
                                                + key + "=" + fallback);
                                param.setResult(fallback);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    Settings.Secure.class,
                    "getString",
                    ContentResolver.class,
                    String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            String key = String.valueOf(param.args[1]);
                            if (isRestrictedSecureFallbackKey(key)) {
                                String fallback = secureStringFallback(key);
                                if (fallback != null) {
                                    logOnce("secure-getString-before-" + key,
                                            "fallback Settings.Secure.getString before "
                                                    + key + "=" + fallback);
                                    param.setResult(fallback);
                                }
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!isSecuritySettingsThrowable(param.getThrowable())) {
                                return;
                            }
                            String key = String.valueOf(param.args[1]);
                            String fallback = secureStringFallback(key);
                            if (fallback != null) {
                                logOnce("secure-getString-" + key,
                                        "fallback Settings.Secure.getString " + key + "=" + fallback);
                                param.setResult(fallback);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    Settings.Secure.class,
                    "getStringForUser",
                    ContentResolver.class,
                    String.class,
                    int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            String key = String.valueOf(param.args[1]);
                            if (isRestrictedSecureFallbackKey(key)) {
                                String fallback = secureStringFallback(key);
                                if (fallback != null) {
                                    logOnce("secure-getStringForUser-before-" + key,
                                            "fallback Settings.Secure.getStringForUser before "
                                                    + key + "=" + fallback);
                                    param.setResult(fallback);
                                }
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!isSecuritySettingsThrowable(param.getThrowable())) {
                                return;
                            }
                            String key = String.valueOf(param.args[1]);
                            String fallback = secureStringFallback(key);
                            if (fallback != null) {
                                logOnce("secure-getStringForUser-" + key,
                                        "fallback Settings.Secure.getStringForUser " + key + "=" + fallback);
                                param.setResult(fallback);
                            }
                        }
                    });

            hookSecureNameValueCacheFallback();

            logInfo("hooked Lawnchair secure settings fallback");
        } catch (Throwable t) {
            logError("hook secure settings fallback failed", t);
        }
    }

    private void hookSecureNameValueCacheFallback() {
        try {
            Class<?> nameValueCache = Class.forName("android.provider.Settings$NameValueCache");
            int hooked = 0;
            for (Method method : nameValueCache.getDeclaredMethods()) {
                if (!"getStringForUser".equals(method.getName())) {
                    continue;
                }
                method.setAccessible(true);
                XposedBridge.hookMethod(method, new XC_MethodHook(10_000) {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        String key = findSecureSettingsKey(param.args, null);
                        if (!isRestrictedSecureFallbackKey(key)) {
                            return;
                        }
                        String fallback = secureStringFallback(key);
                        if (fallback == null) {
                            return;
                        }
                        logOnce("secure-namevalue-before-" + key,
                                "fallback Settings.NameValueCache.getStringForUser before "
                                        + key + "=" + fallback);
                        param.setResult(fallback);
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!isSecuritySettingsThrowable(param.getThrowable())) {
                            return;
                        }
                        String key = findSecureSettingsKey(param.args, param.getThrowable());
                        String fallback = secureStringFallback(key);
                        if (fallback == null) {
                            return;
                        }
                        logOnce("secure-namevalue-" + key,
                                "fallback Settings.NameValueCache.getStringForUser "
                                        + key + "=" + fallback);
                        param.setResult(fallback);
                    }
                });
                hooked++;
            }
            logInfo("hooked Settings.NameValueCache.getStringForUser fallback methods=" + hooked);
        } catch (Throwable t) {
            logError("hook Settings.NameValueCache fallback failed", t);
        }
    }

    private void hookLawnchairActivityManagerWrapper(ClassLoader loader) {
        if (!hookOnceInProcess("lawnchair-activity-manager-wrapper")) {
            return;
        }

        try {
            Class<?> wrapper = Class.forName(
                    "com.android.systemui.shared.system.ActivityManagerWrapper",
                    false,
                    loader);

            XposedBridge.hookAllConstructors(wrapper, new XC_MethodReplacement() {
                @Override
                protected Object replaceHookedMethod(MethodHookParam param) {
                    logOnce("lawnchair-am-wrapper-constructor",
                            "skip ActivityManagerWrapper constructor using missing ActivityTaskManager.getInstance");
                    return null;
                }
            });

            XposedHelpers.findAndHookMethod(
                    wrapper,
                    "getRunningTask",
                    boolean.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            boolean filterOnlyVisibleRecents = (Boolean) param.args[0];
                            try {
                                List<?> tasks = getAtmTasks(1, filterOnlyVisibleRecents, -1);
                                Object result = tasks.isEmpty() ? null : tasks.get(0);
                                logOnce("lawnchair-am-wrapper-getRunningTask",
                                        "ActivityManagerWrapper.getRunningTask via ActivityTaskManager.getService result="
                                                + result);
                                return result;
                            } catch (Throwable t) {
                                logOnce("lawnchair-am-wrapper-getRunningTask-failed",
                                        "ActivityManagerWrapper.getRunningTask failed: " + t);
                                return null;
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    wrapper,
                    "getRunningTasks",
                    boolean.class,
                    int.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            boolean filterOnlyVisibleRecents = (Boolean) param.args[0];
                            int userId = (Integer) param.args[1];
                            try {
                                List<?> tasks = getAtmTasks(3, filterOnlyVisibleRecents, userId);
                                return toRunningTaskArray(tasks);
                            } catch (Throwable t) {
                                logOnce("lawnchair-am-wrapper-getRunningTasks-failed",
                                        "ActivityManagerWrapper.getRunningTasks failed: " + t);
                                try {
                                    return emptyRunningTaskArray();
                                } catch (Throwable ignored) {
                                    return null;
                                }
                            }
                        }
                    });

            hookActivityManagerWrapperCloseSystemWindows(wrapper);

            XposedHelpers.findAndHookMethod(
                    wrapper,
                    "cancelRecentsAnimation",
                    boolean.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            try {
                                invokeAtmService(
                                        "cancelRecentsAnimation",
                                        new Class<?>[]{boolean.class},
                                        param.args[0]);
                            } catch (Throwable t) {
                                logOnce("lawnchair-am-wrapper-cancelRecentsAnimation-failed",
                                        "ActivityManagerWrapper.cancelRecentsAnimation failed: " + t);
                            }
                            return null;
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    wrapper,
                    "isLockTaskKioskModeActive",
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            return getLockTaskModeStateSafe() == 1;
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    wrapper,
                    "isLockToAppActive",
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            return getLockTaskModeStateSafe() != 0;
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    wrapper,
                    "removeAllRecentTasks",
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            try {
                                invokeAtmService(
                                        "removeAllVisibleRecentTasks",
                                        new Class<?>[]{});
                            } catch (Throwable t) {
                                logOnce("lawnchair-am-wrapper-removeAllRecentTasks-failed",
                                        "ActivityManagerWrapper.removeAllRecentTasks failed: " + t);
                            }
                            return null;
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    wrapper,
                    "removeTask",
                    int.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            try {
                                invokeAtmService(
                                        "removeTask",
                                        new Class<?>[]{int.class},
                                        param.args[0]);
                            } catch (Throwable t) {
                                logOnce("lawnchair-am-wrapper-removeTask-failed",
                                        "ActivityManagerWrapper.removeTask failed: " + t);
                            }
                            return null;
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    wrapper,
                    "startActivityFromRecents",
                    int.class,
                    ActivityOptions.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            Bundle bundle = null;
                            try {
                                if (param.args[1] instanceof ActivityOptions) {
                                    bundle = ((ActivityOptions) param.args[1]).toBundle();
                                }
                                Object result = invokeAtmService(
                                        "startActivityFromRecents",
                                        new Class<?>[]{int.class, Bundle.class},
                                        param.args[0],
                                        bundle);
                                return isStartResultSuccessful(result);
                            } catch (Throwable t) {
                                logOnce("lawnchair-am-wrapper-startActivityFromRecents-failed",
                                        "ActivityManagerWrapper.startActivityFromRecents failed: " + t);
                                return false;
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    wrapper,
                    "getTaskThumbnail",
                    int.class,
                    boolean.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            try {
                                Object snapshot = getTaskSnapshotCompat(
                                        (Integer) param.args[0],
                                        (Boolean) param.args[1]);
                                Object thumbnail = thumbnailDataFromSnapshot(loader, snapshot);
                                return thumbnail != null ? thumbnail : emptyThumbnailData(loader);
                            } catch (Throwable t) {
                                logOnce("lawnchair-am-wrapper-getTaskThumbnail-failed",
                                        "ActivityManagerWrapper.getTaskThumbnail failed: " + t);
                                return emptyThumbnailDataOrNull(loader);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    wrapper,
                    "takeTaskThumbnail",
                    int.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            try {
                                Object snapshot = invokeAtmService(
                                        "takeTaskSnapshot",
                                        new Class<?>[]{int.class, boolean.class},
                                        param.args[0],
                                        true);
                                Object thumbnail = thumbnailDataFromSnapshot(loader, snapshot);
                                return thumbnail != null ? thumbnail : emptyThumbnailData(loader);
                            } catch (Throwable t) {
                                logOnce("lawnchair-am-wrapper-takeTaskThumbnail-failed",
                                        "ActivityManagerWrapper.takeTaskThumbnail failed: " + t);
                                return emptyThumbnailDataOrNull(loader);
                            }
                        }
                    });

            logInfo("hooked Lawnchair ActivityManagerWrapper compatibility");
        } catch (Throwable t) {
            logOnce("lawnchair-am-wrapper-hook-failed",
                    "hook Lawnchair ActivityManagerWrapper failed: " + t);
        }
    }

    private List<?> getAtmTasks(int maxNum, boolean filterOnlyVisibleRecents, int userId)
            throws Exception {
        Object service = getActivityTaskManagerService();
        Class<?> serviceClass = service.getClass();

        try {
            Method method = serviceClass.getMethod(
                    "getTasks",
                    int.class,
                    boolean.class,
                    boolean.class,
                    int.class);
            method.setAccessible(true);
            return asTaskList(method.invoke(
                    service,
                    maxNum,
                    filterOnlyVisibleRecents,
                    false,
                    userId));
        } catch (NoSuchMethodException ignored) {
            // Try older framework signatures below.
        }

        try {
            Method method = serviceClass.getMethod(
                    "getTasks",
                    int.class,
                    boolean.class,
                    boolean.class);
            method.setAccessible(true);
            return asTaskList(method.invoke(
                    service,
                    maxNum,
                    filterOnlyVisibleRecents,
                    false));
        } catch (NoSuchMethodException ignored) {
            // Try older framework signatures below.
        }

        Method method = serviceClass.getMethod("getTasks", int.class, boolean.class);
        method.setAccessible(true);
        return asTaskList(method.invoke(service, maxNum, filterOnlyVisibleRecents));
    }

    private Object getActivityTaskManagerService() throws Exception {
        Class<?> activityTaskManager = Class.forName("android.app.ActivityTaskManager");
        try {
            Method getService = activityTaskManager.getMethod("getService");
            getService.setAccessible(true);
            return getService.invoke(null);
        } catch (NoSuchMethodException missingOnNubia) {
            Class<?> serviceManager = Class.forName("android.os.ServiceManager");
            Method getService = serviceManager.getDeclaredMethod("getService", String.class);
            getService.setAccessible(true);
            Object binder = getService.invoke(null, "activity_task");
            if (binder == null) {
                throw new IllegalStateException("activity_task service is null");
            }
            Class<?> iBinder = Class.forName("android.os.IBinder");
            Class<?> stub = Class.forName("android.app.IActivityTaskManager$Stub");
            Method asInterface = stub.getDeclaredMethod("asInterface", iBinder);
            asInterface.setAccessible(true);
            Object service = asInterface.invoke(null, binder);
            if (service == null) {
                throw new IllegalStateException("IActivityTaskManager service is null");
            }
            logOnce("atm-service-binder-fallback",
                    "using ServiceManager activity_task fallback for missing ActivityTaskManager.getService");
            return service;
        }
    }

    private Object invokeAtmService(String methodName, Class<?>[] parameterTypes, Object... args)
            throws Exception {
        Object service = getActivityTaskManagerService();
        Method method = service.getClass().getMethod(methodName, parameterTypes);
        method.setAccessible(true);
        return method.invoke(service, args);
    }

    private int getLockTaskModeStateSafe() {
        try {
            Object state = invokeAtmService("getLockTaskModeState", new Class<?>[]{});
            return state instanceof Integer ? (Integer) state : 0;
        } catch (Throwable t) {
            logOnce("lawnchair-am-wrapper-lockTaskModeState-failed",
                    "ActivityManagerWrapper.getLockTaskModeState failed: " + t);
            return 0;
        }
    }

    private void hookActivityManagerWrapperCloseSystemWindows(Class<?> wrapper) {
        int hooked = 0;
        for (Method method : wrapper.getDeclaredMethods()) {
            if (!"closeSystemWindows".equals(method.getName())) {
                continue;
            }
            try {
                method.setAccessible(true);
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Throwable throwable = param.getThrowable();
                        if (!isCloseSystemDialogsThrowable(throwable)) {
                            return;
                        }
                        logOnce("lawnchair-am-wrapper-closeSystemWindows",
                                "ignore ActivityManagerWrapper.closeSystemWindows failure: "
                                        + throwable);
                        param.setResult(null);
                    }
                });
                hooked++;
            } catch (Throwable t) {
                logOnce("lawnchair-am-wrapper-closeSystemWindows-hook-failed-"
                                + method.getParameterTypes().length,
                        "hook ActivityManagerWrapper.closeSystemWindows failed: " + t);
            }
        }
        logOnce("lawnchair-am-wrapper-closeSystemWindows-hooks",
                "hooked ActivityManagerWrapper.closeSystemWindows overloads=" + hooked);
    }

    private boolean isStartResultSuccessful(Object result) throws Exception {
        if (!(result instanceof Integer)) {
            return false;
        }
        Class<?> activityManager = Class.forName("android.app.ActivityManager");
        Method method = activityManager.getMethod("isStartResultSuccessful", int.class);
        method.setAccessible(true);
        Object success = method.invoke(null, ((Integer) result).intValue());
        return success instanceof Boolean && (Boolean) success;
    }

    private Object getTaskSnapshotCompat(int taskId, boolean restoreFromDisk) throws Exception {
        try {
            return invokeAtmService(
                    "getTaskSnapshot",
                    new Class<?>[]{int.class, boolean.class, boolean.class},
                    taskId,
                    restoreFromDisk,
                    false);
        } catch (NoSuchMethodException ignored) {
            return invokeAtmService(
                    "getTaskSnapshot",
                    new Class<?>[]{int.class, boolean.class},
                    taskId,
                    restoreFromDisk);
        }
    }

    private Object thumbnailDataFromSnapshot(ClassLoader loader, Object snapshot) throws Exception {
        if (snapshot == null) {
            return null;
        }
        Class<?> thumbnailData = Class.forName(
                "com.android.systemui.shared.recents.model.ThumbnailData",
                false,
                loader);
        Class<?> taskSnapshot = Class.forName("android.window.TaskSnapshot");
        Method fromSnapshot = thumbnailData.getMethod("fromSnapshot", taskSnapshot);
        fromSnapshot.setAccessible(true);
        return fromSnapshot.invoke(null, snapshot);
    }

    private Object emptyThumbnailData(ClassLoader loader) throws Exception {
        Class<?> thumbnailData = Class.forName(
                "com.android.systemui.shared.recents.model.ThumbnailData",
                false,
                loader);
        Constructor<?> constructor = thumbnailData.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private Object emptyThumbnailDataOrNull(ClassLoader loader) {
        try {
            return emptyThumbnailData(loader);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private List<?> asTaskList(Object value) throws Exception {
        if (value instanceof List) {
            return (List<?>) value;
        }
        if (value != null) {
            try {
                Method getList = value.getClass().getMethod("getList");
                Object list = getList.invoke(value);
                if (list instanceof List) {
                    return (List<?>) list;
                }
            } catch (NoSuchMethodException ignored) {
                // Fall through to an empty result.
            }
        }
        return Collections.emptyList();
    }

    private Object toRunningTaskArray(List<?> tasks) throws Exception {
        Class<?> runningTaskInfo = Class.forName("android.app.ActivityManager$RunningTaskInfo");
        Object array = Array.newInstance(runningTaskInfo, tasks.size());
        for (int i = 0; i < tasks.size(); i++) {
            Array.set(array, i, tasks.get(i));
        }
        return array;
    }

    private Object emptyRunningTaskArray() throws Exception {
        Class<?> runningTaskInfo = Class.forName("android.app.ActivityManager$RunningTaskInfo");
        return Array.newInstance(runningTaskInfo, 0);
    }

    private void hookLawnchairRecentsAnimationDeviceState(ClassLoader loader) {
        if (!hookOnceInProcess("lawnchair-recents-animation-device-state")) {
            return;
        }

        try {
            Class<?> deviceState = Class.forName(
                    "com.android.quickstep.RecentsAnimationDeviceState",
                    false,
                    loader);
            Class<?> manager = Class.forName(
                    "com.android.quickstep.util.GestureExclusionManager",
                    false,
                    loader);
            Constructor<?> constructor = deviceState.getDeclaredConstructor(
                    Context.class,
                    boolean.class,
                    manager);
            constructor.setAccessible(true);
            XposedBridge.hookMethod(constructor, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    RECENTS_DEVICE_STATE_IS_RECENTS_COUNT.set(0);
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.getThrowable() != null) {
                        logOnce("recents-device-state-constructor-throwable",
                                "RecentsAnimationDeviceState constructor throwable="
                                        + param.getThrowable());
                    }
                    RECENTS_DEVICE_STATE_IS_RECENTS_COUNT.remove();
                }
            });

            Class<?> lawnchairApp = Class.forName("app.lawnchair.LawnchairApp", false, loader);
            XposedHelpers.findAndHookMethod(
                    lawnchairApp,
                    "isRecentsEnabled",
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            Integer count = RECENTS_DEVICE_STATE_IS_RECENTS_COUNT.get();
                            if (count == null) {
                                return;
                            }
                            int next = count + 1;
                            RECENTS_DEVICE_STATE_IS_RECENTS_COUNT.set(next);
                            if (next >= 5) {
                                logOnce("recents-device-state-skip-pip-root-task",
                                        "skip RecentsAnimationDeviceState PIP root task check "
                                                + "using missing ActivityTaskManager.getService");
                                param.setResult(false);
                            }
                        }
                    });

            logInfo("hooked Lawnchair RecentsAnimationDeviceState compatibility");
        } catch (Throwable t) {
            logOnce("lawnchair-recents-device-state-hook-failed",
                    "hook Lawnchair RecentsAnimationDeviceState failed: " + t);
        }
    }

    private void hookLawnchairRecentsAnimationController(ClassLoader loader) {
        if (!hookOnceInProcess("lawnchair-recents-animation-controller")) {
            return;
        }

        try {
            Class<?> controller = Class.forName(
                    "com.android.quickstep.RecentsAnimationController",
                    false,
                    loader);
            int hooked = 0;
            for (Method method : controller.getDeclaredMethods()) {
                if (!"setUseLauncherSystemBarFlags".equals(method.getName())) {
                    continue;
                }
                method.setAccessible(true);
                XposedBridge.hookMethod(method, new XC_MethodReplacement() {
                    @Override
                    protected Object replaceHookedMethod(MethodHookParam param) {
                        logOnce("recents-animation-controller-system-bars",
                                "skip RecentsAnimationController.setUseLauncherSystemBarFlags");
                        return null;
                    }
                });
                hooked++;
            }
            logOnce("recents-animation-controller-system-bars-hooks",
                    "hooked RecentsAnimationController.setUseLauncherSystemBarFlags overloads="
                            + hooked);
        } catch (Throwable t) {
            logOnce("recents-animation-controller-hook-failed",
                    "hook RecentsAnimationController failed: " + t);
        }
    }

    private void hookLawnchairTaskbarInsetsCompat(ClassLoader loader) {
        if (!hookOnceInProcess("lawnchair-taskbar-insets-compat")) {
            return;
        }

        try {
            Class<?> sharedState = Class.forName(
                    "com.android.launcher3.taskbar.TaskbarSharedState",
                    false,
                    loader);
            XposedBridge.hookAllConstructors(sharedState, new XC_MethodReplacement() {
                @Override
                protected Object replaceHookedMethod(MethodHookParam param) {
                    Binder owner = new Binder();
                    trySetField(param.thisObject, "mInsetsOwner", owner);
                    trySetField(param.thisObject, "mLumaSamplingDisplayId", 0);
                    trySetField(param.thisObject, "mIsLumaSamplingEnabled", true);
                    trySetField(param.thisObject, "setupUIVisible", false);
                    trySetField(param.thisObject, "allAppsVisible", false);
                    trySetField(param.thisObject, "inAppDisplayProgressMultiPropValues", new float[4]);
                    trySetField(param.thisObject, "insetsFrameProviders",
                            newInsetsFrameProvidersCompat(owner, 0, false));
                    trySetField(param.thisObject, "startTaskbarVariantIsTransient", true);
                    trySetField(param.thisObject, "mTaskbarWasPinned", false);
                    trySetField(param.thisObject, "taskbarWasStashedAuto", Boolean.TRUE);
                    logOnce("taskbar-shared-state-constructor",
                            "replace TaskbarSharedState constructor for InsetsFrameProvider compatibility");
                    return null;
                }
            });

            Class<?> insetsController = Class.forName(
                    "com.android.launcher3.taskbar.TaskbarInsetsController",
                    false,
                    loader);
            XposedHelpers.findAndHookMethod(
                    insetsController,
                    "getProvidedInsets",
                    int.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            Object owner = getFieldOrNull(param.thisObject, "insetsOwner");
                            if (owner == null) {
                                owner = new Binder();
                            }
                            int flags = (Integer) param.args[0];
                            boolean gestureNav = isGestureNavTaskbarContext(param.thisObject);
                            logOnce("taskbar-insets-controller-getProvidedInsets",
                                    "replace TaskbarInsetsController.getProvidedInsets for "
                                            + "InsetsFrameProvider compatibility");
                            return newInsetsFrameProvidersCompat(
                                    owner,
                                    flags | (gestureNav ? 9 : 0),
                                    true);
                        }
                    });

            logInfo("hooked Lawnchair taskbar InsetsFrameProvider compatibility");
        } catch (Throwable t) {
            logOnce("lawnchair-taskbar-insets-hook-failed",
                    "hook Lawnchair taskbar InsetsFrameProvider failed: " + t);
        }
    }

    private void hookLawnchairInputMonitorCompat(ClassLoader loader) {
        if (!hookOnceInProcess("lawnchair-input-monitor-compat")) {
            return;
        }

        try {
            Class<?> inputMonitorCompat = Class.forName(
                    "com.android.systemui.shared.system.InputMonitorCompat",
                    false,
                    loader);
            XposedHelpers.findAndHookConstructor(
                    inputMonitorCompat,
                    String.class,
                    int.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) throws Throwable {
                            String inputName = String.valueOf(param.args[0]);
                            int displayId = (Integer) param.args[1];
                            String monitorName = inputName + "-disp" + displayId;
                            Object inputMonitor = monitorGestureInputCompat(inputName, displayId);
                            trySetField(param.thisObject, "mName", monitorName);
                            trySetField(param.thisObject, "mInputMonitor", inputMonitor);
                            logOnce("input-monitor-constructor",
                                    "replace InputMonitorCompat constructor name=" + monitorName);
                            return null;
                        }
                    });

            Class<?> choreographer = Class.forName("android.view.Choreographer");
            Class<?> inputEventListener = Class.forName(
                    "com.android.systemui.shared.system.InputChannelCompat$InputEventListener",
                    false,
                    loader);
            XposedHelpers.findAndHookMethod(
                    inputMonitorCompat,
                    "getInputReceiver",
                    Looper.class,
                    choreographer,
                    inputEventListener,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) throws Throwable {
                            Object inputMonitor = getFieldOrNull(param.thisObject, "mInputMonitor");
                            Object monitorName = getFieldOrNull(param.thisObject, "mName");
                            Object inputChannel = inputMonitor.getClass()
                                    .getMethod("getInputChannel")
                                    .invoke(inputMonitor);
                            Class<?> inputChannelClass = Class.forName("android.view.InputChannel");
                            Class<?> receiverClass = Class.forName(
                                    "com.android.systemui.shared.system.InputChannelCompat$InputEventReceiver",
                                    false,
                                    loader);
                            Constructor<?> constructor = receiverClass.getDeclaredConstructor(
                                    String.class,
                                    inputChannelClass,
                                    Looper.class,
                                    choreographer,
                                    inputEventListener);
                            constructor.setAccessible(true);
                            logOnce("input-monitor-getInputReceiver",
                                    "replace InputMonitorCompat.getInputReceiver without Trace.instant");
                            return constructor.newInstance(
                                    String.valueOf(monitorName),
                                    inputChannel,
                                    param.args[0],
                                    param.args[1],
                                    param.args[2]);
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    inputMonitorCompat,
                    "dispose",
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) throws Throwable {
                            Object inputMonitor = getFieldOrNull(param.thisObject, "mInputMonitor");
                            if (inputMonitor != null) {
                                inputMonitor.getClass().getMethod("dispose").invoke(inputMonitor);
                            }
                            logOnce("input-monitor-dispose",
                                    "replace InputMonitorCompat.dispose without Trace.instant");
                            return null;
                        }
                    });

            Class<?> inputEventReceiver = Class.forName(
                    "com.android.systemui.shared.system.InputChannelCompat$InputEventReceiver",
                    false,
                    loader);
            XposedHelpers.findAndHookMethod(
                    inputEventReceiver,
                    "dispose",
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) throws Throwable {
                            Object receiver = getFieldOrNull(param.thisObject, "mReceiver");
                            if (receiver != null) {
                                receiver.getClass().getMethod("dispose").invoke(receiver);
                            }
                            logOnce("input-event-receiver-dispose",
                                    "replace InputEventReceiver.dispose without Trace.instant");
                            return null;
                        }
                    });
            logInfo("hooked Lawnchair InputMonitorCompat compatibility");
        } catch (Throwable t) {
            logOnce("lawnchair-input-monitor-hook-failed",
                    "hook Lawnchair InputMonitorCompat failed: " + t);
        }
    }

    private void hookLawnchairTaskbarConfigurationCompat(ClassLoader loader) {
        if (!hookOnceInProcess("lawnchair-taskbar-configuration-compat")) {
            return;
        }

        try {
            Class<?> callbacks = Class.forName(
                    "com.android.launcher3.taskbar.TaskbarManager$4",
                    false,
                    loader);
            XposedHelpers.findAndHookMethod(
                    callbacks,
                    "onConfigurationChanged",
                    Configuration.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            if (!(param.args[0] instanceof Configuration)) {
                                return null;
                            }
                            Object taskbarManager = getFieldOrNull(param.thisObject, "this$0");
                            if (taskbarManager == null) {
                                return null;
                            }
                            handleTaskbarConfigurationChangedCompat(
                                    param.thisObject,
                                    taskbarManager,
                                    (Configuration) param.args[0],
                                    loader);
                            return null;
                        }
                    });
            logInfo("hooked Lawnchair TaskbarManager configuration compatibility");
        } catch (Throwable t) {
            logOnce("lawnchair-taskbar-config-hook-failed",
                    "hook Lawnchair TaskbarManager configuration failed: " + t);
        }
    }

    private void handleTaskbarConfigurationChangedCompat(
            Object callback,
            Object taskbarManager,
            Configuration configuration,
            ClassLoader loader) {
        try {
            Configuration oldConfig = oldTaskbarConfiguration(callback, taskbarManager, configuration);
            XposedHelpers.callMethod(taskbarManager,
                    "debugWhyTaskbarNotDestroyed",
                    "TaskbarManager#mComponentCallbacks.onConfigurationChanged: "
                            + configuration);
            Object deviceProfile = taskbarDeviceProfileIfUnlocked(taskbarManager, loader);
            int diff = oldConfig.diff(configuration);
            int effectiveDiff = diff & -536874484;
            if ((diff & 512) != 0
                    && (oldConfig.uiMode & 48) == (configuration.uiMode & 48)) {
                effectiveDiff = diff & -536874996;
            }
            XposedHelpers.callMethod(taskbarManager,
                    "debugWhyTaskbarNotDestroyed",
                    "ComponentCallbacks#onConfigurationChanged() configDiff="
                            + configurationDiffToStringCompat(effectiveDiff));

            Object taskbarActivityContext = getFieldOrNull(taskbarManager, "mTaskbarActivityContext");
            if (effectiveDiff != 0 || taskbarActivityContext == null) {
                XposedHelpers.callMethod(taskbarManager, "recreateTaskbar");
            } else if (deviceProfile == null
                    || isTaskbarEnabledCompat(taskbarManager, deviceProfile)) {
                if (deviceProfile != null && isTaskbarEnabledCompat(taskbarManager, deviceProfile)) {
                    if (isTaskbarNavbarUnificationEnabled(loader)) {
                        XposedHelpers.callMethod(taskbarManager, "recreateTaskbar");
                    } else {
                        XposedHelpers.callMethod(
                                taskbarActivityContext,
                                "updateDeviceProfile",
                                deviceProfile);
                    }
                }
                Object currentTaskbarActivityContext =
                        getFieldOrNull(taskbarManager, "mTaskbarActivityContext");
                if (currentTaskbarActivityContext != null) {
                    XposedHelpers.callMethod(
                            currentTaskbarActivityContext,
                            "onConfigurationChanged",
                            effectiveDiff);
                }
            } else {
                XposedHelpers.callMethod(taskbarManager, "destroyExistingTaskbar");
            }

            trySetField(callback, "mOldConfig", new Configuration(configuration));
            Object sharedState = getFieldOrNull(taskbarManager, "mSharedState");
            if (sharedState != null) {
                XposedHelpers.callMethod(sharedState, "setTaskbarWasPinned", false);
            }
            logOnce("taskbar-config-trace-track",
                    "replace TaskbarManager.onConfigurationChanged without Trace.instantForTrack");
        } catch (Throwable t) {
            logOnce("taskbar-config-replace-failed",
                    "replace TaskbarManager.onConfigurationChanged failed: " + t);
            try {
                XposedHelpers.callMethod(taskbarManager, "recreateTaskbar");
            } catch (Throwable recreateError) {
                logOnce("taskbar-config-recreate-failed",
                        "TaskbarManager.recreateTaskbar fallback failed: " + recreateError);
            }
            trySetField(callback, "mOldConfig", new Configuration(configuration));
        }
    }

    private Configuration oldTaskbarConfiguration(
            Object callback,
            Object taskbarManager,
            Configuration fallback) {
        Object oldConfig = getFieldOrNull(callback, "mOldConfig");
        if (oldConfig instanceof Configuration) {
            return (Configuration) oldConfig;
        }
        Object context = getFieldOrNull(taskbarManager, "mContext");
        if (context instanceof Context) {
            return ((Context) context).getResources().getConfiguration();
        }
        return new Configuration(fallback);
    }

    private Object taskbarDeviceProfileIfUnlocked(Object taskbarManager, ClassLoader loader) {
        Object unlocked = getFieldOrNull(taskbarManager, "mUserUnlocked");
        if (!(unlocked instanceof Boolean) || !((Boolean) unlocked)) {
            return null;
        }
        Object context = getFieldOrNull(taskbarManager, "mContext");
        if (!(context instanceof Context)) {
            return null;
        }
        try {
            Class<?> launcherAppState = Class.forName(
                    "com.android.launcher3.LauncherAppState",
                    false,
                    loader);
            Object idp = XposedHelpers.callStaticMethod(
                    launcherAppState,
                    "getIDP",
                    context);
            return XposedHelpers.callMethod(idp, "getDeviceProfile", context);
        } catch (Throwable t) {
            logOnce("taskbar-config-device-profile-failed",
                    "TaskbarManager DeviceProfile lookup failed: " + t);
            return null;
        }
    }

    private boolean isTaskbarEnabledCompat(Object taskbarManager, Object deviceProfile) {
        try {
            Object value = XposedHelpers.callMethod(
                    taskbarManager,
                    "isTaskbarEnabled",
                    deviceProfile);
            return value instanceof Boolean && (Boolean) value;
        } catch (Throwable t) {
            logOnce("taskbar-config-enabled-failed",
                    "TaskbarManager.isTaskbarEnabled failed: " + t);
            return booleanField(deviceProfile, "isTaskbarPresent");
        }
    }

    private boolean isTaskbarNavbarUnificationEnabled(ClassLoader loader) {
        try {
            Class<?> featureFlags = Class.forName(
                    "com.android.launcher3.config.FeatureFlags",
                    false,
                    loader);
            Field field = featureFlags.getDeclaredField("ENABLE_TASKBAR_NAVBAR_UNIFICATION");
            field.setAccessible(true);
            Object value = field.get(null);
            return value instanceof Boolean && (Boolean) value;
        } catch (Throwable t) {
            logOnce("taskbar-config-feature-flag-failed",
                    "FeatureFlags.ENABLE_TASKBAR_NAVBAR_UNIFICATION lookup failed: " + t);
            return false;
        }
    }

    private boolean booleanField(Object target, String name) {
        if (target == null) {
            return false;
        }
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            Object value = field.get(target);
            return value instanceof Boolean && (Boolean) value;
        } catch (Throwable t) {
            logOnce("boolean-field-failed-" + target.getClass().getName() + "-" + name,
                    "get boolean field " + name + " failed: " + t);
            return false;
        }
    }

    private String configurationDiffToStringCompat(int diff) {
        try {
            Method method = Configuration.class.getDeclaredMethod(
                    "configurationDiffToString",
                    int.class);
            method.setAccessible(true);
            Object value = method.invoke(null, diff);
            return String.valueOf(value);
        } catch (Throwable t) {
            logOnce("configuration-diff-string-failed",
                    "Configuration.configurationDiffToString failed: " + t);
            return "0x" + Integer.toHexString(diff);
        }
    }

    private Object monitorGestureInputCompat(String name, int displayId) throws Exception {
        try {
            Class<?> inputManagerGlobal = Class.forName("android.hardware.input.InputManagerGlobal");
            Method getInstance = inputManagerGlobal.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            Object global = getInstance.invoke(null);
            Method monitorGestureInput = inputManagerGlobal.getDeclaredMethod(
                    "monitorGestureInput",
                    String.class,
                    int.class);
            monitorGestureInput.setAccessible(true);
            Object monitor = monitorGestureInput.invoke(global, name, displayId);
            if (monitor != null) {
                logOnce("input-monitor-global",
                        "InputMonitorCompat using InputManagerGlobal reflection");
                return monitor;
            }
        } catch (Throwable t) {
            logOnce("input-monitor-global-failed",
                    "InputManagerGlobal.monitorGestureInput failed: " + t);
        }

        Class<?> inputManager = Class.forName("android.hardware.input.InputManager");
        Method getInstance = inputManager.getDeclaredMethod("getInstance");
        getInstance.setAccessible(true);
        Object manager = getInstance.invoke(null);
        Method monitorGestureInput = inputManager.getDeclaredMethod(
                "monitorGestureInput",
                String.class,
                int.class);
        monitorGestureInput.setAccessible(true);
        Object monitor = monitorGestureInput.invoke(manager, name, displayId);
        if (monitor == null) {
            throw new IllegalStateException("monitorGestureInput returned null");
        }
        logOnce("input-monitor-manager",
                "InputMonitorCompat using InputManager reflection");
        return monitor;
    }

    private void hookLawnchairTouchInteractionService(ClassLoader loader) {
        if (!hookOnceInProcess("lawnchair-touch-interaction-service")) {
            return;
        }

        try {
            Class<?> touchInteractionService = Class.forName(
                    "com.android.quickstep.TouchInteractionService",
                    false,
                    loader);
            XposedHelpers.findAndHookMethod(
                    touchInteractionService,
                    "onBind",
                    Intent.class,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            Object binder = getFieldOrNull(param.thisObject, "mTISBinder");
                            logOnce("touch-interaction-onBind",
                                    "replace TouchInteractionService.onBind without Service.getUserId");
                            return binder;
                        }
                    });
            logInfo("hooked Lawnchair TouchInteractionService compatibility");
        } catch (Throwable t) {
            logOnce("lawnchair-touch-interaction-hook-failed",
                    "hook Lawnchair TouchInteractionService failed: " + t);
        }
    }

    private boolean isGestureNavTaskbarContext(Object taskbarInsetsController) {
        Object context = getFieldOrNull(taskbarInsetsController, "context");
        if (context == null) {
            return false;
        }
        try {
            Method isGestureNav = context.getClass().getMethod("isGestureNav");
            Object value = isGestureNav.invoke(context);
            return value instanceof Boolean && (Boolean) value;
        } catch (Throwable t) {
            logOnce("taskbar-isGestureNav-failed",
                    "TaskbarInsetsController.context.isGestureNav failed: " + t);
            return false;
        }
    }

    private Object newInsetsFrameProvidersCompat(Object owner, int navFlags, boolean applyNavFlags) {
        try {
            int navigationBars = windowInsetsType("navigationBars");
            int tappableElement = windowInsetsType("tappableElement");
            int mandatorySystemGestures = windowInsetsType("mandatorySystemGestures");
            int systemGestures = windowInsetsType("systemGestures");
            Object nav = newInsetsFrameProviderCompat(owner, 0, navigationBars);
            if (applyNavFlags) {
                setInsetsFrameProviderFlags(nav, navFlags, 11);
            }
            Object tappable = newInsetsFrameProviderCompat(owner, 0, tappableElement);
            Object mandatory = newInsetsFrameProviderCompat(owner, 0, mandatorySystemGestures);
            Object left = setInsetsFrameProviderSource(
                    newInsetsFrameProviderCompat(owner, 0, systemGestures),
                    0);
            Object right = setInsetsFrameProviderSource(
                    newInsetsFrameProviderCompat(owner, 1, systemGestures),
                    0);
            Class<?> providerClass = Class.forName("android.view.InsetsFrameProvider");
            Object providers = Array.newInstance(providerClass, 5);
            Array.set(providers, 0, nav);
            Array.set(providers, 1, tappable);
            Array.set(providers, 2, mandatory);
            Array.set(providers, 3, left);
            Array.set(providers, 4, right);
            return providers;
        } catch (Throwable t) {
            logOnce("create-insets-frame-providers-failed",
                    "create compatible InsetsFrameProvider array failed: " + t);
            return emptyInsetsFrameProviderArray();
        }
    }

    private Object newInsetsFrameProviderCompat(Object owner, int index, int type) throws Exception {
        Class<?> providerClass = Class.forName("android.view.InsetsFrameProvider");
        for (Constructor<?> constructor : providerClass.getDeclaredConstructors()) {
            Class<?>[] parameters = constructor.getParameterTypes();
            if (parameters.length == 3
                    && parameters[1] == int.class
                    && parameters[2] == int.class
                    && owner != null
                    && parameters[0].isAssignableFrom(owner.getClass())) {
                constructor.setAccessible(true);
                return constructor.newInstance(owner, index, type);
            }
        }
        throw new NoSuchMethodException("compatible InsetsFrameProvider(owner,int,int)");
    }

    private int windowInsetsType(String methodName) throws Exception {
        Class<?> typeClass = Class.forName("android.view.WindowInsets$Type");
        Method method = typeClass.getMethod(methodName);
        method.setAccessible(true);
        Object result = method.invoke(null);
        return result instanceof Integer ? (Integer) result : 0;
    }

    private Object setInsetsFrameProviderSource(Object provider, int source) {
        try {
            Method method = provider.getClass().getMethod("setSource", int.class);
            method.setAccessible(true);
            Object result = method.invoke(provider, source);
            return result != null ? result : provider;
        } catch (Throwable t) {
            logOnce("set-insets-frame-provider-source-failed",
                    "InsetsFrameProvider.setSource failed: " + t);
            return provider;
        }
    }

    private void setInsetsFrameProviderFlags(Object provider, int flags, int mask) {
        try {
            Method method = provider.getClass().getMethod("setFlags", int.class, int.class);
            method.setAccessible(true);
            method.invoke(provider, flags, mask);
        } catch (Throwable t) {
            logOnce("set-insets-frame-provider-flags-failed",
                    "InsetsFrameProvider.setFlags failed: " + t);
        }
    }

    private Object emptyInsetsFrameProviderArray() {
        try {
            Class<?> providerClass = Class.forName("android.view.InsetsFrameProvider");
            return Array.newInstance(providerClass, 0);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private Object getFieldOrNull(Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (Throwable t) {
            logOnce("get-field-failed-" + target.getClass().getName() + "-" + name,
                    "get field " + name + " failed: " + t);
            return null;
        }
    }

    private void hookLawnchairGestureExclusionManager(ClassLoader loader) {
        if (!hookOnceInProcess("lawnchair-gesture-exclusion-manager")) {
            return;
        }

        try {
            Class<?> manager = Class.forName(
                    "com.android.quickstep.util.GestureExclusionManager",
                    false,
                    loader);
            Class<?> listener = Class.forName(
                    "com.android.quickstep.util.GestureExclusionManager$ExclusionListener",
                    false,
                    loader);

            XposedBridge.hookAllConstructors(manager, new XC_MethodReplacement() {
                @Override
                protected Object replaceHookedMethod(MethodHookParam param) {
                    trySetField(param.thisObject, "windowManager",
                            param.args != null && param.args.length > 0 ? param.args[0] : null);
                    trySetField(param.thisObject, "listeners", new java.util.ArrayList<>());
                    trySetField(param.thisObject, "exclusionListener", null);
                    logOnce("lawnchair-gesture-exclusion-constructor",
                            "skip GestureExclusionManager listener using incompatible ISystemGestureExclusionListener.Stub");
                    return null;
                }
            });

            XposedHelpers.findAndHookMethod(
                    manager,
                    "addListener",
                    listener,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            logOnce("lawnchair-gesture-exclusion-addListener",
                                    "ignore GestureExclusionManager.addListener on incompatible framework stub");
                            return null;
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    manager,
                    "removeListener",
                    listener,
                    XC_MethodReplacement.DO_NOTHING);

            XposedHelpers.findAndHookMethod(
                    manager,
                    "getExclusionListener",
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            return null;
                        }
                    });

            logInfo("hooked Lawnchair GestureExclusionManager compatibility");
        } catch (Throwable t) {
            logOnce("lawnchair-gesture-exclusion-hook-failed",
                    "hook Lawnchair GestureExclusionManager failed: " + t);
        }
    }

    private void hookRecentsConfigString(String ownerPackage) {
        if (!hookOnceInProcess("recents-config-" + ownerPackage)) {
            return;
        }

        try {
            XposedHelpers.findAndHookMethod(
                    Resources.class,
                    "getString",
                    int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            int id = (Integer) param.args[0];
                            if (isRecentsConfigResource(param.thisObject, id)) {
                                logOnce("resource-recents-" + ownerPackage,
                                        "override config_recentsComponentName in "
                                                + ownerPackage + " -> " + targetComponentText());
                                param.setResult(targetComponentText());
                            }
                        }
                    });
            logInfo("hooked recents config resource for " + ownerPackage);
        } catch (Throwable t) {
            logError("hook recents config resource failed for " + ownerPackage, t);
        }
    }

    private static boolean isRecentsConfigResource(Object resourcesObject, int id) {
        if (id == CONFIG_RECENTS_COMPONENT_ID) {
            return true;
        }
        if (!(resourcesObject instanceof Resources)) {
            return false;
        }
        try {
            Resources resources = (Resources) resourcesObject;
            return "android".equals(resources.getResourcePackageName(id))
                    && "string".equals(resources.getResourceTypeName(id))
                    && "config_recentsComponentName".equals(resources.getResourceEntryName(id));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void hookSystemServer(ClassLoader reportedLoader) {
        if (SYSTEM_SERVER_HOOKED.get()) {
            return;
        }

        for (ClassLoader loader : candidateLoaders(reportedLoader)) {
            try {
                Class<?> atms = XposedHelpers.findClass(
                        "com.android.server.wm.ActivityTaskManagerService",
                        loader);
                XposedHelpers.findAndHookMethod(
                        atms,
                        "enforceTaskPermission",
                        String.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                int uid = Binder.getCallingUid();
                                String function = String.valueOf(param.args[0]);
                                if (isTargetUid(uid)) {
                                    logOnce("bypass-enforce-" + uid + "-" + function,
                                            "bypass enforceTaskPermission function=" + function
                                                    + " uid=" + uid);
                                    param.setResult(null);
                                }
                            }
                        });

                XposedHelpers.findAndHookMethod(
                        atms,
                        "checkPermission",
                        String.class,
                        int.class,
                        int.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                String permission = String.valueOf(param.args[0]);
                                int uid = (Integer) param.args[2];
                                if (isTaskPermission(permission) && isTargetUid(uid)) {
                                    logOnce("grant-" + uid + "-" + permission,
                                            "allow " + permission + " for uid=" + uid);
                                    param.setResult(0);
                                }
                            }
                        });

                XposedHelpers.findAndHookMethod(
                        atms,
                        "checkCallingPermission",
                        String.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                String permission = String.valueOf(param.args[0]);
                                int uid = Binder.getCallingUid();
                                if (isTaskPermission(permission) && isTargetUid(uid)) {
                                    logOnce("grant-calling-" + uid + "-" + permission,
                                            "allow calling " + permission + " for uid=" + uid);
                                    param.setResult(0);
                                }
                            }
                        });

                try {
                    Class<?> ams = XposedHelpers.findClass(
                            "com.android.server.am.ActivityManagerService",
                            loader);
                    XposedHelpers.findAndHookMethod(
                            ams,
                            "enforceCallingPermission",
                            String.class,
                            String.class,
                            new XC_MethodHook() {
                                @Override
                                protected void beforeHookedMethod(MethodHookParam param) {
                                    String permission = String.valueOf(param.args[0]);
                                    int uid = Binder.getCallingUid();
                                    if (isTaskPermission(permission) && isTargetUid(uid)) {
                                        String function = String.valueOf(param.args[1]);
                                        logOnce("ams-grant-task-permission-" + uid
                                                        + "-" + permission + "-" + function,
                                                "allow AMS " + permission + " function="
                                                        + function + " uid=" + uid);
                                        param.setResult(null);
                                    }
                                }
                            });
                } catch (Throwable t) {
                    logOnce("ams-hook-failed", "AMS permission hook failed: " + t);
                }

                XposedHelpers.findAndHookMethod(
                        atms,
                        "isCallerRecents",
                        int.class,
                        recentsPredicateHook("ATMS.isCallerRecents"));
                hookCloseSystemDialogsChecks(atms);

                Class<?> contextImpl = XposedHelpers.findClass("android.app.ContextImpl", loader);
                StringBuilder contextTaskSeen = new StringBuilder();
                int contextTaskHooks = hookContextPermissionMethods(
                        "android.app.ContextImpl",
                        loader,
                        "system_server.ContextImpl",
                        contextTaskSeen);
                logOnce("system-context-task-hooks",
                        "hooked system_server task permission checks count="
                                + contextTaskHooks + " methods=" + contextTaskSeen);
                XposedHelpers.findAndHookMethod(
                        contextImpl,
                        "checkCallingOrSelfPermission",
                        String.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                String permission = String.valueOf(param.args[0]);
                                int uid = Binder.getCallingUid();
                                if (isInputPermission(permission) && isInputConsumerAllowedUid(uid)) {
                                    logOnce("grant-input-permission-" + uid + "-" + permission,
                                            "allow " + permission + " for uid=" + uid);
                                    param.setResult(0);
                                }
                            }
                        });
                XposedHelpers.findAndHookMethod(
                        contextImpl,
                        "checkCallingPermission",
                        String.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                String permission = String.valueOf(param.args[0]);
                                int uid = Binder.getCallingUid();
                                if (isInputPermission(permission) && isInputConsumerAllowedUid(uid)) {
                                    logOnce("grant-calling-input-permission-" + uid + "-" + permission,
                                            "allow calling " + permission + " for uid=" + uid);
                                    param.setResult(0);
                                }
                            }
                        });
                XposedHelpers.findAndHookMethod(
                        contextImpl,
                        "enforceCallingOrSelfPermission",
                        String.class,
                        String.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                String permission = String.valueOf(param.args[0]);
                                int uid = Binder.getCallingUid();
                                if (isInputPermission(permission) && isInputConsumerAllowedUid(uid)) {
                                    logOnce("enforce-input-permission-" + uid + "-" + permission,
                                            "allow enforce " + permission + " for uid=" + uid);
                                    param.setResult(null);
                                }
                            }
                        });
                XposedHelpers.findAndHookMethod(
                        contextImpl,
                        "enforceCallingPermission",
                        String.class,
                        String.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                String permission = String.valueOf(param.args[0]);
                                int uid = Binder.getCallingUid();
                                if (isInputPermission(permission) && isInputConsumerAllowedUid(uid)) {
                                    logOnce("enforce-calling-input-permission-" + uid + "-" + permission,
                                            "allow enforce calling " + permission + " for uid=" + uid);
                                    param.setResult(null);
                                }
                            }
                        });

                Class<?> recentTasks = XposedHelpers.findClass(
                        "com.android.server.wm.RecentTasks",
                        loader);
                XposedHelpers.findAndHookMethod(
                        recentTasks,
                        "loadRecentsComponent",
                        Resources.class,
                        new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                forceRecentTasksFields(param.thisObject, "loadRecentsComponent");
                            }
                        });

                XposedHelpers.findAndHookMethod(
                        recentTasks,
                        "onSystemReadyLocked",
                        new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                forceRecentTasksFields(param.thisObject, "onSystemReadyLocked");
                            }
                        });

                XposedHelpers.findAndHookMethod(
                        recentTasks,
                        "getRecentsComponent",
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                param.setResult(targetComponent());
                            }
                        });

                XposedHelpers.findAndHookMethod(
                        recentTasks,
                        "getRecentsComponentUid",
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                int uid = getTargetUid(0);
                                if (uid > 0) {
                                    param.setResult(uid);
                                }
                            }
                        });

                XposedHelpers.findAndHookMethod(
                        recentTasks,
                        "isRecentsComponent",
                        ComponentName.class,
                        int.class,
                        new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (targetComponent().equals(param.args[0])
                                        && isTargetUid((Integer) param.args[1])) {
                                    logOnce("RecentTasks.isRecentsComponent-" + param.args[1],
                                            "RecentTasks.isRecentsComponent -> true for "
                                                    + targetComponentText() + " uid=" + param.args[1]);
                                    param.setResult(true);
                                }
                            }
                        });

                XposedHelpers.findAndHookMethod(
                        recentTasks,
                        "isCallerRecents",
                        int.class,
                        recentsPredicateHook("RecentTasks.isCallerRecents"));

                SYSTEM_SERVER_HOOKED.set(true);
                logInfo("legacy minimal system_server hooks installed for " + targetPackage()
                        + " loader=" + loader);
                return;
            } catch (Throwable t) {
                logOnce("system-hook-failed-" + loader,
                        "system_server hook attempt failed loader=" + loader + " error=" + t);
            }
        }
    }

    private XC_MethodHook recentsPredicateHook(String label) {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                int uid = (Integer) param.args[0];
                if (isTargetUid(uid)) {
                    logOnce(label + "-" + uid, label + " -> true for uid=" + uid);
                    param.setResult(true);
                }
            }
        };
    }

    private void hookCloseSystemDialogsChecks(Class<?> atms) {
        int hooked = 0;
        for (Method method : atms.getDeclaredMethods()) {
            if (!"checkCanCloseSystemDialogs".equals(method.getName())) {
                continue;
            }
            try {
                method.setAccessible(true);
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        int uid = findTargetUidArgument(param.args);
                        if (uid <= 0) {
                            return;
                        }
                        logOnce("atms-close-system-dialogs-" + uid,
                                "allow closeSystemDialogs uid=" + uid);
                        setSuccessfulResult(method, param);
                    }
                });
                hooked++;
            } catch (Throwable t) {
                logOnce("atms-close-system-dialogs-hook-failed-"
                                + method.getParameterTypes().length,
                        "hook checkCanCloseSystemDialogs failed: " + t);
            }
        }
        logOnce("atms-close-system-dialogs-hooks",
                "hooked checkCanCloseSystemDialogs overloads=" + hooked);
    }

    private int findTargetUidArgument(Object[] args) {
        if (args == null) {
            return -1;
        }
        for (Object arg : args) {
            if (arg instanceof Integer) {
                int value = (Integer) arg;
                if (isTargetUid(value)) {
                    return value;
                }
            }
        }
        return -1;
    }

    private static void setSuccessfulResult(Method method, XC_MethodHook.MethodHookParam param) {
        Class<?> returnType = method.getReturnType();
        if (returnType == boolean.class) {
            param.setResult(true);
        } else if (returnType == int.class) {
            param.setResult(0);
        } else {
            param.setResult(null);
        }
    }

    private static boolean isSecuritySettingsThrowable(Throwable throwable) {
        return throwable instanceof SecurityException
                && throwable.getMessage() != null
                && throwable.getMessage().contains("Settings key:");
    }

    private static String findSecureSettingsKey(Object[] args, Throwable throwable) {
        if (args != null) {
            for (Object arg : args) {
                if (arg instanceof String && isRestrictedSecureFallbackKey((String) arg)) {
                    return (String) arg;
                }
            }
            for (Object arg : args) {
                if (arg instanceof String) {
                    return (String) arg;
                }
            }
        }
        if (throwable == null || throwable.getMessage() == null) {
            return null;
        }
        String message = throwable.getMessage();
        int start = message.indexOf('<');
        int end = message.indexOf('>', start + 1);
        if (start >= 0 && end > start + 1) {
            return message.substring(start + 1, end);
        }
        return null;
    }

    private static boolean isCloseSystemDialogsThrowable(Throwable throwable) {
        if (!(throwable instanceof SecurityException) || throwable.getMessage() == null) {
            return false;
        }
        String message = throwable.getMessage();
        return message.contains("CLOSE_SYSTEM_DIALOGS")
                || message.contains(PERMISSION_CLOSE_SYSTEM_DIALOGS)
                || message.contains("closeSystemDialogs");
    }

    private static Integer secureIntFallback(String key, Integer defaultValue) {
        if (key == null) {
            return null;
        }
        switch (key) {
            case "nav_bar_kids_mode":
            case "one_handed_mode_enabled":
            case "one_handed_mode_activated":
            case "swipe_bottom_to_notification_enabled":
            case "accessibility_button_mode":
            case "accessibility_floating_menu_fade_enabled":
            case "accessibility_floating_menu_icon_type":
            case "accessibility_floating_menu_size":
            case "accessibility_floating_menu_migration_tooltip_prompt":
                return defaultValue != null ? defaultValue : 0;
            default:
                return defaultValue != null ? defaultValue : 0;
        }
    }

    private static boolean isRestrictedSecureFallbackKey(String key) {
        if (key == null) {
            return false;
        }
        switch (key) {
            case "nav_bar_kids_mode":
            case "one_handed_mode_enabled":
            case "one_handed_mode_activated":
            case "swipe_bottom_to_notification_enabled":
            case "accessibility_button_mode":
            case "accessibility_button_targets":
            case "accessibility_shortcut_target_service":
            case "accessibility_floating_menu_fade_enabled":
            case "accessibility_floating_menu_icon_type":
            case "accessibility_floating_menu_size":
            case "accessibility_floating_menu_migration_tooltip_prompt":
                return true;
            default:
                return false;
        }
    }

    private static String secureStringFallback(String key) {
        if ("accessibility_button_targets".equals(key)
                || "accessibility_shortcut_target_service".equals(key)) {
            return "";
        }
        return key != null ? "0" : null;
    }

    private void forceRecentTasksFields(Object recentTasks, String source) {
        if (recentTasks == null) {
            return;
        }
        try {
            int uid = getTargetUid(0);
            if (uid <= 0) {
                logOnce("force-fields-no-uid", "cannot resolve uid for " + targetPackage());
                return;
            }
            trySetField(recentTasks, "mRecentsComponent", targetComponent());
            trySetField(recentTasks, "mRecentsUid", uid);
            trySetField(recentTasks, "mFeatureId", null);
            logOnce("force-fields-" + source,
                    "forced RecentTasks recents component=" + targetComponentText()
                            + " uid=" + uid + " source=" + source);
        } catch (Throwable t) {
            logOnce("force-fields-failed", "force RecentTasks fields failed: " + t);
        }
    }

    private static void trySetField(Object target, String name, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Throwable t) {
            logOnce("set-field-failed-" + name, "set field " + name + " failed: " + t);
        }
    }

    private static String targetPackage() {
        return DEFAULT_TARGET_PACKAGE;
    }

    private static String rememberTargetPackage(String packageName, String source) {
        if (packageName == null || packageName.isEmpty()) {
            return targetPackage();
        }
        String old = RESOLVED_TARGET_PACKAGE.getAndSet(packageName);
        if (!packageName.equals(old)) {
            UID_MATCH_CACHE.clear();
            INPUT_CONSUMER_UID_MATCH_CACHE.clear();
            PACKAGE_UID_CACHE.clear();
            logOnce("target-package-" + source + "-" + packageName,
                    "selected Lawnchair QuickStep package=" + packageName
                            + " source=" + source + " previous=" + old);
        }
        return packageName;
    }

    private static String resolveTargetPackage() {
        Context context = getAnyContext();
        if (context == null) {
            return null;
        }

        String homePackage = resolveHomeQuickstepPackage(context);
        if (homePackage != null) {
            return homePackage;
        }

        return findInstalledLawnchairQuickstepPackage(context);
    }

    private static String resolveHomeQuickstepPackage(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) {
                return null;
            }
            Intent homeIntent = new Intent(Intent.ACTION_MAIN);
            homeIntent.addCategory(Intent.CATEGORY_HOME);

            ResolveInfo resolved = pm.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY);
            String resolvedPackage = resolveInfoPackage(resolved);
            if (isSupportedInstalledLawnchairPackage(resolvedPackage, context, false)) {
                return resolvedPackage;
            }

            List<ResolveInfo> homes = pm.queryIntentActivities(homeIntent, 0);
            if (homes != null) {
                for (ResolveInfo info : homes) {
                    String packageName = resolveInfoPackage(info);
                    if (isSupportedInstalledLawnchairPackage(packageName, context, false)) {
                        return packageName;
                    }
                }
            }
        } catch (Throwable t) {
            logOnce("resolve-home-target-failed", "resolve home QuickStep package failed: " + t);
        }
        return null;
    }

    private static String findInstalledLawnchairQuickstepPackage(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) {
                return null;
            }
            if (isSupportedInstalledLawnchairPackage(DEFAULT_TARGET_PACKAGE, context, false)) {
                return DEFAULT_TARGET_PACKAGE;
            }
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            if (apps == null) {
                return null;
            }
            for (ApplicationInfo app : apps) {
                if (app == null || app.packageName == null) {
                    continue;
                }
                if (isSupportedInstalledLawnchairPackage(app.packageName, context, false)) {
                    return app.packageName;
                }
            }
        } catch (Throwable t) {
            logOnce("find-installed-target-failed",
                    "find installed Lawnchair QuickStep package failed: " + t);
        }
        return null;
    }

    private static boolean isLoadedLawnchairQuickstepPackage(String packageName, ClassLoader loader) {
        if (!isCandidateTargetPackage(packageName)) {
            return false;
        }
        boolean hasQuickstepClasses = classExists(TARGET_ACTIVITY, loader)
                && classExists(TARGET_SERVICE, loader);
        if (!hasQuickstepClasses) {
            return false;
        }
        if (classExists(LAWNCHAIR_APP_CLASS, loader)
                || classExists(LAWNCHAIR_OVERVIEW_ACTIONS_CLASS, loader)) {
            return true;
        }
        return looksLikeLawnchairPackage(packageName);
    }

    private static boolean isSupportedInstalledLawnchairPackage(
            String packageName,
            Context context,
            boolean allowAnyHomeQuickstep) {
        if (!isCandidateTargetPackage(packageName)) {
            return false;
        }
        if (context == null) {
            return looksLikeLawnchairPackage(packageName);
        }
        try {
            PackageManager pm = context.getPackageManager();
            boolean hasQuickstepComponents = hasComponent(pm, packageName, TARGET_ACTIVITY, true)
                    && hasComponent(pm, packageName, TARGET_SERVICE, false);
            if (!hasQuickstepComponents) {
                return false;
            }
            return looksLikeLawnchairPackage(packageName) || allowAnyHomeQuickstep;
        } catch (Throwable t) {
            logOnce("installed-target-check-failed-" + packageName,
                    "check installed QuickStep package failed package="
                            + packageName + " error=" + t);
            return false;
        }
    }

    private static boolean hasComponent(
            PackageManager pm,
            String packageName,
            String className,
            boolean activity) {
        try {
            ComponentName component = new ComponentName(packageName, className);
            if (activity) {
                pm.getActivityInfo(component, 0);
            } else {
                pm.getServiceInfo(component, 0);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean classExists(String className, ClassLoader loader) {
        if (loader == null) {
            return false;
        }
        try {
            Class.forName(className, false, loader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isCandidateTargetPackage(String packageName) {
        return packageName != null
                && !packageName.isEmpty()
                && !"android".equals(packageName)
                && !"system".equals(packageName)
                && !SYSTEMUI_PACKAGE.equals(packageName)
                && !STOCK_PACKAGE.equals(packageName)
                && !"dev.codex.qsrecentscompat".equals(packageName);
    }

    private static boolean looksLikeLawnchairPackage(String packageName) {
        return packageName != null
                && packageName.toLowerCase(java.util.Locale.ROOT).contains("lawnchair");
    }

    private static String resolveInfoPackage(ResolveInfo info) {
        if (info == null || info.activityInfo == null) {
            return null;
        }
        return info.activityInfo.packageName;
    }

    private static Context getAnyContext() {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method currentApplication = activityThread.getDeclaredMethod("currentApplication");
            currentApplication.setAccessible(true);
            Object app = currentApplication.invoke(null);
            if (app instanceof Context) {
                return (Context) app;
            }
        } catch (Throwable ignored) {
        }

        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method currentActivityThread = activityThread.getDeclaredMethod("currentActivityThread");
            currentActivityThread.setAccessible(true);
            Object thread = currentActivityThread.invoke(null);
            if (thread == null) {
                return null;
            }
            Method getSystemContext = activityThread.getDeclaredMethod("getSystemContext");
            getSystemContext.setAccessible(true);
            Object context = getSystemContext.invoke(thread);
            return context instanceof Context ? (Context) context : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ComponentName targetComponent() {
        return new ComponentName(targetPackage(), TARGET_ACTIVITY);
    }

    private static ComponentName targetServiceComponent() {
        return new ComponentName(targetPackage(), TARGET_SERVICE);
    }

    private static String targetComponentText() {
        return targetComponent().flattenToShortString();
    }

    private static String targetServiceComponentText() {
        return targetServiceComponent().flattenToShortString();
    }

    private static String describeIntent(Intent intent) {
        if (intent == null) {
            return "<null>";
        }
        ComponentName component = intent.getComponent();
        String componentText = component != null ? component.flattenToShortString() : "<none>";
        return "{action=" + intent.getAction()
                + " pkg=" + intent.getPackage()
                + " cmp=" + componentText + "}";
    }

    private static String intentKey(Intent intent) {
        if (intent == null) {
            return "null";
        }
        ComponentName component = intent.getComponent();
        return String.valueOf(intent.getAction())
                + "|pkg=" + String.valueOf(intent.getPackage())
                + "|cmp=" + (component != null ? component.flattenToShortString() : "none");
    }

    private int getTargetUid(int userId) {
        return getUidForPackage(targetPackage(), userId);
    }

    private int getUidForPackage(String packageName, int userId) {
        if (packageName == null || packageName.isEmpty()) {
            return -1;
        }
        String cacheKey = userId + ":" + packageName;
        Integer cached = PACKAGE_UID_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        if (Boolean.TRUE.equals(UID_LOOKUP_IN_PROGRESS.get())) {
            return -1;
        }
        UID_LOOKUP_IN_PROGRESS.set(true);
        try {
            Class<?> appGlobals = Class.forName("android.app.AppGlobals");
            Object packageManager = appGlobals.getDeclaredMethod("getPackageManager").invoke(null);
            if (packageManager == null) {
                return -1;
            }
            ApplicationInfo info;
            try {
                Method getApplicationInfo = packageManager.getClass()
                        .getMethod("getApplicationInfo", String.class, long.class, int.class);
                info = (ApplicationInfo) getApplicationInfo.invoke(packageManager, packageName, 0L, userId);
            } catch (NoSuchMethodException ignored) {
                Method getApplicationInfo = packageManager.getClass()
                        .getMethod("getApplicationInfo", String.class, int.class, int.class);
                info = (ApplicationInfo) getApplicationInfo.invoke(packageManager, packageName, 0, userId);
            }
            int uid = info != null ? info.uid : -1;
            if (uid > 0) {
                PACKAGE_UID_CACHE.put(cacheKey, uid);
            }
            return uid;
        } catch (Throwable t) {
            logOnce("package-uid-failed-" + packageName,
                    "get uid failed package=" + packageName + " error=" + t);
            return -1;
        } finally {
            UID_LOOKUP_IN_PROGRESS.set(false);
        }
    }

    private static Set<ClassLoader> candidateLoaders(ClassLoader reportedLoader) {
        LinkedHashSet<ClassLoader> loaders = new LinkedHashSet<>();
        addLoader(loaders, reportedLoader);
        addLoader(loaders, Thread.currentThread().getContextClassLoader());
        addLoader(loaders, ClassLoader.getSystemClassLoader());
        addLoader(loaders, LegacyToastEntry.class.getClassLoader());
        return loaders;
    }

    private static void addLoader(Set<ClassLoader> loaders, ClassLoader loader) {
        if (loader != null) {
            loaders.add(loader);
        }
    }

    private static boolean hookOnceInProcess(String key) {
        return LOGGED_EVENTS.add("hook-once-pid-" + android.os.Process.myPid() + "-" + key);
    }

    private static boolean isTaskPermission(String permission) {
        return PERMISSION_MANAGE_TASKS.equals(permission)
                || PERMISSION_MANAGE_STACKS.equals(permission)
                || PERMISSION_READ_FRAME_BUFFER.equals(permission)
                || PERMISSION_CONTROL_REMOTE_APP_TRANSITION_ANIMATIONS.equals(permission)
                || PERMISSION_CLOSE_SYSTEM_DIALOGS.equals(permission)
                || PERMISSION_START_TASKS_FROM_RECENTS.equals(permission);
    }

    private static boolean isInputPermission(String permission) {
        return PERMISSION_INPUT_CONSUMER.equals(permission)
                || PERMISSION_MONITOR_INPUT.equals(permission);
    }

    private boolean isTargetUid(int uid) {
        if (uid <= 10000) {
            return false;
        }
        Boolean cached = UID_MATCH_CACHE.get(uid);
        if (cached != null) {
            return cached;
        }
        boolean matches = uidOwnsTargetPackage(uid);
        UID_MATCH_CACHE.put(uid, matches);
        if (matches) {
            logOnce("uid-match-" + uid, "matched " + targetPackage() + " uid=" + uid);
        }
        return matches;
    }

    private boolean isInputConsumerAllowedUid(int uid) {
        if (uid <= 10000) {
            return false;
        }
        Boolean cached = INPUT_CONSUMER_UID_MATCH_CACHE.get(uid);
        if (cached != null) {
            return cached;
        }
        boolean matches = uidOwnsTargetPackage(uid) || uidOwnsPackage(uid, STOCK_PACKAGE);
        INPUT_CONSUMER_UID_MATCH_CACHE.put(uid, matches);
        if (matches) {
            logOnce("input-consumer-uid-match-" + uid,
                    "matched input consumer uid=" + uid);
        }
        return matches;
    }

    private boolean uidOwnsTargetPackage(int uid) {
        String currentTarget = targetPackage();
        int targetUid = getUidForPackage(currentTarget, 0);
        if (targetUid > 0) {
            return uid == targetUid;
        }
        if (android.os.Process.myUid() == 1000) {
            return false;
        }
        try {
            String[] packages = packagesForUid(uid);
            if (packages == null) {
                return false;
            }
            for (String packageName : packages) {
                if (currentTarget.equals(packageName)) {
                    return true;
                }
                if (isSupportedInstalledLawnchairPackage(packageName, getAnyContext(), false)) {
                    rememberTargetPackage(packageName, "uid-" + uid);
                    return true;
                }
            }
        } catch (Throwable t) {
            logOnce("uid-lookup-failed", "getPackagesForUid failed: " + t);
        }
        return false;
    }

    private boolean uidOwnsPackage(int uid, String expectedPackage) {
        int expectedUid = getUidForPackage(expectedPackage, 0);
        if (expectedUid > 0) {
            return uid == expectedUid;
        }
        if (android.os.Process.myUid() == 1000) {
            return false;
        }
        try {
            String[] packages = packagesForUid(uid);
            if (packages == null) {
                return false;
            }
            for (String packageName : packages) {
                if (expectedPackage.equals(packageName)) {
                    return true;
                }
            }
        } catch (Throwable t) {
            logOnce("uid-lookup-failed", "getPackagesForUid failed: " + t);
        }
        return false;
    }

    private String[] packagesForUid(int uid) throws ReflectiveOperationException {
        if (Boolean.TRUE.equals(UID_LOOKUP_IN_PROGRESS.get())) {
            return null;
        }
        UID_LOOKUP_IN_PROGRESS.set(true);
        try {
            return packagesForUidUnguarded(uid);
        } finally {
            UID_LOOKUP_IN_PROGRESS.set(false);
        }
    }

    private String[] packagesForUidUnguarded(int uid) throws ReflectiveOperationException {
        Class<?> appGlobals = Class.forName("android.app.AppGlobals");
        Object packageManager = appGlobals.getDeclaredMethod("getPackageManager").invoke(null);
        if (packageManager == null) {
            return null;
        }
        Method getPackagesForUid = packageManager.getClass().getMethod("getPackagesForUid", int.class);
        return (String[]) getPackagesForUid.invoke(packageManager, uid);
    }

    private void notifyInjected(Context context, String loadedPackageName) {
        if (!NOTIFIED.compareAndSet(false, true)) {
            return;
        }

        Context appContext = context.getApplicationContext();
        Context toastContext = appContext != null ? appContext : context;
        String packageName = safePackageName(toastContext, loadedPackageName);
        String processName = currentProcessName();
        String message = "QuickSwitch 适配注入成功: " + packageName;

        logInfo("injected package=" + packageName
                + " process=" + processName
                + " classLoader=" + context.getClassLoader());

        showToast(toastContext, message);
    }

    private void showToast(Context context, String message) {
        String display = message.length() > 200 ? message.substring(0, 200) + "..." : message;
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                Toast.makeText(context, display, Toast.LENGTH_LONG).show();
            } catch (Throwable t) {
                logError("failed to show toast", t);
            }
        });
    }

    private static boolean isSystemServerPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        return android.os.Process.myUid() == 1000
                && ("android".equals(lpparam.packageName) || "system".equals(lpparam.packageName));
    }

    private static boolean isRecentsConfigOwner(String packageName) {
        return targetPackage().equals(packageName)
                || SYSTEMUI_PACKAGE.equals(packageName)
                || STOCK_PACKAGE.equals(packageName);
    }

    private static String safePackageName(Context context, String fallback) {
        try {
            String packageName = context.getPackageName();
            return packageName != null ? packageName : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String currentProcessName() {
        try {
            return Application.getProcessName();
        } catch (Throwable ignored) {
            return "<unknown>";
        }
    }

    private static void logInfo(String message) {
        Log.i(TAG, message);
        XposedBridge.log(TAG + ": " + message);
    }

    private static void logError(String message, Throwable throwable) {
        Log.e(TAG, message, throwable);
        XposedBridge.log(TAG + ": " + message + " " + throwable);
    }

    private static void logOnce(String key, String message) {
        if (LOGGED_EVENTS.add(key)) {
            logInfo(message);
        }
    }
}
