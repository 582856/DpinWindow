package com.maple.dpinviewer;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import io.github.libxposed.api.XposedInterface;

final class DebugHookHealth {
    private final Context context;
    private String stage = "初始化诊断";
    private String failure;
    private Messenger bridge;

    DebugHookHealth(XposedInterface module, Context context) {
        this.context = context;
        DebugLog.record(context, "HOOK_ATTACH framework=" + module.getFrameworkName()
                + " version=" + module.getFrameworkVersion() + " code=" + module.getFrameworkVersionCode()
                + " api=" + module.getApiVersion());
        try {
            Messenger health = new Messenger(new Handler(Looper.getMainLooper(), message -> {
                if (message.what != Protocol.HELLO || message.replyTo == null) return true;
                try {
                    int uid = context.getPackageManager().getApplicationInfo(Protocol.APP, 0).uid;
                    if (message.sendingUid != uid) return true;
                    Message reply = Message.obtain();
                    reply.what = Protocol.DIAGNOSTIC_FAILURE;
                    Bundle data = new Bundle();
                    data.putString("text", failure == null ? "Hook 初始化中：" + stage
                            : "Hook 初始化失败（" + stage + "）：" + failure);
                    reply.setData(data);
                    message.replyTo.send(reply);
                    DebugLog.record(context, "HEALTH_REPLY stage=" + stage);
                } catch (Exception error) { DebugLog.record(context, "HEALTH_REPLY_FAILED", error); }
                return true;
            }));
            Class<?> service = context.getClassLoader().loadClass(Protocol.SERVICE);
            module.hook(service.getDeclaredMethod("onBind", Intent.class)).setPriority(10000).intercept(chain -> {
                Intent intent = (Intent) chain.getArg(0);
                if (intent != null && Protocol.ACTION.equals(intent.getAction())) {
                    DebugLog.record(context, "HOOK_BIND stage=" + stage + " ready=" + (bridge != null));
                    return bridge == null ? health.getBinder() : bridge.getBinder();
                }
                return chain.proceed();
            });
        } catch (Throwable error) { DebugLog.record(context, "HEALTH_BIND_HOOK_FAILED", error); }
    }

    void stage(String value) { stage = value; DebugLog.record(context, "INSTALL_STAGE " + value); }
    void ready(Messenger value) { bridge = value; stage("DP_HOOK_READY"); }
    void fail(Throwable error) {
        failure = error.toString();
        DebugLog.record(context, "DP_HOOK_FAILED stage=" + stage, error);
    }
}
