package com.maple.dpinviewer;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.TotalCaptureResult;
import android.os.Handler;
import android.os.Bundle;
import android.util.Log;
import java.lang.reflect.Method;
import java.io.File;
import java.util.ArrayList;
import com.maple.dpinviewer.DpinMethods.Key;
import java.util.concurrent.atomic.AtomicBoolean;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

public final class DpinModule extends XposedModule {
    private static final String TAG = "DpinViewerHook";
    private static final AtomicBoolean INSTALLED = new AtomicBoolean();
    private String process;
    private DebugHookHealth health;

    @Override public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        process = param.getProcessName();
        if (BuildConfig.DEBUG) log(Log.INFO, "DpinDebug", "MODULE_LOADED version="
                + BuildConfig.VERSION_NAME + " process=" + process);
    }

    @Override public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        boolean recorder = RecorderEchoHook.TARGET.equals(param.getPackageName());
        if (BuildConfig.DEBUG && (recorder || Protocol.TARGET.equals(param.getPackageName())))
            log(Log.INFO, "DpinDebug", "PACKAGE_LOADED package=" + param.getPackageName() + " process=" + process);
        if ((!Protocol.TARGET.equals(param.getPackageName()) && !recorder)
                || !(param.getPackageName().equals(process)
                || (recorder && (RecorderEchoHook.TARGET + ":core").equals(process)))) return;
        try {
            Method attach = Application.class.getDeclaredMethod("attach", Context.class);
            hook(attach).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                if (INSTALLED.compareAndSet(false, true)) {
                    Context context = (Context) chain.getArg(0);
                    if (recorder) {
                        DebugLog.record(context, "HOOK_ATTACH recorder process=" + process);
                        RecorderEchoHook.install(this, context);
                    } else {
                        if (BuildConfig.DEBUG) {
                            try { health = new DebugHookHealth(this, context); }
                            catch (Throwable error) { DebugLog.record(context, "HEALTH_INIT_FAILED", error); }
                        }
                        install(context);
                    }
                }
                return result;
            });
            Log.i(TAG, "Application.attach hook installed");
        } catch (Throwable error) {
            Log.e(TAG, "attach hook failed", error);
            if (BuildConfig.DEBUG) log(Log.ERROR, "DpinDebug", "ATTACH_HOOK_FAILED", error);
        }
    }

    private void stage(String value) { if (health != null) health.stage(value); }

    private void install(Context context) {
        try {
            // Resolve business classes only after attach, through the target app loader.
            ClassLoader loader = context.getClassLoader();
            stage("DP 结构定位");
            var info = context.getApplicationInfo();
            var apks = new ArrayList<File>();
            apks.add(new File(info.sourceDir));
            if (info.splitSourceDirs != null)
                for (String path : info.splitSourceDirs) apks.add(new File(path));
            DpinMethods symbols = new DpinMethods(apks);
            symbols.resolve(loader);
            if (BuildConfig.DEBUG)
                for (Key key : Key.values()) DebugLog.record(context, "STRUCTURE " + key + "=" + symbols.reference(key));
            DpinBridge bridge = new DpinBridge(context, loader, symbols);
            stage("原厂 Pro 与状态类");
            Class<?> display = loader.loadClass("com.milink.dpin.ui.display.DisplayModeActivity");
            hook(display.getDeclaredMethod("onCreate", Bundle.class)).intercept(chain -> {
                bridge.enterPro();
                return chain.proceed();
            });
            hook(display.getDeclaredMethod("onDestroy")).intercept(chain -> {
                Object result = chain.proceed();
                bridge.exitPro();
                return result;
            });
            hook(symbols.get(Key.STATE_START)).intercept(chain -> {
                bridge.enterPro();
                return chain.proceed();
            });
            hook(symbols.get(Key.STATE_CALLBACK))
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        if (chain.getArg(0) != null) bridge.replayProSignal();
                        return result;
                    });
            stage("预览服务绑定");
            Method bind = loader.loadClass(Protocol.SERVICE).getDeclaredMethod("onBind", Intent.class);
            hook(bind).intercept(chain -> {
                Intent intent = (Intent) chain.getArg(0);
                return intent != null && Protocol.ACTION.equals(intent.getAction())
                        ? bridge.messenger.getBinder() : chain.proceed();
            });

            stage("DP 信号与 USB 事件");
            // Repeated MIPI restarts can make the driver report corrupt input timings.
            hook(symbols.get(Key.SIGNAL)).intercept(chain -> {
                Object result = chain.proceed();
                int[] values = new int[6];
                for (int i = 0; i < values.length; i++) values[i] = (Integer) chain.getArg(i);
                bridge.signal(values);
                return result;
            });

            Method usb = loader.loadClass("com.milink.dpin.hardware.usb.UsbBroadcastReceiver")
                    .getDeclaredMethod("onReceive", Context.class, Intent.class);
            hook(usb).intercept(chain -> {
                Intent intent = (Intent) chain.getArg(1);
                if (bridge.ownsDp && !bridge.nativePro && intent != null
                        && "miui.intent.action.ACTION_USB_DP_IN_STATE_CHANGED".equals(intent.getAction())) {
                    int state = intent.getIntExtra("miui.intent.extra.EXTRA_USB_DP_IN_STATE", -1);
                    // Keep native unplug deduplication in sync while preview consumes the event.
                    symbols.call(Key.USB_REMEMBER, chain.getThisObject(), state);
                    bridge.usb(state);
                    bridge.island.usb(state);
                    return null;
                }
                Object result = chain.proceed();
                if (intent != null && "miui.intent.action.ACTION_USB_DP_IN_STATE_CHANGED".equals(intent.getAction())) {
                    int state = intent.getIntExtra("miui.intent.extra.EXTRA_USB_DP_IN_STATE", -1);
                    bridge.usb(state);
                    bridge.island.usb(state);
                }
                return result;
            });

            stage("相机与采集回调");
            Method openCamera = CameraManager.class.getDeclaredMethod("openCamera", String.class,
                    CameraDevice.StateCallback.class, Handler.class);
            hook(openCamera).intercept(chain -> {
                if (bridge.openingCamera() && "5".equals(chain.getArg(0))) {
                    return chain.proceed(new Object[]{chain.getArg(0),
                            bridge.cameraCallback((CameraDevice.StateCallback) chain.getArg(1)), bridge.worker});
                }
                return chain.proceed();
            });

            // Native DP capture supplies no callback; add one to report received frames.
            Method repeating = Class.forName("android.hardware.camera2.impl.CameraCaptureSessionImpl")
                    .getDeclaredMethod("setRepeatingRequest", CaptureRequest.class,
                            CameraCaptureSession.CaptureCallback.class, Handler.class);
            hook(repeating).intercept(chain -> {
                CameraCaptureSession session = (CameraCaptureSession) chain.getThisObject();
                if (bridge.ownsCamera(session.getDevice()) && chain.getArg(1) == null) {
                    CameraCaptureSession.CaptureCallback callback = new CameraCaptureSession.CaptureCallback() {
                        @Override public void onCaptureCompleted(CameraCaptureSession session,
                                CaptureRequest request, TotalCaptureResult result) { bridge.frame(session); }
                    };
                    bridge.captureRequest(session, (CaptureRequest) chain.getArg(0), callback);
                    return 0;
                }
                return chain.proceed();
            });
            bridge.installDiagnostics(this, loader);
            stage("音频控制类");
            AtomicBoolean sharedAudio = new AtomicBoolean();
            // The native state machine requires success, but preview must not interrupt other media.
            hook(symbols.get(Key.FOCUS_REQUEST)).intercept(chain -> {
                if (bridge.ownsDp && !bridge.nativePro) {
                    sharedAudio.set(true);
                    Log.i(TAG, "preview audio: shared playback, no focus or call mode request");
                    return true;
                }
                return chain.proceed();
            });
            // A preview request acquired neither focus nor a mode owner, so it has nothing to restore.
            hook(symbols.get(Key.FOCUS_ABANDON)).intercept(chain -> {
                if (sharedAudio.getAndSet(false)) return null;
                return chain.proceed();
            });
            hook(symbols.get(Key.AUDIO_START)).intercept(chain -> {
                if (bridge.ownsDp && !bridge.nativePro && !bridge.active) return null;
                Object result = chain.proceed();
                bridge.audioStarted();
                return result;
            });
            Log.i(TAG, "injected package=" + Protocol.TARGET + " native DP bridge ready");
            Log.i("VectorToastModule", "injected package=" + Protocol.TARGET);
            if (health != null) health.ready(bridge.messenger);
        } catch (Throwable error) {
            Log.e(TAG, "DP hook installation failed", error);
            if (health != null) health.fail(error);
            else DebugLog.record(context, "DP_HOOK_FAILED", error);
        }
    }
}
