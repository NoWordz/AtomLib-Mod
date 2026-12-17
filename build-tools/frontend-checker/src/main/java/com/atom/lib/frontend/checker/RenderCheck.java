// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.frontend.checker;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;
import org.objectweb.asm.*;

/** Inspects host bytecode only. No Minecraft, mixin, native or mod code is loaded. */
public final class RenderCheck {
    private RenderCheck() {}
    private static final String LIB = "com/atom/lib/client/render/";
    private static final String SKIJA = "io/github/humbleui/skija/";
    private static final Map<String, String> RISKS = Map.of(
        LIB+"SkijaRenderBridge.<init>", "AL001 private bridge on MC context: use MinecraftRenderBridge.openHost or get, including for offscreen targets",
        LIB+"MinecraftRenderBridge.close", "AL002 closing the shared bridge: close your RenderHost instead",
        LIB+"MinecraftRenderBridge.releaseIfOpen", "AL002 platform shutdown belongs to AtomLib: close your RenderHost instead",
        SKIJA+"DirectContext.makeGL", "AL003 private GL context: borrow the frame context when using MC's GL context");
    private static final Map<String, String> NOTES = Map.of(
        SKIJA+"Surface.wrapBackendRenderTarget", "AL101 manual target wrapping: check lifetime and repeated rebuilds, consider drawGlTarget for RGBA8",
        SKIJA+"DirectContext.flushAndSubmit", "AL102 manual submit: check ordering and duplicate submissions before removing any",
        SKIJA+"Image.readPixels", "AL103 image readback: check for GPU to CPU copies on the frame path",
        SKIJA+"Surface.readPixels", "AL103 surface readback: check for GPU to CPU copies on the frame path");

    public record Report(int classes, Set<String> entries, Set<String> risks, Set<String> notes) {
        public String summary() {
            return "AtomLib render check: classes="+classes+" entries="+entries+" risks="+risks.size()+" notes="+notes.size();
        }
    }

    private final Set<String> entries = new TreeSet<>(), risks = new TreeSet<>(), notes = new TreeSet<>();
    private int classes;

    public static Report scan(Collection<Path> paths) throws IOException {
        var check = new RenderCheck();
        for (var path : paths) {
            if (Files.isDirectory(path)) {
                try (var files = Files.walk(path)) {
                    for (var file : files.filter(f -> f.toString().endsWith(".class")).toList())
                        check.inspect(new ClassReader(Files.readAllBytes(file)));
                }
            } else if (path.toString().endsWith(".class")) {
                check.inspect(new ClassReader(Files.readAllBytes(path)));
            } else {
                try (var jar = new JarFile(path.toFile(), false)) {
                    for (var entry : Collections.list(jar.entries())) {
                        if (!entry.getName().endsWith(".class")) continue;
                        try (var in = jar.getInputStream(entry)) { check.inspect(new ClassReader(in)); }
                    }
                }
            }
        }
        return new Report(check.classes, check.entries, check.risks, check.notes);
    }

    private void inspect(ClassReader reader) {
        classes++;
        String type = reader.getClassName().replace('/', '.');
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override public MethodVisitor visitMethod(int access, String method, String desc, String sig, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    int line;
                    @Override public void visitLineNumber(int n, Label start) { line = n; }
                    @Override public void visitMethodInsn(int code, String owner, String name, String descriptor, boolean itf) {
                        call(owner, name);
                    }
                    @Override public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrap, Object... args) {
                        for (Object arg : args) if (arg instanceof Handle h) call(h.getOwner(), h.getName());
                    }
                    private void call(String owner, String name) {
                        if (owner.equals(LIB+"MinecraftRenderBridge") && (name.equals("get") || name.equals("openHost")))
                            entries.add(name);
                        if (owner.equals(LIB+"RenderHost") || owner.equals(LIB+"GuiTextureLayer")
                                || owner.equals(LIB+"PageRenderer"))
                            entries.add(owner.substring(LIB.length())+"."+name);
                        String key = owner+"."+name;
                        String risk = RISKS.get(key), note = NOTES.get(key);
                        if (owner.startsWith("org/lwjgl/opengl/GL") && name.equals("glReadPixels"))
                            note = "AL103 GL readback: check for GPU to CPU copies on the frame path";
                        if (risk == null && note == null) return;
                        String location = type+"."+method+(line > 0 ? ":"+line : "")+" ";
                        if (risk != null) risks.add(location+risk);
                        if (note != null) notes.add(location+note);
                    }
                };
            }
        }, ClassReader.SKIP_FRAMES);
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0) throw new IllegalArgumentException("Expected host JARs or class directories");
        for (String arg : args) {
            var report = scan(List.of(Path.of(arg)));
            System.out.println(Path.of(arg).getFileName()+" "+report.summary());
            report.risks.forEach(System.out::println);
            report.notes.forEach(System.out::println);
        }
    }
}
