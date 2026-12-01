package com.multiagent.v2.service.tool;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 三级匹配编辑的纯单测（不起 Spring 上下文）。
 */
class FileEditServiceTest {

    private final FileEditService service = new FileEditService();

    private Path write(Path dir, String name, String content) throws IOException {
        Path file = dir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("L1 精确匹配：唯一命中直接替换")
    void exactUnique(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.txt", "line1\nline2\nline3\n");
        var outcome = service.edit(f, "line2", "LINE2", false, null);

        assertTrue(outcome.isSuccess());
        assertEquals("exact", outcome.getLevel());
        assertEquals("line1\nLINE2\nline3\n", read(f));
    }

    @Test
    @DisplayName("L1 精确匹配：多处命中且未开 replaceAll → 报错并给出行号")
    void exactAmbiguous(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.txt", "x = 1\nfoo();\nx = 2\nfoo();\n");
        var outcome = service.edit(f, "foo();", "bar();", false, null);

        assertFalse(outcome.isSuccess());
        assertEquals("ambiguous", outcome.getLevel());
        assertNotNull(outcome.getCandidates());
        assertEquals(2, outcome.getCandidates().size());
        assertEquals(2, outcome.getCandidates().get(0));
        // 文件未被修改
        assertEquals("x = 1\nfoo();\nx = 2\nfoo();\n", read(f));
    }

    @Test
    @DisplayName("L1 精确匹配：replaceAll=true 全部替换")
    void exactReplaceAll(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.txt", "foo();\nfoo();\n");
        var outcome = service.edit(f, "foo();", "bar();", true, null);

        assertTrue(outcome.isSuccess());
        assertEquals("exact-all", outcome.getLevel());
        assertEquals(2, outcome.getReplacements());
        assertEquals("bar();\nbar();\n", read(f));
    }

    @Test
    @DisplayName("L2 空白归一：LLM 漏掉缩进仍能命中")
    void whitespaceIndentMismatch(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.py", "def foo():\n    print(\"a\")\n    return 1\n");
        String oldText = "def foo():\nprint(\"a\")\nreturn 1";

        var outcome = service.edit(f, oldText, "def foo():\n    print(\"b\")\n    return 2", false, null);

        assertTrue(outcome.isSuccess());
        assertEquals("whitespace", outcome.getLevel());
        assertTrue(read(f).contains("print(\"b\")"));
        assertTrue(read(f).contains("return 2"));
    }

    @Test
    @DisplayName("L2 空白归一：制表符与空格混用")
    void whitespaceTabVsSpace(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.txt", "\talpha\n\tbeta\n");
        var outcome = service.edit(f, "alpha\nbeta", "ALPHA\nBETA", false, null);

        assertTrue(outcome.isSuccess());
        assertEquals("whitespace", outcome.getLevel());
        assertTrue(read(f).contains("ALPHA"));
    }

    @Test
    @DisplayName("L2 空白归一：全角空格与行内多余空白")
    void whitespaceFullWidthAndExtraSpaces(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.txt", "\u3000key   =   value\n");
        var outcome = service.edit(f, "key = value", "key = VALUE", false, null);

        assertTrue(outcome.isSuccess());
        assertEquals("whitespace", outcome.getLevel());
        assertTrue(read(f).contains("VALUE"));
    }

    @Test
    @DisplayName("L2 空白归一：多块相似 → 不落盘，返回候选行号")
    void whitespaceAmbiguousBlocks(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.txt", "  a\n  b\n---\n  a\n  b\n");
        var outcome = service.edit(f, "a\nb", "c\nd", false, null);

        assertFalse(outcome.isSuccess());
        assertEquals("ambiguous", outcome.getLevel());
        assertTrue(outcome.getCandidates().size() >= 2);
        assertEquals("  a\n  b\n---\n  a\n  b\n", read(f));
    }

    @Test
    @DisplayName("L3 模糊匹配：单字符抄错仍能命中")
    void fuzzyTypo(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.txt", "print(\"hello world\")\nreturn 0\n");
        var outcome = service.edit(f, "print(\"hello wor1d\")\nreturn 0",
                "print(\"hello world\")\nreturn 1", false, null);

        assertTrue(outcome.isSuccess());
        assertEquals("fuzzy", outcome.getLevel());
        assertTrue(read(f).contains("return 1"));
    }

    @Test
    @DisplayName("L3 模糊匹配：低于阈值不替换")
    void fuzzyBelowThreshold(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.txt", "completely different content\n");
        var outcome = service.edit(f, "nothing like this at all", "x", false, null);

        assertFalse(outcome.isSuccess());
        assertEquals("none", outcome.getLevel());
        assertEquals("completely different content\n", read(f));
    }

    @Test
    @DisplayName("边界：oldString 为空 / 文件不存在")
    void invalidInput(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.txt", "abc\n");
        assertFalse(service.edit(f, "", "x", false, null).isSuccess());
        assertFalse(service.edit(dir.resolve("nope.txt"), "abc", "x", false, null).isSuccess());
    }

    @Test
    @DisplayName("CRLF 文件编辑后仍保持 CRLF")
    void preserveCrlf(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.txt", "line1\r\nline2\r\nline3\r\n");
        var outcome = service.edit(f, "line2", "LINE2", false, null);

        assertTrue(outcome.isSuccess());
        String content = read(f);
        assertEquals("line1\r\nLINE2\r\nline3\r\n", content);
        assertFalse(content.replace("\r\n", "").contains("\n"));
    }

    @Test
    @DisplayName("多行替换：保持上下文行不变")
    void multilineReplacementKeepsContext(@TempDir Path dir) throws IOException {
        Path f = write(dir, "a.java", "class A {\n    int x = 1;\n    int y = 2;\n}\n");
        var outcome = service.edit(f, "    int x = 1;\n    int y = 2;",
                "    int x = 10;\n    int y = 20;", false, null);

        assertTrue(outcome.isSuccess());
        String content = read(f);
        assertTrue(content.startsWith("class A {"));
        assertTrue(content.trim().endsWith("}"));
        assertTrue(content.contains("int x = 10"));
    }
}
