package com.maple.dpinviewer;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jf.dexlib2.DexFileFactory;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.immutable.ImmutableClassDef;
import org.jf.dexlib2.immutable.ImmutableMethod;
import org.jf.dexlib2.immutable.reference.ImmutableMethodReference;
import org.jf.dexlib2.rewriter.DexRewriter;
import org.jf.dexlib2.rewriter.MethodReferenceRewriter;
import org.jf.dexlib2.rewriter.Rewriter;
import org.jf.dexlib2.rewriter.RewriterModule;
import org.jf.dexlib2.rewriter.Rewriters;
import org.jf.dexlib2.rewriter.TypeRewriter;
import com.maple.dpinviewer.DpinMethods.Key;

public final class DpinMethodsTest {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Pass MiLink 18.1 and 18.2 APK paths");
        for (int i = 0; i < args.length; i++) {
            long start = System.nanoTime();
            DpinMethods symbols = new DpinMethods(List.of(new File(args[i])));
            String state = i == 0 ? "Lk7/a;" : "Lba/a;";
            String callback = i == 0 ? "h" : "j";
            var setter = symbols.reference(DpinMethods.Key.STATE_CALLBACK);
            if (!setter.getDefiningClass().equals(state) || !setter.getName().equals(callback))
                throw new AssertionError("Wrong DP state callback: " + setter);
            Map<Key, String> names = Map.ofEntries(
                    Map.entry(Key.STATE_INIT, "f"), Map.entry(Key.STATE_START, i == 0 ? "l" : "n"),
                    Map.entry(Key.STATE_CALLBACK, callback), Map.entry(Key.POWER_ON, "j"), Map.entry(Key.POWER_OFF, "l"),
                    Map.entry(Key.SERIAL, "h"), Map.entry(Key.SIGNAL, i == 0 ? "b" : "c"), Map.entry(Key.USB_REMEMBER, "k"),
                    Map.entry(Key.CAMERA_OPEN, "c"), Map.entry(Key.CAMERA_CLOSE, "a"), Map.entry(Key.CAMERA_FPS, "f"),
                    Map.entry(Key.CAMERA_START, "g"), Map.entry(Key.CAMERA_RECREATE, "d"), Map.entry(Key.AUDIO_CONNECT, "a"),
                    Map.entry(Key.AUDIO_DISCONNECT, "b"), Map.entry(Key.AUDIO_START, "c"), Map.entry(Key.AUDIO_STOP, "d"),
                    Map.entry(Key.AUDIO_VOLUME, i == 0 ? "k" : "l"), Map.entry(Key.FOCUS_REQUEST, "e"),
                    Map.entry(Key.FOCUS_ABANDON, "b"), Map.entry(Key.OSD_INIT, "k"), Map.entry(Key.ISLAND_BUILD, "a"));
            for (DpinMethods.Key key : DpinMethods.Key.values()) {
                if (symbols.reference(key) == null) throw new AssertionError("Missing role: " + key);
                if (!symbols.reference(key).getName().equals(names.get(key)))
                    throw new AssertionError("Wrong role: " + key + "=" + symbols.reference(key));
            }
            if (symbols.cameraCallbacks.size() != 2) throw new AssertionError("Missing camera state callbacks");
            List<ClassDef> classes = read(new File(args[i]));
            renamed(classes, symbols);
            invalid(classes, setter, false);
            invalid(classes, setter, true);
            System.out.println("APK=" + new File(args[i]).getName() + " ms=" + (System.nanoTime() - start) / 1000000);
        }
        System.out.println("RESULT=success");
    }

    private static List<ClassDef> read(File apk) throws Exception {
        var container = DexFileFactory.loadDexContainer(apk, Opcodes.getDefault());
        List<ClassDef> result = new ArrayList<>();
        for (String name : container.getDexEntryNames()) result.addAll(container.getEntry(name).getDexFile().getClasses());
        return result;
    }

    private static void renamed(List<ClassDef> classes, DpinMethods original) {
        DexRewriter rewriter = new DexRewriter(new RewriterModule() {
            @Override public Rewriter<String> getTypeRewriter(Rewriters rewriters) {
                return new TypeRewriter() {
                    @Override protected String rewriteUnwrappedType(String type) {
                        return type.matches("L[a-z][a-z0-9]?/.*;")
                                ? "Lrenamed/" + type.substring(1).replace('/', '_') : type;
                    }
                };
            }
            @Override public Rewriter<MethodReference> getMethodReferenceRewriter(Rewriters rewriters) {
                return new MethodReferenceRewriter(rewriters) {
                    @Override public MethodReference rewrite(MethodReference value) {
                        MethodReference ref = super.rewrite(value);
                        boolean target = value.getDefiningClass().matches("L[a-z][a-z0-9]?/.*;")
                                || value.getDefiningClass().startsWith("Lcom/milink/dpin/");
                        return target && !value.getName().startsWith("<")
                                ? new ImmutableMethodReference(ref.getDefiningClass(), "m_" + ref.getName(),
                                        ref.getParameterTypes(), ref.getReturnType()) : ref;
                    }
                };
            }
        });
        List<ClassDef> renamed = new ArrayList<>();
        for (ClassDef type : classes) renamed.add(rewriter.getClassDefRewriter().rewrite(type));
        DpinMethods result = new DpinMethods(renamed);
        for (Key key : Key.values()) {
            MethodReference expected = rewriter.getMethodReferenceRewriter().rewrite(original.reference(key));
            if (!result.reference(key).equals(expected)) throw new AssertionError("Renamed role mismatch: " + key);
        }
        if (result.cameraCallbacks.size() != 2) throw new AssertionError("Renamed camera callbacks lost");
    }

    private static void invalid(List<ClassDef> classes, MethodReference callback, boolean ambiguous) {
        List<ClassDef> changed = new ArrayList<>();
        for (ClassDef type : classes) {
            if (!type.getType().equals(callback.getDefiningClass())) { changed.add(type); continue; }
            List<Method> methods = new ArrayList<>();
            for (Method method : type.getMethods()) {
                if (method.equals(callback)) {
                    if (!ambiguous) continue;
                    methods.add(new ImmutableMethod(method.getDefiningClass(), "secondCallback", method.getParameters(),
                            method.getReturnType(), method.getAccessFlags(), method.getAnnotations(),
                            method.getHiddenApiRestrictions(), method.getImplementation()));
                }
                methods.add(method);
            }
            changed.add(new ImmutableClassDef(type.getType(), type.getAccessFlags(), type.getSuperclass(),
                    type.getInterfaces(), type.getSourceFile(), type.getAnnotations(), type.getFields(), methods));
        }
        try {
            new DpinMethods(changed);
            throw new AssertionError("Invalid callback structure accepted");
        } catch (IllegalStateException expected) {
            if (!expected.getMessage().equals("DP structure mismatch: STATE_CALLBACK candidates=" + (ambiguous ? 2 : 0)))
                throw new AssertionError("Unexpected diagnostic", expected);
        }
    }
}
