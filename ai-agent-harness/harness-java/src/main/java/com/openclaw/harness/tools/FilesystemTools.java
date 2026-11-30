package com.openclaw.harness.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 文件系统工具集（Python 版 harness/tools/plugins/filesystem.py）。
 *
 * <p>注册 list_dir / read_file / write_file / edit_file 到给定注册表。</p>
 */
public final class FilesystemTools {

    private FilesystemTools() {
    }

    public static void registerAll(ToolRegistry registry, String workspace) {
        final Path base = Paths.get(workspace == null || workspace.isEmpty() ? "." : workspace).toAbsolutePath();

        registry.register("list_dir",
                "列出目录内容。返回所有文件和文件夹的名称。",
                params("path", "string", "目录路径，默认当前目录", false),
                args -> {
                    Path target = base.resolve(argStr(args, "path", ".")).normalize();
                    if (!Files.isDirectory(target)) {
                        return "错误：目录不存在 - " + target;
                    }
                    List<String> entries = new ArrayList<>();
                    try (DirectoryStream<Path> stream = Files.newDirectoryStream(target)) {
                        List<Path> sorted = new ArrayList<>();
                        for (Path entry : stream) {
                            sorted.add(entry);
                        }
                        sorted.sort((a, b) -> a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString()));
                        for (Path entry : sorted) {
                            String name = entry.getFileName().toString();
                            entries.add(Files.isDirectory(entry) ? "[DIR] " + name : "[FILE] " + name);
                        }
                    } catch (IOException e) {
                        return "错误：" + e.getMessage();
                    }
                    return entries.isEmpty() ? "(空目录)" : String.join("\n", entries);
                },
                "filesystem", null);

