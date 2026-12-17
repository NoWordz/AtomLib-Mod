// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.frontend.checker;

import java.io.File;
import java.io.IOException;
import java.util.Set;
import org.gradle.api.*;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;

/** Independent of the frontend contract lock. Apply to each mod project that owns rendering. */
public final class RenderCheckPlugin implements Plugin<Project> {
    @Override public void apply(Project project) {
        project.getTasks().register("atomlibRenderGuide", Guide.class, task -> {
            task.setGroup("help");
            task.getLanguage().convention(project.getProviders().gradleProperty("atomlibGuideLanguage").orElse("zh"));
            task.setDescription("Choose a rendering path, see cache benefits and host responsibilities");
        });
        project.getPluginManager().withPlugin("java", ignored -> {
            var check = project.getTasks().register("atomlibRenderCheck", Scan.class, task -> {
                task.setGroup("verification");
                task.setDescription("Inspect production classes for private bridges and GPU transfer risks");
                task.getStrict().convention(false);
            });
            project.getExtensions().getByType(SourceSetContainer.class).all(set -> {
                if (Set.of("main","client").contains(set.getName())) {
                    // Gradle includes unset output directories for source sets with no sources.
                    var outputs = set.getOutput().getClassesDirs().filter(File::isDirectory);
                    check.configure(task -> task.getHostClasses().from(outputs));
                }
            });
            project.getTasks().matching(t -> Set.of("check","jar","runClient")
                    .contains(t.getName())).configureEach(task -> task.dependsOn(check));
        });
    }

    public abstract static class Guide extends DefaultTask {
        @Input public abstract Property<String> getLanguage();

        @TaskAction public void show() throws IOException {
            String file = switch (getLanguage().get()) {
                case "en" -> "choosing-atomlib-en.md";
                case "zh" -> "choosing-atomlib.md";
                default -> throw new GradleException("Expected -PatomlibGuideLanguage=zh or en");
            };
            try (var in = RenderCheckPlugin.class.getResourceAsStream(file)) {
                if (in == null) throw new GradleException("Missing AtomLib rendering guide in checker JAR");
                getLogger().lifecycle(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
        }
    }

    public abstract static class Scan extends DefaultTask {
        @InputFiles @PathSensitive(PathSensitivity.RELATIVE)
        public abstract ConfigurableFileCollection getHostClasses();
        @Input public abstract Property<Boolean> getStrict();

        @TaskAction public void runCheck() throws IOException {
            var paths = new java.util.ArrayList<java.nio.file.Path>();
            for (File input : getHostClasses()) {
                if (!input.exists()) {
                    String msg = "AtomLib: missing render check input " + input;
                    if (getStrict().get()) throw new GradleException(msg);
                    getLogger().warn(msg);
                } else paths.add(input.toPath());
            }
            var result = RenderCheck.scan(paths);
            getLogger().lifecycle(result.summary());
            if (result.entries().isEmpty() || !result.risks().isEmpty())
                getLogger().lifecycle("See atomlibRenderGuide for shared bridge setup and optional page caching.");
            if (result.classes() == 0) {
                String msg = "AtomLib: no host classes inspected. Check source sets and hostClasses.";
                if (getStrict().get()) throw new GradleException(msg);
                getLogger().warn(msg);
            }
            result.risks().forEach(s -> getLogger().warn(s));
            result.notes().forEach(s -> getLogger().lifecycle(s));
            if (getStrict().get() && !result.risks().isEmpty())
                throw new GradleException("Review AtomLib render risks above before starting Minecraft");
        }
    }
}
