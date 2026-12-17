// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.frontend.checker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;
import java.nio.file.*;
import java.util.List;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class RenderCheckTest {
    @TempDir Path dir;
    private static final String LIB = "com/atom/lib/client/render/";

    @Test void distinguishesOwnersMethodReferencesAndReadback() throws Exception {
        var c = new ClassWriter(0);
        c.visit(V17, ACC_PUBLIC, "mod/Ui", null, "java/lang/Object", null);
        var m = c.visitMethod(ACC_STATIC,"paint","()V",null,null);
        var label = new Label();
        m.visitLabel(label);
        m.visitLineNumber(23, label);
        m.visitMethodInsn(INVOKESTATIC,LIB+"MinecraftRenderBridge","get","()L"+LIB+"MinecraftRenderBridge;",false);
        m.visitMethodInsn(INVOKEVIRTUAL,LIB+"MinecraftRenderBridge","close","()V",false);
        m.visitMethodInsn(INVOKESTATIC,LIB+"MinecraftRenderBridge","releaseIfOpen","()V",false);
        m.visitMethodInsn(INVOKESTATIC,"io/github/humbleui/skija/DirectContext","makeGL","()V",false);
        m.visitMethodInsn(INVOKESTATIC,"org/lwjgl/opengl/GL11","glReadPixels","()V",false);
        m.visitMethodInsn(INVOKESTATIC,"example/DirectContext","makeGL","()V",false);
        m.visitInvokeDynamicInsn("apply","()Ljava/util/function/Function;",
                new Handle(H_INVOKESTATIC,"mod/Bootstrap","metafactory","()V",false),
                new Handle(H_NEWINVOKESPECIAL,LIB+"SkijaRenderBridge","<init>","(Lcom/atom/lib/RuntimeHandle;)V",false));
        m.visitInsn(POP);
        m.visitInsn(ACONST_NULL);
        m.visitMethodInsn(INVOKEVIRTUAL,LIB+"PageRenderer","drawMain","()V",false);
        m.visitInsn(RETURN);
        m.visitMaxs(1,0);
        m.visitEnd();
        c.visitEnd();
        var file = dir.resolve("Ui.class");
        Files.write(file, c.toByteArray());
        var r = RenderCheck.scan(List.of(dir));
        assertEquals(1,r.classes());
        assertTrue(r.entries().contains("get"));
        assertTrue(r.entries().contains("PageRenderer.drawMain"));
        assertEquals(4,r.risks().size());
        assertTrue(r.risks().stream().anyMatch(s -> s.contains("AL002 platform shutdown")));
        for (String id : List.of("AL001","AL002","AL003"))
            assertTrue(r.risks().stream().anyMatch(s -> s.startsWith("mod.Ui.paint:23 "+id)));
        assertEquals(1,r.notes().size());
        Path jar = dir.resolve("host.jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("mod/Ui.class"));
            out.write(c.toByteArray());
        }
        assertEquals(r, RenderCheck.scan(List.of(jar)));
    }

    @Test void stringsAndUnrelatedCallsAreNotFindings() throws Exception {
        assertThrows(java.io.IOException.class, () -> RenderCheck.scan(List.of(dir.resolve("missing.jar"))));
        try (var in = RenderCheckTest.class.getResourceAsStream("RenderCheckTest.class")) {
            Files.copy(in, dir.resolve("test.class"));
        }
        var r = RenderCheck.scan(List.of(dir));
        assertTrue(r.risks().isEmpty() && r.notes().isEmpty() && r.entries().isEmpty());
    }
}