        registry.register("read_file",
                "读取文件内容。返回文件的完整文本内容。",
                concat(params("path", "string", "文件路径", true),
                        params("start_line", "integer", "起始行号，默认 1", false),
                        params("max_lines", "integer", "最多读取行数，默认全部", false)),
                args -> {
                    Path target = base.resolve(argStr(args, "path")).normalize();
                    if (!Files.isRegularFile(target)) {
                        return "错误：文件不存在 - " + target;
                    }
                    try {
                        List<String> lines = Files.readAllLines(target, StandardCharsets.UTF_8);
                        int start = Math.max(1, argInt(args, "start_line", 1)) - 1;
                        int maxLines = argInt(args, "max_lines", 0);
                        int end = maxLines > 0 ? Math.min(lines.size(), start + maxLines) : lines.size();
                        List<String> selected = lines.subList(start, end);
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < selected.size(); i++) {
                            sb.append(start + i + 1).append(": ").append(selected.get(i)).append('\n');
                        }
                        return sb.toString().trim();
                    } catch (IOException e) {
                        return "错误：" + e.getMessage();
                    }
                },
                "filesystem", null);

        registry.register("write_file",
                "写入文件内容。创建或覆盖文件。",
                concat(params("path", "string", "文件路径", true),
                        params("content", "string", "文件内容", true)),
                args -> {
                    Path target = base.resolve(argStr(args, "path")).normalize();
                    try {
                        if (target.getParent() != null) {
                            Files.createDirectories(target.getParent());
                        }
                        Files.write(target, argStr(args, "content").getBytes(StandardCharsets.UTF_8));
                        return "写入成功: " + target + " (" + argStr(args, "content").length() + " 字符)";
                    } catch (IOException e) {
                        return "错误：" + e.getMessage();
                    }
                },
                "filesystem", null);

        registry.register("edit_file",
                "编辑文件中的指定内容（多级模糊匹配）。",
                concat(params("path", "string", "文件路径", true),
                        params("old_str", "string", "要替换的原始内容", true),
                        params("new_str", "string", "替换后的新内容", true),
                        params("fuzzy", "boolean", "是否启用模糊匹配，默认 true", false)),
                args -> {
                    Path target = base.resolve(argStr(args, "path")).normalize();
                    if (!Files.isRegularFile(target)) {
                        return "错误：文件不存在 - " + target;
                    }
                    try {
                        String content = new String(Files.readAllBytes(target), StandardCharsets.UTF_8);
                        String oldStr = argStr(args, "old_str");
                        String newStr = argStr(args, "new_str");
                        boolean fuzzy = !args.containsKey("fuzzy") || Boolean.TRUE.equals(args.get("fuzzy"));
                        String newContent;
                        String matchLevel;
                        if (content.contains(oldStr)) {
                            newContent = content.replace(oldStr, newStr);
                            matchLevel = "exact";
                        } else if (fuzzy && content.contains(oldStr.replaceAll("\\s+", " "))) {
                            newContent = content.replace(oldStr.replaceAll("\\s+", " "), newStr);
                            matchLevel = "whitespace_normalized";
                        } else if (fuzzy) {
                            // 相似度兜底
                            List<String> lines = Files.readAllLines(target, StandardCharsets.UTF_8);
                            int idx = -1;
                            double best = 0.0;
                            for (int i = 0; i < lines.size(); i++) {
                                double sim = similarity(lines.get(i), oldStr);
                                if (sim > best) {
                                    best = sim;
                                    idx = i;
                                }
                            }
                            if (idx >= 0 && best >= 0.85) {
                                lines.set(idx, newStr);
                                newContent = String.join("\n", lines);
                                matchLevel = "fuzzy_line";
                            } else {
                                return "错误：未找到匹配内容（精确/空白/模糊均未命中）";
                            }
                        } else {
                            return "错误：未找到匹配内容";
                        }
                        Files.write(target, newContent.getBytes(StandardCharsets.UTF_8));
                        return "编辑成功 [" + matchLevel + "]: " + target;
                    } catch (IOException e) {
                        return "错误：" + e.getMessage();
                    }
                },
                "filesystem", null);
    }

    // ── 参数 Schema 辅助 ──────────────────────────────────────

    private static Map<String, Object> params(String name, String type, String description, boolean required) {
        Map<String, Object> prop = new LinkedHashMap<>();
        prop.put("type", type);
        prop.put("description", description);
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put(name, prop);
        schema.put("properties", properties);
        if (required) {
            schema.put("required", java.util.Collections.singletonList(name));
        }
        return schema;
    }

    private static Map<String, Object> concat(Map<String, Object> first, Map<String, Object> second,
                                              Map<String, Object>... rest) {
        Map<String, Object> merged = new LinkedHashMap<>();
        Map<String, Object> properties = new LinkedHashMap<>();
        mergeProperties(properties, first);
        mergeProperties(properties, second);
        for (Map<String, Object> item : rest) {
            mergeProperties(properties, item);
        }
        merged.put("type", "object");
        merged.put("properties", properties);
        List<String> required = new ArrayList<>();
        for (Map.Entry<String, Object> entry : first.entrySet()) {
            if (entry.getKey().equals("required") && entry.getValue() instanceof List) {
                required.addAll((List<String>) entry.getValue());
            }
        }
        for (Map.Entry<String, Object> entry : second.entrySet()) {
            if (entry.getKey().equals("required") && entry.getValue() instanceof List) {
                required.addAll((List<String>) entry.getValue());
            }
        }
        if (!required.isEmpty()) {
            merged.put("required", required);
        }
        return merged;
    }

    @SuppressWarnings("unchecked")
    private static void mergeProperties(Map<String, Object> target, Map<String, Object> schema) {
        Object props = schema.get("properties");
        if (props instanceof Map) {
            target.putAll((Map<String, Object>) props);
        }
        Object required = schema.get("required");
        if (required instanceof List) {
            // required 合并在 concat 中统一处理
        }
    }

    // ── 参数读取辅助 ──────────────────────────────────────────

    private static String argStr(Map<String, Object> args, String key) {
        return argStr(args, key, null);
    }

    private static String argStr(Map<String, Object> args, String key, String fallback) {
        Object v = args.get(key);
        return v == null ? fallback : String.valueOf(v);
    }

    private static int argInt(Map<String, Object> args, String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        if (v == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 简易行相似度（基于公共字符比例的 Jaccard 近似，替代 Python difflib）。 */
    private static double similarity(String a, String b) {
        if (a.isEmpty() && b.isEmpty()) {
            return 1.0;
        }
        java.util.Set<Character> sa = new java.util.HashSet<>();
        java.util.Set<Character> sb = new java.util.HashSet<>();
        for (char c : a.toCharArray()) {
            sa.add(c);
        }
        for (char c : b.toCharArray()) {
            sb.add(c);
        }
        java.util.Set<Character> intersection = new java.util.HashSet<>(sa);
        intersection.retainAll(sb);
        int union = sa.size() + sb.size() - intersection.size();
        return union == 0 ? 0.0 : (2.0 * intersection.size()) / union;
    }
}
