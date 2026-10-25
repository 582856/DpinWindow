package com.maple.dpinviewer;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.jf.dexlib2.DexFileFactory;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Field;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.iface.reference.StringReference;
import org.jf.dexlib2.immutable.reference.ImmutableMethodReference;

final class DpinMethods {
    enum Key {
        STATE_INIT, STATE_START, STATE_CALLBACK, POWER_ON, POWER_OFF, SERIAL,
        SIGNAL, USB_REMEMBER, CAMERA_OPEN, CAMERA_CLOSE, CAMERA_FPS, CAMERA_START, CAMERA_RECREATE,
        AUDIO_CONNECT, AUDIO_DISCONNECT, AUDIO_START, AUDIO_STOP, AUDIO_VOLUME,
        FOCUS_REQUEST, FOCUS_ABANDON, OSD_INIT, ISLAND_BUILD
    }

    private static final String CONTEXT = "Landroid/content/Context;";
    private static final String SURFACE = "Landroid/view/Surface;";
    private static final String LIFECYCLE = "Lcom/milink/dpin/core/lifecycle/AppLifecycleManager;";
    private final EnumMap<Key, MethodReference> references = new EnumMap<>(Key.class);
    private final EnumMap<Key, java.lang.reflect.Method> resolved = new EnumMap<>(Key.class);
    final List<String> cameraCallbacks = new ArrayList<>();

    DpinMethods(List<File> apks) throws IOException {
        this(read(apks));
    }

