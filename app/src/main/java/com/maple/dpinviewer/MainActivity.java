package com.maple.dpinviewer;

import android.Manifest;
import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import android.app.PictureInPictureParams;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.ColorDrawable;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Rational;
import android.util.Log;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.PathInterpolator;
import android.window.OnBackInvokedDispatcher;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import java.util.function.Consumer;

public final class MainActivity extends ComponentActivity implements TextureView.SurfaceTextureListener {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Messenger reply = new Messenger(new Handler(Looper.getMainLooper(), this::receive));
    private Messenger server;
    private SharedPreferences preferences;
    private LinearLayout root;
    private MiuixControls controls;
    private PowerMonitor powerMonitor;
    private ReleaseUpdateChecker releaseUpdates;
    private ActivityResultLauncher<String> diagnosticExport;
    private boolean diagnosticFailure;
    private String lastDebugStatus;
    private FrameLayout previewArea;
    private FrameLayout preview;
    private TextureView video;
    private SurfaceTexture videoTexture;
    private Surface videoSurface;
    private int sensorOrientation = 90;
    private DisplayModePanel displayModePanel;
    private AudioTrack volumeRegistration;
    private boolean appVolumeSupported, volumeRegistrationFailed;
    private boolean activityStarted, powerSampling;
    private boolean bound, connected, desired, started, nativeMode, dpAttached, pendingIsland, windowFullscreen, smallWindowMode, stretchMode;
    private boolean replugging;
    private int replugGeneration;
    /** Start the preview again after a relink; the relink kills the current stream. */
    private boolean autoStartAfterReplug;
    private int inputWidth = 1920, inputHeight = 1080, generation;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (BuildConfig.DEBUG) {
                try { DebugLog.record(MainActivity.this, "BIND_CONNECTED component=" + name
                        + " descriptor=" + binder.getInterfaceDescriptor()); }
                catch (RemoteException error) { DebugLog.record(MainActivity.this, "BIND_DESCRIPTOR_FAILED", error); }
            }
            server = new Messenger(binder);
            send(Protocol.HELLO, null);
            handler.postDelayed(() -> {
                if (!connected && !diagnosticFailure && server != null && server.getBinder().equals(binder)) {
                    DebugLog.record(MainActivity.this, "HELLO_TIMEOUT after=4000ms");
                    showStatus(BuildConfig.DEBUG ? "Hook 未响应：请点“导出诊断”保存报告"
                            : "Hook 未响应：请在 LSPosed 启用本模块并勾选米联，再点重连", true);
                }
            }, 4000);
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            DebugLog.record(MainActivity.this, "SERVICE_DISCONNECTED " + name);
            connected = desired = started = false;
            server = null;
            updateControl();
            showStatus("米联连接已断开，点重连", true);
        }
        @Override public void onBindingDied(ComponentName name) {
            DebugLog.record(MainActivity.this, "BINDING_DIED " + name);
            onServiceDisconnected(name);
        }
        @Override public void onNullBinding(ComponentName name) {
            DebugLog.record(MainActivity.this, "NULL_BINDING " + name);
            onServiceDisconnected(name);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (BuildConfig.DEBUG) {
            DebugLog.record(this, "APP_OPEN");
            diagnosticExport = registerForActivityResult(new ActivityResultContracts.CreateDocument("text/plain"), uri -> {
                if (uri == null) return;
                try (java.io.OutputStream output = getContentResolver().openOutputStream(uri)) {
                    if (output == null) throw new java.io.IOException("Cannot open destination");
                    output.write(DebugLog.report(this).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    showStatus("诊断报告已保存", false);
                } catch (Exception error) { showStatus("诊断保存失败：" + error.getClass().getSimpleName(), true); }
            });
        }
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        EdgeToEdge.enable(this, SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
                SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT));
        getWindow().setNavigationBarContrastEnforced(false);
        preferences = getSharedPreferences("preview", MODE_PRIVATE);
        inputWidth = Math.max(1, preferences.getInt("width", 1920));
        inputHeight = Math.max(1, preferences.getInt("height", 1080));
        stretchMode = preferences.getBoolean("stretchMode", false);
        try {
            Integer orientation = getSystemService(CameraManager.class).getCameraCharacteristics("5")
                    .get(CameraCharacteristics.SENSOR_ORIENTATION);
            if (orientation != null) sensorOrientation = orientation;
        } catch (Exception error) { Log.w("DpinViewer", "DP sensor orientation unavailable", error); }
        desired = state != null && state.getBoolean("previewRequested");
        pendingIsland = getIntent().getBooleanExtra("fromIsland", false);
        smallWindowMode = isInMultiWindowMode();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets padding = insets.getInsets(android.view.WindowInsets.Type.systemBars());
            if (windowFullscreen || isInPictureInPictureMode()) view.setPadding(0, 0, 0, 0);
            else view.setPadding(padding.left, padding.top, padding.right, 0);
            return insets;
        });
        controls = new MiuixControls(this, () -> {
            if (desired) stopPreview();
            else startPreview();
        }, this::reconnectDp, color -> root.setBackgroundColor(color), BuildConfig.DEBUG ? this::exportDiagnostics : null);
        powerMonitor = new PowerMonitor(this, controls::setPower);
        root.addView(controls);
        preview = new FrameLayout(this);
        preview.setBackgroundColor(Color.BLACK);
        preview.setForeground(new ColorDrawable(Color.BLACK));
        video = new TextureView(this);
        ViewOutlineProvider outline = new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                        windowFullscreen || isInPictureInPictureMode() ? 0 : dp(24));
            }
        };
        preview.setOutlineProvider(outline);
        preview.setClipToOutline(true);
        video.setOutlineProvider(outline);
        video.setClipToOutline(true);
        // Keep the same capture target when the activity is temporarily hidden.
        video.setSurfaceTextureListener(this);
        GestureDetector taps = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }
            @Override public boolean onDoubleTap(MotionEvent event) {
                setWindowFullscreen(!windowFullscreen);
                return true;
            }
            @Override public void onLongPress(MotionEvent event) {
                showDisplayModePanel();
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent event) {
                hideDisplayModePanel();
                return true;
            }
        });
        video.setOnTouchListener((view, event) -> taps.onTouchEvent(event));
        preview.setOnTouchListener((view, event) -> taps.onTouchEvent(event));
        preview.addView(video, new FrameLayout.LayoutParams(inputWidth, inputHeight, Gravity.CENTER));
        displayModePanel = new DisplayModePanel(this,
                stretch -> {
                    stretchMode = stretch;
                    displayModePanel.showStretch(stretch);
                    preferences.edit().putBoolean("stretchMode", stretch).apply();
                    fitVideo();
                });
        displayModePanel.showStretch(stretchMode);
        displayModePanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(dp(196), -1, Gravity.RIGHT);
        preview.addView(displayModePanel, panelParams);
        preview.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitVideo());
        previewArea = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) preview.getLayoutParams();
                if (windowFullscreen || isInPictureInPictureMode()) {
                    params.width = params.height = LayoutParams.MATCH_PARENT;
                } else {
                    int width = Math.max(0, MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight());
                    params.width = width;
                    params.height = (int) Math.round(width * 9d / 16d);
                    heightSpec = MeasureSpec.makeMeasureSpec(params.height + getPaddingTop()
                            + getPaddingBottom(), MeasureSpec.EXACTLY);
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        previewArea.addView(preview, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        root.addView(previewArea, new LinearLayout.LayoutParams(-1, -2));
        updatePreviewFrame();
        ScrollView page = new ScrollView(this);
        page.setFillViewport(true);
        page.setVerticalScrollBarEnabled(false);
        page.addView(root, new ScrollView.LayoutParams(-1, -2));
        setContentView(page);
        setPictureInPictureParams(pipParams());
        MiuixUpdatePrompt updatePrompt = new MiuixUpdatePrompt(this);
        addContentView(updatePrompt, new android.view.ViewGroup.LayoutParams(0, 0));
        releaseUpdates = new ReleaseUpdateChecker(this, updatePrompt);
        if (smallWindowMode || state != null && state.getBoolean("windowFullscreen")) setWindowFullscreen(true);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> {
            if (windowFullscreen) setWindowFullscreen(false);
            else finish();
        });
        connect();
    }

    @Override public boolean onKeyDown(int key, KeyEvent event) {
        if (isVolumeKey(key)) {
            if (!event.isCanceled()
                    && (key != KeyEvent.KEYCODE_VOLUME_MUTE || event.getRepeatCount() == 0)) {
                // Native DP uses call mode, which overrides the window's suggested volume stream.
                int direction = key == KeyEvent.KEYCODE_VOLUME_UP ? AudioManager.ADJUST_RAISE
                        : key == KeyEvent.KEYCODE_VOLUME_DOWN ? AudioManager.ADJUST_LOWER
                        : AudioManager.ADJUST_TOGGLE_MUTE;
                getSystemService(AudioManager.class).adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        direction, AudioManager.FLAG_SHOW_UI);
            }
            return true;
        }
        return super.onKeyDown(key, event);
    }

    @Override public boolean onKeyUp(int key, KeyEvent event) {
        return isVolumeKey(key) || super.onKeyUp(key, event);
    }

    private static boolean isVolumeKey(int key) {
        return key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN
                || key == KeyEvent.KEYCODE_VOLUME_MUTE;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (activityStarted) releaseUpdates.check();
        if (intent.getBooleanExtra("fromIsland", false)) {
            pendingIsland = true;
            startFromIsland();
        }
    }

    private void startPreview() {
        if (replugging) return;
        autoStartAfterReplug = false;
        if (!connected || !dpAttached || nativeMode) {
            showStatus(nativeMode ? "请先退出原厂 Pro" : "请先接入 DP 线", false);
            return;
        }
        desired = true;
        preview.setForeground(new ColorDrawable(Color.BLACK));
        updateControl();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 10);
        else publishSurface();
    }

    private void stopPreview() {
        replugGeneration++;
        autoStartAfterReplug = false;
        desired = started = false;
        send(Protocol.STOP, null);
        preview.setForeground(new ColorDrawable(Color.BLACK));
        updateControl();
        showStatus("预览已停止", false);
    }

    private void startFromIsland() {
        if (!pendingIsland || !connected || !dpAttached || nativeMode) return;
        pendingIsland = false;
        if (!desired) startPreview();
        else publishSurface();
    }

    private void updateControl() {
        powerMonitor.state(connected, dpAttached, nativeMode);
        if (!desired || !connected || nativeMode) releaseVolumeRegistration();
        controls.setPreview(desired, connected && dpAttached && !nativeMode && !replugging);
    }

    private void registerAppVolume() {
        if (!appVolumeSupported || volumeRegistration != null || volumeRegistrationFailed || !started
                || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return;
        try {
            // DP audio bypasses AudioTrack; a silent media player exposes this app in Sound Assistant.
            byte[] silence = new byte[8820];
            volumeRegistration = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(44100)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(silence.length).build();
            if (volumeRegistration.write(silence, 0, silence.length) != silence.length
                    || volumeRegistration.setLoopPoints(0, silence.length / 2, -1) != AudioTrack.SUCCESS)
                throw new IllegalStateException("Unable to initialize volume registration");
            volumeRegistration.play();
        } catch (RuntimeException error) {
            volumeRegistrationFailed = true;
            releaseVolumeRegistration();
            Log.w("DpinViewer", "App volume registration failed", error);
        }
    }

    private void releaseVolumeRegistration() {
        if (volumeRegistration == null) return;
        volumeRegistration.release();
        volumeRegistration = null;
    }

    /**
     * Reconnect button: relink DP first (same effect as unplugging the cable), then
     * rebind and start the preview again.
     *
     * Only port_type is touched. Writing source drops the sink capability so DP
     * alt-mode terminates; writing dual back rebuilds the link and the source
     * renegotiates the video mode. power_role is left alone on purpose: forcing it
     * to source turns the tablet into a power source and takes the USB data link
     * down until the cable is unplugged by hand. Without root this falls back to a
     * plain reconnect.
     */
    private void reconnectDp() {
        if (replugging || DpReplug.isRunning()) {
            showStatus("DP 链路正在重协商，请稍候", false);
            return;
        }
        if (nativeMode) {
            showStatus("请先退出原厂 Pro", false);
            return;
        }
        replugging = true;
        final int request = ++replugGeneration;
        updateControl();
        showStatus("正在彻底断开 DP 链路…", false);
        new Thread(() -> {
            final DpReplug.Result result = DpReplug.run();
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                replugging = false;
                updateControl();
                if (request != replugGeneration || nativeMode) return;
                if (result == DpReplug.Result.BUSY) {
                    showStatus("DP 链路正在重协商，请稍候", false);
                    return;
                }
                if (result == DpReplug.Result.TIMED_OUT) {
                    showStatus("DP 重协商超时，请稍后重连", true);
                    return;
                }
                showStatus(result == DpReplug.Result.SUCCESS ? "已重新协商 DP，正在重连…"
                        : "DP 重协商未完成，尝试普通重连", false);
                autoStartAfterReplug = true;
                connect();
            });
        }, "dp-replug").start();
    }

    private void connect() {
        disconnect();
        diagnosticFailure = false;
        DebugLog.record(this, "BIND_ATTEMPT component=" + Protocol.SERVICE);
        connected = started = false;
        updateControl();
        showStatus("正在连接米联 Hook…", false);
        Intent intent = new Intent(Protocol.ACTION).setComponent(new ComponentName(Protocol.TARGET, Protocol.SERVICE));
        try {
            // The visible caller passes camera capability to the bound MiLink process.
            bound = bindService(intent, connection, Context.BIND_AUTO_CREATE | Context.BIND_INCLUDE_CAPABILITIES);
            DebugLog.record(this, "BIND_RESULT bound=" + bound);
            if (!bound) {
                autoStartAfterReplug = false;
                showStatus("无法绑定米联服务", true);
            }
        } catch (RuntimeException error) {
            autoStartAfterReplug = false;
            DebugLog.record(this, "BIND_EXCEPTION", error);
            showStatus(error.toString(), true);
        }
    }

    private boolean receive(Message message) {
        Bundle data = message.getData();
        switch (message.what) {
            case Protocol.READY:
                DebugLog.record(this, "HELLO_READY nativePro=" + data.getBoolean("nativePro")
                        + " attached=" + data.getBoolean("attached"));
                connected = true;
                appVolumeSupported = data.getBoolean("appVolume");
                volumeRegistrationFailed = false;
                nativeMode = data.getBoolean("nativePro");
                dpAttached = data.getBoolean("attached");
                if (!dpAttached && windowFullscreen) setWindowFullscreen(false);
                if (nativeMode || !dpAttached) desired = started = false;
                updateControl();
                showStatus(nativeMode ? "原厂 Pro 正在使用 DP，退出后可开始预览"
                        : dpAttached ? data.getString("text") : "请先接入 DP 线", false);
                if (autoStartAfterReplug && dpAttached && !nativeMode) {
                    autoStartAfterReplug = false;
                    startPreview();
                } else if (pendingIsland) startFromIsland();
                else if (desired) publishSurface();
                break;
            case Protocol.DIAGNOSTIC_FAILURE:
                if (!BuildConfig.DEBUG) break;
                diagnosticFailure = true;
                connected = desired = started = false;
                DebugLog.record(this, "HELLO_INIT_FAILURE " + data.getString("text"));
                updateControl();
                showStatus(data.getString("text") + "；请导出诊断报告", true);
                break;
            case Protocol.STATUS:
                showStatus(data.getString("text"), data.getBoolean("error"));
                break;
            case Protocol.CAPTURE_FAILURE:
                desired = started = false;
                if (windowFullscreen) setWindowFullscreen(false);
                updateControl();
                preview.setForeground(new ColorDrawable(Color.BLACK));
                showStatus(data.getString("text"), true);
                break;
            case Protocol.SIGNAL:
                int width = data.getInt("width"), height = data.getInt("height"), code = data.getInt("signal");
                boolean valid = (code == 0 || code == 3) && width > 0 && height > 0;
                controls.setSignal(valid ? "输入：" + width + " × " + height + " @ " + data.getInt("fps") + " Hz"
                        : "输入参数：等待有效 DP 信号");
                if (!valid) {
                    preview.setForeground(new ColorDrawable(Color.BLACK));
                    if (windowFullscreen) setWindowFullscreen(false);
                }
                if (valid) preferences.edit().putInt("width", width).putInt("height", height).apply();
                if ((code == 0 || code == 3) && width > 0 && height > 0
                        && (width != inputWidth || height != inputHeight)) {
                    inputWidth = width; inputHeight = height;
                    setPictureInPictureParams(pipParams());
                    if (videoTexture != null) videoTexture.setDefaultBufferSize(width, height);
                    publishSurface();
                    fitVideo();
                }
                break;
            case Protocol.FRAMES:
                if (!desired) break;
                registerAppVolume();
                preview.setForeground(null);
                showStatus("正在接收 DP 视频", false);
                break;
            case Protocol.AUDIO:
                break;
            case Protocol.NATIVE_MODE:
                nativeMode = data.getBoolean("active");
                desired = started = false;
                updateControl();
                preview.setForeground(new ColorDrawable(Color.BLACK));
                if (nativeMode) {
                    autoStartAfterReplug = false;
                    replugGeneration++;
                }
                showStatus(nativeMode ? "已让出视频和音频给原厂 Pro"
                        : "原厂 Pro 已退出，点击开始预览", false);
                break;
            case Protocol.CONNECTION:
                dpAttached = data.getBoolean("attached");
                if (!dpAttached || !data.getBoolean("active")) {
                    started = false;
                    preview.setForeground(new ColorDrawable(Color.BLACK));
                }
                if (!dpAttached) {
                    if (windowFullscreen) setWindowFullscreen(false);
                    desired = false;
                    pendingIsland = false;
                    controls.setSignal("输入参数：等待 DP 信号");
                    showStatus("请先接入 DP 线", false);
                } else if (!desired && !nativeMode) showStatus("DP 线已接入，点击开始预览", false);
                updateControl();
                if (autoStartAfterReplug && dpAttached && !nativeMode) {
                    autoStartAfterReplug = false;
                    startPreview();
                } else {
                    startFromIsland();
                }
                break;
            default: break;
        }
        return true;
    }

    private void publishSurface() {
        // Layout and service callbacks can arrive after onStop; resume only while visible.
        if (!activityStarted && !isInPictureInPictureMode()) return;
        if (!desired || !connected || !dpAttached || nativeMode || replugging) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        if (video.getVisibility() != View.VISIBLE) { video.setVisibility(View.VISIBLE); return; }
        if (!video.isAvailable() || videoSurface == null || !videoSurface.isValid()) return;
        pinVideoBufferSize();
        Bundle data = new Bundle();
        data.putParcelable("surface", videoSurface);
        data.putInt("width", inputWidth);
        data.putInt("height", inputHeight);
        data.putInt("generation", generation);
        send(started ? Protocol.SURFACE : Protocol.START, data);
        started = true;
    }

    private void send(int what, Bundle data) {
        if (server == null) return;
        Message message = Message.obtain(); message.what = what; message.replyTo = reply;
        if (data != null) message.setData(data);
        try { server.send(message); }
        catch (RemoteException error) {
            DebugLog.record(this, "SEND_FAILED what=" + what, error);
            connected = desired = started = false;
            updateControl();
            showStatus("连接已断开，点重连", true);
        }
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        if (videoTexture == null) {
            videoTexture = texture;
            videoSurface = new Surface(videoTexture);
            generation++;
        } else if (videoTexture != texture) video.setSurfaceTexture(videoTexture);
        videoTexture.setDefaultBufferSize(inputWidth, inputHeight);
        fitVideo();
        publishSurface();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {
        // TextureView resets the buffer to its layout size; DP capture requires the input timing.
        pinVideoBufferSize();
        Log.i("DpinViewer", "Preview layout " + width + "x" + height
                + "; capture buffer " + inputWidth + "x" + inputHeight);
        fitVideo();
    }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        releaseVolumeRegistration();
        send(Protocol.STOP, null);
        started = false;
        return false;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {}
    @Override protected void onStart() {
        super.onStart();
        activityStarted = true;
        releaseUpdates.check();
        updatePowerSampling();
    }
    @Override protected void onResume() { super.onResume(); publishSurface(); }
    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        updatePreviewFrame();
        setPictureInPictureParams(pipParams());
        fitVideo();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("previewRequested", desired);
        state.putBoolean("windowFullscreen", windowFullscreen);
        super.onSaveInstanceState(state);
    }
    @Override public void onMultiWindowModeChanged(boolean multiWindow, Configuration configuration) {
        super.onMultiWindowModeChanged(multiWindow, configuration);
        boolean entering = multiWindow && !smallWindowMode;
        smallWindowMode = multiWindow;
        if (multiWindow) {
            if (entering) setWindowFullscreen(true);
        } else if (windowFullscreen) setWindowFullscreen(true);
    }
    @Override protected void onStop() {
        super.onStop();
        activityStarted = false;
        releaseUpdates.cancel();
        updatePowerSampling();
        releaseVolumeRegistration();
        if (!isInPictureInPictureMode()) { send(Protocol.STOP, null); started = false; }
    }
    @Override protected void onDestroy() {
        replugGeneration++;
        autoStartAfterReplug = false;
        disconnect();
        super.onDestroy();
        if (videoSurface != null) videoSurface.release();
        if (videoTexture != null) videoTexture.release();
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code == 10 && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
            // Rebinding ensures AMS reevaluates the newly granted camera capability.
            connect();
        } else if (code == 10) showStatus("需要相机权限将视频采集能力传给米联", true);
    }
    @Override public void onPictureInPictureModeChanged(boolean pip, Configuration configuration) {
        super.onPictureInPictureModeChanged(pip, configuration);
        controls.setVisibility(pip || windowFullscreen ? View.GONE : View.VISIBLE);
        updatePowerSampling();
        updatePreviewFrame();
        if (pip || windowFullscreen) root.setPadding(0, 0, 0, 0);
        root.requestApplyInsets();
    }
    private void setWindowFullscreen(boolean fullscreen) {
        windowFullscreen = fullscreen;
        controls.setVisibility(fullscreen ? View.GONE : View.VISIBLE);
        updatePowerSampling();
        updatePreviewFrame();
        WindowInsetsController insets = getWindow().getInsetsController();
        if (insets != null) {
            boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            insets.setSystemBarsAppearance(fullscreen || dark ? 0 : light, light);
        }
        if (insets != null && !isInMultiWindowMode()) {
            insets.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (fullscreen) insets.hide(WindowInsets.Type.systemBars());
            else insets.show(WindowInsets.Type.systemBars());
        }
        if (fullscreen) root.setPadding(0, 0, 0, 0);
        root.requestApplyInsets();
    }
    private void updatePowerSampling() {
        boolean sample = activityStarted && !windowFullscreen && !isInPictureInPictureMode();
        if (sample == powerSampling) return;
        powerSampling = sample;
        if (sample) powerMonitor.start();
        else powerMonitor.stop();
    }
    private void updatePreviewFrame() {
        boolean fullscreen = windowFullscreen || isInPictureInPictureMode();
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) previewArea.getLayoutParams();
        params.height = fullscreen ? 0 : LinearLayout.LayoutParams.WRAP_CONTENT;
        params.weight = fullscreen ? 1 : 0;
        previewArea.setLayoutParams(params);
        int margin = fullscreen ? 0 : dp(20);
        previewArea.setPadding(margin, 0, margin, margin);
        previewArea.requestLayout();
        preview.invalidateOutline();
        video.invalidateOutline();
    }
    private void disconnect() {
        releaseVolumeRegistration();
        send(Protocol.BYE, null);
        if (bound) { unbindService(connection); bound = false; }
        server = null;
    }
    private void fitVideo() {
        // Match the video area even when the system adds window decorations.
        int width = preview.getWidth(), height = preview.getHeight();
        if (width <= 0 || height <= 0) return;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) video.getLayoutParams();
        int fitWidth, fitHeight;
        if (stretchMode) {
            fitWidth = width;
            fitHeight = height;
        } else {
            double scale = Math.min((double) width / inputWidth, (double) height / inputHeight);
            fitWidth = (int) Math.round(inputWidth * scale);
            fitHeight = (int) Math.round(inputHeight * scale);
        }
        // Do not loop if the system clamps or rejects the same requested size.
        if (params.width != inputWidth || params.height != inputHeight) {
            params.width = inputWidth; params.height = inputHeight;
            video.setLayoutParams(params);
        }
        // Keep TextureView's layout at the source size so framework updates cannot resize capture buffers.
        video.setScaleX((float) fitWidth / inputWidth);
        video.setScaleY((float) fitHeight / inputHeight);
        int viewWidth = video.getWidth(), viewHeight = video.getHeight();
        if (viewWidth <= 0 || viewHeight <= 0) return;
        // DP pixels already have their source orientation; undo Camera2's sensor transform.
        Matrix transform = new Matrix();
        transform.setRotate(-sensorOrientation, viewWidth / 2f, viewHeight / 2f);
        if (sensorOrientation % 180 != 0)
            transform.postScale((float) viewWidth / viewHeight, (float) viewHeight / viewWidth,
                    viewWidth / 2f, viewHeight / 2f);
        video.setTransform(transform);
        pinVideoBufferSize();
        video.post(this::pinVideoBufferSize);
    }

    /**
     * Pin the preview buffer to the input resolution.
     *
     * The DP camera does not scale: the stream size must match the DP input
     * resolution, otherwise the incoming frames land in a mismatched buffer and the
     * preview shows heavy block artifacts. TextureView resets defaultBufferSize to
     * the view size whenever it is laid out, so re-assert it after every layout and
     * once more before the Surface is handed over, since MiLink decides the camera
     * stream size from getSurfaceSize.
     */
    private void pinVideoBufferSize() {
        if (isDestroyed() || videoTexture == null) return;
        videoTexture.setDefaultBufferSize(inputWidth, inputHeight);
    }

    private void showDisplayModePanel() {
        if (displayModePanel == null) return;
        displayModePanel.animate().cancel();
        if (displayModePanel.getVisibility() != View.VISIBLE) {
            displayModePanel.setAlpha(0f);
            displayModePanel.setTranslationX(dp(24));
        }
        displayModePanel.setVisibility(View.VISIBLE);
        displayModePanel.bringToFront();
        displayModePanel.animate().alpha(1f).translationX(0f).setDuration(220)
                .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                .withEndAction(null).start();
    }

    private void hideDisplayModePanel() {
        if (displayModePanel == null || displayModePanel.getVisibility() != View.VISIBLE) return;
        displayModePanel.animate().cancel();
        displayModePanel.animate().alpha(0f).translationX(dp(24)).setDuration(180)
                .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f))
                .withEndAction(() -> {
                    displayModePanel.setVisibility(View.GONE);
                    displayModePanel.setAlpha(1f);
                    displayModePanel.setTranslationX(0f);
                }).start();
    }
    private Rational pipRatio() {
        int width = inputWidth;
        int height = inputHeight;
        double ratio = (double) width / height;
        if (ratio < 1d / 2.39d) return new Rational(100, 239);
        if (ratio > 2.39d) return new Rational(239, 100);
        return new Rational(width, height);
    }
    private PictureInPictureParams pipParams() {
        return new PictureInPictureParams.Builder().setAspectRatio(pipRatio())
                .setSeamlessResizeEnabled(true).build();
    }
    private void showStatus(String text, boolean error) {
        if (BuildConfig.DEBUG && !java.util.Objects.equals(text, lastDebugStatus)) {
            DebugLog.record(this, "STATUS error=" + error + " " + text);
            lastDebugStatus = text;
        }
        controls.setStatus(text, error);
    }
    private void exportDiagnostics() {
        DebugLog.record(this, "EXPORT_REQUEST connected=" + connected + " bound=" + bound
                + " desired=" + desired + " started=" + started + " nativePro=" + nativeMode
                + " attached=" + dpAttached);
        diagnosticExport.launch("DpinWindow-" + BuildConfig.VERSION_NAME + "-diagnostics.txt");
    }
    private int dp(int size) { return (int) (size * getResources().getDisplayMetrics().density); }
}
