package com.maple.dpinviewer;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

final class DebugLog {
    private static final Uri URI = Uri.parse("content://com.maple.dpinviewer.diagnostics");

    static void record(Context context, String event) { record(context, event, null); }

    static void record(Context context, String event, Throwable error) {
        if (!BuildConfig.DEBUG) return;
        String line = "[" + context.getPackageName() + " pid=" + android.os.Process.myPid()
                + " module=" + BuildConfig.VERSION_NAME + "] " + event;
        if (error != null) line += "\n" + Log.getStackTraceString(error);
        Log.i("DpinDebug", line);
        try {
            Bundle data = new Bundle();
            data.putString("event", line);
            context.getContentResolver().call(URI, "append", null, data);
        } catch (Exception failure) { Log.w("DpinDebug", "Cannot persist diagnostic event", failure); }
    }

    static String report(Context context) {
        StringBuilder text = new StringBuilder("DP-in 窗口显示诊断报告\n");
        text.append("生成时间（UTC）：").append(java.time.Instant.now()).append('\n');
        text.append("设备：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" / ").append(Build.DEVICE).append('\n');
        text.append("Android：").append(Build.VERSION.RELEASE).append(" / API ")
                .append(Build.VERSION.SDK_INT).append(" / ").append(Build.DISPLAY).append('\n');
        text.append("诊断客户端：").append(BuildConfig.VERSION_NAME).append(" (")
                .append(BuildConfig.VERSION_CODE).append(")\n");
        for (String name : new String[]{Protocol.APP, Protocol.TARGET, RecorderEchoHook.TARGET, "org.lsposed.manager"}) {
            text.append(name).append(": ");
            try {
                PackageInfo info = context.getPackageManager().getPackageInfo(name, 0);
                text.append(info.versionName).append(" (").append(info.getLongVersionCode())
                        .append(") updated=").append(java.time.Instant.ofEpochMilli(info.lastUpdateTime));
            } catch (android.content.pm.PackageManager.NameNotFoundException missing) {
                text.append("未安装或当前应用不可见");
            }
            text.append('\n');
        }
        text.append("定位方式：DP 类结构、方法签名、功能字符串与调用关系；已核对 180020201 / 180010202\n");
        text.append("相机权限：").append(context.checkSelfPermission(android.Manifest.permission.CAMERA)
                == android.content.pm.PackageManager.PERMISSION_GRANTED ? "已授予" : "未授予").append('\n');
        text.append("\n本报告仅包含版本、绑定与模块自身诊断事件；不读取系统全量日志、账号、设备标识或音视频。\n");
        text.append("事件可跨多次进程启动；请结合时间、PID及 module 版本判断。\n\n");
        try {
            Bundle result = context.getContentResolver().call(URI, "read", null, null);
            String events = result == null ? "" : result.getString("events", "");
            if (!events.contains("HOOK_ATTACH")) text.append("尚无目标进程的 HOOK_ATTACH 记录，不能仅凭此判断原因；请同时提供 LSPosed 模块日志。\n\n");
            text.append(events);
        } catch (Exception error) { text.append("读取诊断失败：").append(error).append('\n'); }
        return text.toString();
    }
}