    DpinMethods(Iterable<? extends ClassDef> definitions) {
        Map<String, ClassDef> classes = new LinkedHashMap<>();
        for (ClassDef type : definitions) {
            if (classes.put(type.getType(), type) != null)
                throw new IllegalStateException("Duplicate DEX class: " + type.getType());
        }
        ClassDef state = unique(classes.values(), type -> singleton(type)
                && hasField(type, LIFECYCLE, true), "DP state class");
        put(Key.STATE_INIT, state, method -> shape(method, "V", CONTEXT) && text(method, " init() called, isInitialized="));
        put(Key.STATE_START, state, method -> shape(method, "V") && text(method, " start() called"));
        put(Key.STATE_CALLBACK, state, method -> method.getReturnType().equals("V")
                && method.getParameterTypes().size() == 1
                && function(classes.get(method.getParameterTypes().get(0).toString()), 4));

        ClassDef lifecycle = required(classes, LIFECYCLE);
        Method start = put(Key.POWER_ON, lifecycle, method -> shape(method, "V") && text(method, " start()"));
        put(Key.POWER_OFF, lifecycle, method -> shape(method, "V") && text(method, " stop()"));
        List<MethodReference> serialCalls = new ArrayList<>();
        for (var instruction : start.getImplementation().getInstructions()) {
            if (!(instruction instanceof ReferenceInstruction ref) || !(ref.getReference() instanceof MethodReference call)) continue;
            ClassDef owner = classes.get(call.getDefiningClass());
            if (owner != null && singleton(owner) && fieldCount(owner, "Ljava/util/concurrent/ExecutorService;") >= 2
                    && call.getReturnType().equals("V") && call.getParameterTypes().size() == 1
                    && function(classes.get(call.getParameterTypes().get(0).toString()), 0)) serialCalls.add(call);
        }
        references.put(Key.SERIAL, ImmutableMethodReference.of(unique(serialCalls, call -> true, "DP serial executor")));

        ClassDef camera = unique(classes.values(), type -> singleton(type)
                && hasMethod(type, method -> shape(method, "V", CONTEXT) && text(method, " openCamera()")), "DP camera class");
        put(Key.CAMERA_OPEN, camera, method -> shape(method, "V", CONTEXT) && text(method, " openCamera()"));
        put(Key.CAMERA_CLOSE, camera, method -> shape(method, "V") && text(method, " close()"));
        put(Key.CAMERA_FPS, camera, method -> shape(method, "V", "I"));
        put(Key.CAMERA_START, camera, method -> shape(method, "V", SURFACE, "I", "I")
                && text(method, " startCaptureSession() surfaceSize: "));
        put(Key.CAMERA_RECREATE, camera, method -> shape(method, "V", SURFACE, "I", "I")
                && text(method, " recreateCaptureSession() surfaceSize: "));
        ClassDef engine = unique(classes.values(), type -> hasField(camera, type.getType(), true)
                && hasField(type, "Landroid/hardware/camera2/CameraDevice;", false), "DP camera engine");
        for (ClassDef type : classes.values()) {
            if (("Landroid/hardware/camera2/CameraDevice$StateCallback;".equals(type.getSuperclass())
                    || "Landroid/hardware/camera2/CameraCaptureSession$StateCallback;".equals(type.getSuperclass()))
                    && hasField(type, engine.getType(), false)) cameraCallbacks.add(type.getType());
        }

        ClassDef audio = unique(classes.values(), type -> singleton(type)
                && hasMethod(type, method -> shape(method, "Z") && text(method, " audioConnected()")), "DP audio class");
        put(Key.AUDIO_CONNECT, audio, method -> shape(method, "Z") && text(method, " audioConnected()"));
        put(Key.AUDIO_DISCONNECT, audio, method -> shape(method, "V") && text(method, " audioDisconnected()"));
        put(Key.AUDIO_START, audio, method -> shape(method, "V") && text(method, " audioStarted()"));
        put(Key.AUDIO_STOP, audio, method -> shape(method, "V") && text(method, " audioStopped()"));
        put(Key.AUDIO_VOLUME, audio, method -> shape(method, "V", "I") && text(method, " setVolume: "));
        ClassDef focus = unique(classes.values(), type -> hasField(audio, type.getType(), true)
                && hasField(type, "Landroid/media/AudioFocusRequest;", false)
                && hasField(type, "Landroid/media/AudioManager$OnAudioFocusChangeListener;", false), "DP audio focus class");
        put(Key.FOCUS_REQUEST, focus, method -> shape(method, "Z") && text(method, " request()"));
        put(Key.FOCUS_ABANDON, focus, method -> shape(method, "V") && text(method, " abandon()"));

        put(Key.SIGNAL, required(classes, "Lcom/milink/dpin/hardware/bridge/BridgeManager;"),
                method -> shape(method, "V", "I", "I", "I", "I", "I", "I"));
        put(Key.USB_REMEMBER, required(classes, "Lcom/milink/dpin/hardware/usb/UsbBroadcastReceiver;"),
                method -> shape(method, "Z", "I") && text(method, " USB DP IN state transition: "));
        put(Key.OSD_INIT, required(classes, "Lcom/milink/dpin/ui/osd/OsdManager;"),
                method -> shape(method, "V", CONTEXT) && text(method, " OsdManager init()"));
        ClassDef island = unique(classes.values(), type -> singleton(type)
                && hasMethod(type, method -> shape(method, "Landroid/app/Notification;", CONTEXT)
                && text(method, "com.milink.service.notification.enter_monitor") && text(method, "miui.focus.param")), "DP island class");
        put(Key.ISLAND_BUILD, island, method -> shape(method, "Landroid/app/Notification;", CONTEXT)
                && text(method, "com.milink.service.notification.enter_monitor") && text(method, "miui.focus.param"));
    }

    void resolve(ClassLoader loader) throws ReflectiveOperationException {
        for (var entry : references.entrySet()) {
            MethodReference ref = entry.getValue();
            Class<?>[] parameters = new Class<?>[ref.getParameterTypes().size()];
            for (int i = 0; i < parameters.length; i++) parameters[i] = type(ref.getParameterTypes().get(i).toString(), loader);
            java.lang.reflect.Method method = type(ref.getDefiningClass(), loader).getDeclaredMethod(ref.getName(), parameters);
            if (Modifier.isStatic(method.getModifiers()) || method.getReturnType() != type(ref.getReturnType(), loader))
                throw new NoSuchMethodException("Runtime signature differs: " + ref);
            method.setAccessible(true);
            resolved.put(entry.getKey(), method);
        }
    }

