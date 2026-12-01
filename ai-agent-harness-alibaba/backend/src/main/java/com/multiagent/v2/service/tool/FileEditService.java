package com.multiagent.v2.service.tool;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 文件编辑：三级匹配（精确 → 空白归一 → 模糊），解决 LLM 抄写代码时缩进/空白不一致导致的
 * 替换失败，以及「替换成功但改错了地方」的静默错误。
 *
 * <p>行为约定（与主流 coding agent 的 edit 工具一致）：</p>
 * <ul>
 *   <li>L1 精确匹配：命中多次且未开 replaceAll 时直接报错，并给出各行号让模型扩充上下文；</li>
 *   <li>L2 空白归一：忽略行首缩进与行内多余空白，按整行块匹配；</li>
 *   <li>L3 模糊匹配：按行块计算相似度，超过阈值且最佳候选唯一时才落盘；</li>
 *   <li>任何一级在「命中不唯一」时都不写文件，只返回候选，避免误改。</li>
 * </ul>
 */
@Slf4j
@Service
public class FileEditService {

    public static final double DEFAULT_FUZZY_THRESHOLD = 0.85;

    /** 模糊匹配的规模上限，防止大块文本拖垮 CPU */
    private static final int MAX_FUZZY_BLOCK_CHARS = 20000;
    private static final int MAX_FUZZY_BLOCK_LINES = 400;

    public EditOutcome edit(Path path, String oldText, String newText,
                            boolean replaceAll, Double fuzzyThreshold) {
        if (oldText == null || oldText.isEmpty()) {
            return EditOutcome.fail("oldString 不能为空");
        }
        if (newText == null) {
            newText = "";
        }
        if (!Files.exists(path)) {
            return EditOutcome.fail("文件不存在: " + path);
        }
        if (!Files.isRegularFile(path)) {
            return EditOutcome.fail("目标不是普通文件: " + path);
        }

        String original;
        try {
            original = Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return EditOutcome.fail("读取文件失败: " + e.getMessage());
        }

        boolean crlf = original.contains("\r\n");
        String content = crlf ? original.replace("\r\n", "\n") : original;
        String oldNormalizedText = oldText.replace("\r\n", "\n");
        String newNormalizedText = newText.replace("\r\n", "\n");
        double threshold = fuzzyThreshold == null ? DEFAULT_FUZZY_THRESHOLD : fuzzyThreshold;

        // ── L1 精确匹配 ─────────────────────────────────────
        List<Integer> exactHits = findAll(content, oldNormalizedText);
        if (exactHits.size() == 1) {
            String updated = splice(content, exactHits.get(0), oldNormalizedText.length(), newNormalizedText);
            return write(path, updated, crlf, EditOutcome.success("exact", 1,
                    "精确匹配替换成功", lineOf(content, exactHits.get(0))));
        }
        if (exactHits.size() > 1) {
            if (replaceAll) {
                String updated = content.replace(oldNormalizedText, newNormalizedText);
                return write(path, updated, crlf, EditOutcome.success("exact-all", exactHits.size(),
                        "精确匹配替换 " + exactHits.size() + " 处", lineOf(content, exactHits.get(0))));
            }
            return EditOutcome.ambiguous("oldString 在文件中出现 " + exactHits.size() + " 次，"
                    + "请提供更多上下文使其唯一，或设置 replaceAll=true", lineNumbers(content, exactHits));
        }

        // ── L2 空白归一 / L3 模糊 ───────────────────────────
        BlockMatch match = matchBlock(content, oldNormalizedText, threshold);
        if (match == null) {
            return EditOutcome.fail("未找到可替换内容（已尝试精确、空白归一、模糊三档，阈值 " + threshold + "）。"
                    + "请先用 file_read 查看真实内容后重试");
        }
        if (!match.unique) {
            return EditOutcome.ambiguous("按行块匹配到 " + match.candidates.size()
                    + " 处相似内容，请扩充 oldString 上下文以唯一定位", match.candidates);
        }

        String updated = splice(content, match.startOffset, match.endOffset - match.startOffset, newNormalizedText);
        String level = match.level;
        return write(path, updated, crlf, EditOutcome.success(level, 1,
                ("whitespace".equals(level) ? "空白归一级匹配替换成功" : "模糊匹配替换成功（相似度 " + String.format("%.2f", match.similarity) + "）"),
                match.startLine));
    }

