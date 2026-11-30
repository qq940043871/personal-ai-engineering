package com.openclaw.harness.prompt;
import com.openclaw.harness.util.Log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 模块化 Prompt 构建器（Python 版 harness/prompt/builder.py）。
 *
 * <p>动态组装 System Prompt：文件加载（AGENTS.md 等）+ 运行时片段 + 优先级排序。</p>
 */
public class PromptBuilder {

    private final Path workspace;
    private final List<PromptSection> sections = new ArrayList<>();

    public PromptBuilder(String workspace) {
        this.workspace = Paths.get(workspace == null || workspace.isEmpty() ? "." : workspace);
    }

    /** 加载 AGENTS.md（项目级规范）。 */
    public PromptBuilder loadAgentsMd() {
        loadIfExists(workspace.resolve("AGENTS.md"), "agents_md", 10);
        return this;
    }

    /** 加载 IDENTITY.md（Agent 身份，最高优先级）。 */
    public PromptBuilder loadIdentity() {
        loadIfExists(workspace.resolve(".workbuddy").resolve("IDENTITY.md"), "identity", 5);
        return this;
    }

    /** 加载 Skill 说明文件（skills/&lt;name&gt;.md）。 */
    public PromptBuilder loadSkills(List<String> skillNames) {
        if (skillNames == null) {
            return this;
        }
        Path skillsDir = workspace.resolve("skills");
        if (Files.isDirectory(skillsDir)) {
            for (String name : skillNames) {
                loadIfExists(skillsDir.resolve(name + ".md"), "skill:" + name, 20);
            }
        }
        return this;
    }

    /** 添加一个运行时片段。 */
    public PromptBuilder addSection(String name, String content, int priority) {
        sections.add(new PromptSection(name, content, priority, true));
        return this;
    }

    /** 按优先级（数字越小越靠前）组装最终 System Prompt。 */
    public String build() {
        List<PromptSection> sorted = new ArrayList<>(sections);
        sorted.sort(Comparator.comparingInt(PromptSection::getPriority));
        StringBuilder sb = new StringBuilder();
        for (PromptSection section : sorted) {
            if (!section.isEnabled()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append(section.getContent());
        }
        return sb.toString();
    }

    private void loadIfExists(Path path, String name, int priority) {
        if (Files.isRegularFile(path)) {
            try {
                String content = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
                sections.add(new PromptSection(name, content, priority, true));
            } catch (IOException e) {
                Log.warn( "读取 {0} 失败: {1}", path, e.toString());
            }
        }
    }

    /** Prompt 的一个独立片段。 */
    public static class PromptSection {

        private final String name;
        private final String content;
        private final int priority;
        private final boolean enabled;

        PromptSection(String name, String content, int priority, boolean enabled) {
            this.name = name;
            this.content = content;
            this.priority = priority;
            this.enabled = enabled;
        }

        public String getName() {
            return name;
        }

        public String getContent() {
            return content;
        }

        public int getPriority() {
            return priority;
        }

        public boolean isEnabled() {
            return enabled;
        }
    }
}