    java.lang.reflect.Method get(Key key) { return resolved.get(key); }
    MethodReference reference(Key key) { return references.get(key); }
    Object call(Key key, Object receiver, Object... args) throws ReflectiveOperationException {
        return get(key).invoke(receiver, args);
    }
    Object singleton(Key key) throws ReflectiveOperationException {
        Class<?> owner = get(key).getDeclaringClass();
        List<java.lang.reflect.Field> fields = new ArrayList<>();
        for (var field : owner.getDeclaredFields())
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == owner) fields.add(field);
        var field = unique(fields, value -> true, "Runtime singleton " + owner.getName());
        field.setAccessible(true);
        Object value = field.get(null);
        if (value == null) throw new IllegalStateException("Uninitialized singleton: " + owner.getName());
        return value;
    }

    static Class<?> type(String descriptor, ClassLoader loader) throws ClassNotFoundException {
        return switch (descriptor) {
            case "V" -> void.class; case "I" -> int.class; case "Z" -> boolean.class;
            case "J" -> long.class; case "F" -> float.class; case "D" -> double.class;
            case "B" -> byte.class; case "S" -> short.class; case "C" -> char.class;
            default -> Class.forName(descriptor.startsWith("L") ? descriptor.substring(1, descriptor.length() - 1).replace('/', '.')
                    : descriptor.replace('/', '.'), false, loader);
        };
    }

    private Method put(Key key, ClassDef owner, Predicate<Method> match) {
        Method method = unique(owner.getMethods(), value -> !Modifier.isStatic(value.getAccessFlags())
                && !value.getName().startsWith("<") && match.test(value), key.name());
        references.put(key, ImmutableMethodReference.of(method));
        return method;
    }

    private static List<ClassDef> read(List<File> apks) throws IOException {
        List<ClassDef> result = new ArrayList<>();
        for (File apk : apks) {
            var container = DexFileFactory.loadDexContainer(apk, Opcodes.getDefault());
            for (String name : container.getDexEntryNames()) result.addAll(container.getEntry(name).getDexFile().getClasses());
        }
        return result;
    }

    private static ClassDef required(Map<String, ClassDef> classes, String name) {
        ClassDef value = classes.get(name);
        if (value == null) throw new IllegalStateException("DP anchor missing: " + name);
        return value;
    }
    private static boolean shape(MethodReference method, String returns, String... parameters) {
        if (!method.getReturnType().equals(returns) || method.getParameterTypes().size() != parameters.length) return false;
        for (int i = 0; i < parameters.length; i++)
            if (!parameters[i].contentEquals(method.getParameterTypes().get(i))) return false;
        return true;
    }
    private static boolean singleton(ClassDef type) { return hasField(type, type.getType(), true); }
    private static boolean hasField(ClassDef type, String fieldType, boolean isStatic) {
        for (Field field : type.getFields())
            if (field.getType().equals(fieldType) && Modifier.isStatic(field.getAccessFlags()) == isStatic) return true;
        return false;
    }
    private static int fieldCount(ClassDef type, String fieldType) {
        int count = 0;
        for (Field field : type.getFields()) if (field.getType().equals(fieldType)) count++;
        return count;
    }
    private static boolean hasMethod(ClassDef type, Predicate<Method> match) {
        for (Method method : type.getMethods()) if (match.test(method)) return true;
        return false;
    }
    private static boolean function(ClassDef type, int arity) {
        if (type == null || !Modifier.isInterface(type.getAccessFlags())) return false;
        int count = 0;
        for (Method method : type.getMethods()) {
            if (!Modifier.isAbstract(method.getAccessFlags())) continue;
            if (!method.getReturnType().equals("Ljava/lang/Object;") || method.getParameterTypes().size() != arity
                    || method.getParameterTypes().stream().anyMatch(value -> !value.toString().equals("Ljava/lang/Object;"))) return false;
            count++;
        }
        return count == 1;
    }
    private static boolean text(Method method, String value) {
        if (method.getImplementation() == null) return false;
        for (var instruction : method.getImplementation().getInstructions())
            if (instruction instanceof ReferenceInstruction ref && ref.getReference() instanceof StringReference string
                    && value.equals(string.getString())) return true;
        return false;
    }
    private static <T> T unique(Iterable<? extends T> values, Predicate<T> match, String role) {
        List<T> found = new ArrayList<>();
        for (T value : values) if (match.test(value)) found.add(value);
        // An ambiguous match must not install a hook on an unrelated hardware operation.
        if (found.size() != 1) throw new IllegalStateException("DP structure mismatch: " + role + " candidates=" + found.size());
        return found.get(0);
    }
}
