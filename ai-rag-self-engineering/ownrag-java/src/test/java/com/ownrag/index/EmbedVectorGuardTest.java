package com.ownrag.index;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ownrag.core.StepContext;
import com.ownrag.core.StepResult;
import com.ownrag.retrieve.RetrieveTest;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写入侧向量质量断言：全零 / 维度不一致 / NaN 一律拒收，且**不许走 allow_skip 降级**。
 *
 * 为什么这条比查询侧那条重要：查询侧向量坏了，那一次问答答不上来，用户当场就发现了；
 * 写入侧向量坏了，文档照常入库、索引照常"成功"，只是从此永远搜不到——等到有人问起，
 * 排查路径会先去怀疑切分、怀疑语料、怀疑模型，最后才想到向量本身是零。
 */
class EmbedVectorGuardTest {

    @TempDir
    Path tmp;

    private static List<Double> vec(double... xs) {
        List<Double> v = new ArrayList<>(xs.length);
        for (double x : xs) {
            v.add(x);
        }
        return v;
    }

    @Test
    void 正常向量通过() {
        assertDoesNotThrow(() -> Embedder.assertVectorsUsable(
                Arrays.asList(vec(0.1, -0.2, 0.3), vec(0.0, 0.0, 0.5)), "bge-m3"));
    }

    @Test
    void 全零向量被拒() {
        Embedder.VectorInvalidError e = assertThrows(Embedder.VectorInvalidError.class,
                () -> Embedder.assertVectorsUsable(Arrays.asList(vec(0.1, 0.2), vec(0.0, 0.0)), "bge-m3"));
        assertEquals(1, e.index);
        assertTrue(e.getMessage().contains("全零"), e.getMessage());
    }

    @Test
    void 维度不一致被拒() {
        Embedder.VectorInvalidError e = assertThrows(Embedder.VectorInvalidError.class,
                () -> Embedder.assertVectorsUsable(Arrays.asList(vec(0.1, 0.2), vec(0.1, 0.2, 0.3)), "bge-m3"));
        assertTrue(e.getMessage().contains("维度"), e.getMessage());
    }

    @Test
    void 空向量被拒() {
        assertThrows(Embedder.VectorInvalidError.class,
                () -> Embedder.assertVectorsUsable(Arrays.asList(vec(0.1), new ArrayList<Double>()), "bge-m3"));
    }

    @Test
    void NaN与无穷被拒() {
        assertThrows(Embedder.VectorInvalidError.class,
                () -> Embedder.assertVectorsUsable(Arrays.asList(vec(0.1, Double.NaN)), "bge-m3"));
        assertThrows(Embedder.VectorInvalidError.class,
                () -> Embedder.assertVectorsUsable(Arrays.asList(vec(Double.POSITIVE_INFINITY, 0.1)), "bge-m3"));
    }

    @Test
    void 空批被拒() {
        assertThrows(Embedder.VectorInvalidError.class,
                () -> Embedder.assertVectorsUsable(new ArrayList<List<Double>>(), "bge-m3"));
    }

    /** 不合格向量必须让任务失败进待办：allow_skip=true 也不许被吞成"BM25 单路"。 */
    @Test
    void allowSkip为真时也不降级() {
        Embedder stub = new Embedder(null) {
            @Override
            public List<List<Double>> embedTexts(com.ownrag.config.Settings settings, List<String> texts,
                                                 int batch, String model) {
                throw new Embedder.VectorInvalidError(0, "全零（模型 bge-m3）：常见成因是输入被截成空串");
            }
        };
        StepContext ctx = new StepContext("d1", "t1", "kb1", null,
                new RetrieveTest.SettingsBuilder().dataDir(tmp.resolve("emb")).build());
        List<Map<String, Object>> chunks = new ArrayList<>();
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("chunk_id", "d1#0001");
        c.put("text", "正文");
        chunks.add(c);
        ctx.data.put("chunks", chunks);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("allow_skip", true);
        StepResult r = new EmbedStep(stub).run(ctx, params);
        assertFalse(r.ok, "向量不合格不该被 allow_skip 降级成 ok");
        assertTrue(r.error.contains("向量质量校验失败"), r.error);
    }

    /** 正常路径仍应写入 embeddings（防止上面的守卫把好数据也拦了）。 */
    @Test
    void 正常向量照常写入ctx() {
        Embedder stub = new Embedder(null) {
            @Override
            public List<List<Double>> embedTexts(com.ownrag.config.Settings settings, List<String> texts,
                                                 int batch, String model) {
                List<List<Double>> out = new ArrayList<>();
                for (int i = 0; i < texts.size(); i++) {
                    out.add(vec(0.1, 0.2, 0.3));
                }
                return out;
            }
        };
        StepContext ctx = new StepContext("d1", "t1", "kb1", null,
                new RetrieveTest.SettingsBuilder().dataDir(tmp.resolve("emb")).build());
        List<Map<String, Object>> chunks = new ArrayList<>();
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("chunk_id", "d1#0001");
        c.put("text", "正文");
        chunks.add(c);
        ctx.data.put("chunks", chunks);

        StepResult r = new EmbedStep(stub).run(ctx, new LinkedHashMap<String, Object>());
        assertTrue(r.ok, r.error);
        assertEquals(1, ((List<?>) ctx.data.get("embeddings")).size());
    }
}