    // ── 匹配实现 ────────────────────────────────────────────────

    private List<Integer> findAll(String content, String target) {
        List<Integer> hits = new ArrayList<>();
        if (target.isEmpty()) {
            return hits;
        }
        int from = 0;
        while (true) {
            int idx = content.indexOf(target, from);
            if (idx < 0) {
                break;
            }
            hits.add(idx);
            from = idx + target.length();
        }
        return hits;
    }

    private BlockMatch matchBlock(String content, String oldText, double threshold) {
        String[] fileLines = content.split("\n", -1);
        String[] oldLines = trimTrailingEmpty(oldText.split("\n", -1));
        if (oldLines.length == 0 || oldLines.length > 64 * 1024) {
            return null;
        }
        int k = oldLines.length;

        List<String> normOld = new ArrayList<>(k);
        for (String line : oldLines) {
            normOld.add(normalizeLine(line));
        }

        // 行起始偏移
        int[] lineStart = new int[fileLines.length];
        int offset = 0;
        for (int i = 0; i < fileLines.length; i++) {
            lineStart[i] = offset;
            offset += fileLines[i].length() + 1;
        }

        List<BlockMatch> candidates = new ArrayList<>();
        for (int i = 0; i + k <= fileLines.length; i++) {
            boolean exactNorm = true;
            for (int j = 0; j < k; j++) {
                if (!normalizeLine(fileLines[i + j]).equals(normOld.get(j))) {
                    exactNorm = false;
                    break;
                }
            }
            if (exactNorm) {
                candidates.add(buildMatch(content, fileLines, lineStart, i, k, "whitespace", 1.0d));
                if (candidates.size() > 1) {
                    break;
                }
            }
        }
        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        if (candidates.size() > 1) {
            BlockMatch result = new BlockMatch();
            result.unique = false;
            result.candidates = new ArrayList<>();
            for (BlockMatch c : candidates) {
                result.candidates.add(c.startLine);
            }
            return result;
        }

        // L3 模糊：只在规模可控时启用
        String joinedOld = String.join("\n", normOld);
        if (k > MAX_FUZZY_BLOCK_LINES || joinedOld.length() > MAX_FUZZY_BLOCK_CHARS) {
            return null;
        }
        double best = 0d;
        int bestIndex = -1;
        int secondIndex = -1;
        double second = 0d;
        for (int i = 0; i + k <= fileLines.length; i++) {
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < k; j++) {
                if (j > 0) {
                    sb.append('\n');
                }
                sb.append(normalizeLine(fileLines[i + j]));
            }
            double sim = similarity(sb.toString(), joinedOld);
            if (sim > best) {
                second = best;
                secondIndex = bestIndex;
                best = sim;
                bestIndex = i;
            } else if (sim > second) {
                second = sim;
                secondIndex = i;
            }
        }
        if (bestIndex < 0 || best < threshold) {
            return null;
        }
        BlockMatch fuzzy = buildMatch(content, fileLines, lineStart, bestIndex, k, "fuzzy", best);
        // 次优候选也超阈值且接近时，视为不唯一，交给模型补充上下文
        if (second >= threshold && secondIndex >= 0 && (best - second) < 0.05d) {
            fuzzy.unique = false;
            fuzzy.candidates = new ArrayList<>(List.of(fuzzy.startLine, secondIndex + 1));
        }
        return fuzzy;
    }

    private BlockMatch buildMatch(String content, String[] fileLines, int[] lineStart,
                                  int startLineIdx, int lineCount, String level, double similarity) {
        BlockMatch match = new BlockMatch();
        match.unique = true;
        match.level = level;
        match.similarity = similarity;
        match.startLine = startLineIdx + 1;
        int lastIdx = startLineIdx + lineCount - 1;
        String firstLine = fileLines[startLineIdx];
        match.startOffset = lineStart[startLineIdx] + leadingWhitespace(firstLine);
        match.endOffset = lineStart[lastIdx] + stripTrailing(fileLines[lastIdx]).length();
        if (match.endOffset < match.startOffset) {
            match.endOffset = match.startOffset;
        }
        return match;
    }

    private String[] trimTrailingEmpty(String[] lines) {
        int end = lines.length;
        while (end > 0 && lines[end - 1].isEmpty()) {
            end--;
        }
        String[] result = new String[end];
        System.arraycopy(lines, 0, result, 0, end);
        return result;
    }

    private String normalizeLine(String line) {
        return line.replaceAll("[\\t\\u00A0\\u3000]", " ").trim().replaceAll(" +", " ");
    }

    private int leadingWhitespace(String line) {
        int i = 0;
        while (i < line.length() && Character.isWhitespace(line.charAt(i))) {
            i++;
        }
        return i;
    }

    private String stripTrailing(String line) {
        int end = line.length();
        while (end > 0 && Character.isWhitespace(line.charAt(end - 1))) {
            end--;
        }
        return line.substring(0, end);
    }

    private double similarity(String a, String b) {
        if (a.equals(b)) {
            return 1.0d;
        }
        int max = Math.max(a.length(), b.length());
        if (max == 0) {
            return 1.0d;
        }
        return 1.0d - (double) levenshtein(a, b) / max;
    }

    /** 带宽带上界的编辑距离，避免大文本退化 */
    private int levenshtein(String a, String b) {
        int n = a.length();
        int m = b.length();
        if (n == 0) {
            return m;
        }
        if (m == 0) {
            return n;
        }
        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int j = 0; j <= m; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        return prev[m];
    }

    private String splice(String content, int offset, int length, String replacement) {
        return content.substring(0, offset) + replacement + content.substring(offset + length);
    }

    private EditOutcome write(Path path, String updated, boolean crlf, EditOutcome outcome) {
        try {
            String toWrite = crlf ? updated.replace("\n", "\r\n") : updated;
            Files.writeString(path, toWrite, StandardCharsets.UTF_8);
            return outcome;
        } catch (IOException e) {
            return EditOutcome.fail("写回文件失败: " + e.getMessage());
        }
    }

    private int lineOf(String content, int offset) {
        int line = 1;
        for (int i = 0; i < Math.min(offset, content.length()); i++) {
            if (content.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    private List<Integer> lineNumbers(String content, List<Integer> offsets) {
        List<Integer> lines = new ArrayList<>();
        for (Integer offset : offsets) {
            lines.add(lineOf(content, offset));
        }
        return lines;
    }

    // ── 结果结构 ────────────────────────────────────────────────

    private static class BlockMatch {
        boolean unique = true;
        String level = "whitespace";
        double similarity = 1.0d;
        int startOffset;
        int endOffset;
        int startLine;
        List<Integer> candidates = new ArrayList<>();
    }

    @lombok.Data
    public static class EditOutcome {
        private boolean success;
        private String level;
        private String message;
        private int replacements;
        private int line;
        private List<Integer> candidates;

        static EditOutcome fail(String message) {
            EditOutcome o = new EditOutcome();
            o.success = false;
            o.level = "none";
            o.message = message;
            return o;
        }

        static EditOutcome ambiguous(String message, List<Integer> lines) {
            EditOutcome o = fail(message);
            o.level = "ambiguous";
            o.candidates = lines;
            return o;
        }

        static EditOutcome success(String level, int replacements, String message, int line) {
            EditOutcome o = new EditOutcome();
            o.success = true;
            o.level = level;
            o.replacements = replacements;
            o.message = message;
            o.line = line;
            return o;
        }

        public Map<String, Object> toMap(String filePath) {
            Map<String, Object> map = new HashMap<>();
            map.put("success", success);
            map.put("level", level);
            map.put("message", message);
            map.put("replacements", replacements);
            map.put("filePath", filePath);
            if (line > 0) {
                map.put("line", line);
            }
            if (candidates != null && !candidates.isEmpty()) {
                map.put("candidateLines", candidates);
            }
            return map;
        }
    }
}
