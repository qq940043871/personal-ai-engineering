package com.ownrag.index;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ownrag.core.Db;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FTS5 运算符名回归：NOT / AND / OR / NEAR 是语法关键字，不是词。
 *
 * 真实踩坑：评测集里有一道「NOT IN 子查询怎么写」，BM25 的兜底阶梯把 token 裸拼成
 * {@code NOT OR IN OR 子 OR 查 ...}，FTS5 直接语法报错，被 catch 掉 → 零召回 →
 * 表现为"关键词通道什么都没找到"，而向量通道又刚好把那块排在不该在的位置。
 * 修法是每个 token 单独加引号（引号内一律当字面短语）。
 *
 * 这个测试盯的就是那条修法：以后谁"顺手优化"掉引号，这里必须红。
 */
class FtsOperatorTest {

    @TempDir
    Path tmp;

    private Connection conn() throws Exception {
        Path db = tmp.resolve("fts-operator.db");
        Db.initSchema(db);
        return Db.connect(db);
    }

    private static Map<String, Object> chunk(String id, String text, String kb) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("chunk_id", id);
        c.put("doc_id", id.split("#")[0]);
        c.put("kb", kb);
        c.put("text", text);
        return c;
    }

    /** FTS 表 + 实体表都要有行：过滤列（sensitivity/topic/doc_date）在 chunks 上。 */
    private static void index(Connection conn, List<Map<String, Object>> chunks) throws SQLException {
        ChunkStore.keywordUpsert(conn, chunks);
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT OR REPLACE INTO chunks(chunk_id, doc_id, kb, text, meta_json, sensitivity) "
                        + "VALUES (?,?,?,?,?,?)")) {
            for (Map<String, Object> c : chunks) {
                ps.setString(1, String.valueOf(c.get("chunk_id")));
                ps.setString(2, String.valueOf(c.get("doc_id")));
                ps.setString(3, String.valueOf(c.get("kb")));
                ps.setString(4, String.valueOf(c.get("text")));
                ps.setString(5, "{}");
                ps.setString(6, "internal");
                ps.executeUpdate();
            }
        }
    }

    private static List<Map<String, Object>> corpus(Connection conn) throws SQLException {
        List<Map<String, Object>> chunks = new ArrayList<>();
        chunks.add(chunk("d1#0001", "NOT IN 子查询 的写法：先确认字段允许 NULL，再用 EXISTS 改写", "kb1"));
        chunks.add(chunk("d2#0001", "普通的撮合引擎说明，与运算符无关", "kb1"));
        chunks.add(chunk("d3#0001", "A AND B 同时成立才触发这个分支", "kb1"));
        index(conn, chunks);
        return chunks;
    }

    @Test
    void 查询含NOT仍然能召回_而不是语法报错后零召回() throws Exception {
        try (Connection conn = conn()) {
            corpus(conn);
            List<Map<String, Object>> hits =
                    ChunkStore.keywordSearch(conn, "kb1", "NOT IN 子查询 的写法", 10);
            assertFalse(hits.isEmpty(), "含 NOT 的查询不该零召回");
            assertEquals("d1#0001", String.valueOf(hits.get(0).get("chunk_id")));
        }
    }

    @Test
    void 查询含AND同样能召回() throws Exception {
        try (Connection conn = conn()) {
            corpus(conn);
            List<Map<String, Object>> hits = ChunkStore.keywordSearch(conn, "kb1", "A AND B 同时成立", 10);
            assertFalse(hits.isEmpty(), "含 AND 的查询不该零召回");
            assertEquals("d3#0001", String.valueOf(hits.get(0).get("chunk_id")));
        }
    }

    @Test
    void 大写运算符混在中文里也不炸() throws Exception {
        try (Connection conn = conn()) {
            corpus(conn);
            // 第一级短语（含 CJK 整词）必然打不中——索引侧是逐字 token；
            // 要保证的是它静默降级到下一级，而不是抛出去把整条通道废掉
            assertDoesNotThrow(() -> ChunkStore.keywordSearch(conn, "kb1", "NEAR 与 撮合", 10));
            List<Map<String, Object>> hits = ChunkStore.keywordSearch(conn, "kb1", "NEAR 与 撮合", 10);
            assertFalse(hits.isEmpty(), "中文兜底阶梯应当还能命中「撮合」");
        }
    }

    @Test
    void 查询自带的引号会被转义而不是截断语句() throws Exception {
        try (Connection conn = conn()) {
            corpus(conn);
            assertDoesNotThrow(() -> ChunkStore.keywordSearch(conn, "kb1", "他说\"撮合\"是什么意思", 10));
        }
    }

    @Test
    void 纯运算符词不会炸也不会凭空召回无关块() throws Exception {
        try (Connection conn = conn()) {
            List<Map<String, Object>> chunks = new ArrayList<>();
            chunks.add(chunk("d9#0001", "完全无关的一段话，没有任何英文关键字", "kb9"));
            index(conn, chunks);
            List<Map<String, Object>> hits = ChunkStore.keywordSearch(conn, "kb9", "OR", 10);
            assertTrue(hits.isEmpty(), "库里没有 OR 这个词，就不该召回任何块");
        }
    }
}
