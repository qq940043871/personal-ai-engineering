# 重排序：候选池的最后一刀，不是第一选择

RAG 效果不好，最常见的建议是"加个 rerank"。

这个建议有时候对，有时候纯属浪费时间。区别在于：**问题出在排序，还是出在召回。**

这篇把 rerank 的适用边界讲清楚，包括它修不了什么。

---

## 一、rerank 在做什么

检索阶段用的是 **bi-encoder**：查询和文档**分别**编码成向量，然后算距离。

这个设计是为了能预计算——文档向量可以离线算好，查询时只算一次，然后在千万级向量里做近邻搜索。代价是：**查询和文档在编码时互相看不见**。

rerank 用的是 **cross-encoder**：把 `(查询, 文档)` 拼在一起送进模型，输出一个相关性分数。

因为两者在模型内部就"见过面"，判断精度明显更高。代价也很直接：

| | bi-encoder（检索） | cross-encoder（重排） |
|---|---|---|
| 能否预计算 | ✅ 文档向量离线算 | ❌ 每个查询都要重算 |
| 单次成本 | 一次编码 + ANN 搜索 | 一次前向/文档 |
| 可处理规模 | 千万级 | 几十条 |
| 精度 | 中 | 高 |

所以 rerank 不能代替检索，它只能对**已经召回的少数候选**做精排。

**候选池大小就是这个约束的具体体现**：召回 20–50 条，重排后取 5–10 条。想重排 1000 条？延迟先崩。

---

## 二、rerank 能修什么，不能修什么

| 问题 | rerank 有用吗 |
|---|---|
| 正确答案在候选池里排第 12，被 top-8 截掉了 | ✅ 有用 |
| 语义相近的干扰项排在前面 | ✅ 有用 |
| 答案根本不在候选池里 | ❌ **无用** |
| 解析时这一页就没抽出来 | ❌ 无用 |
| 权限过滤把正确答案过滤掉了 | ❌ 无用 |
| 后过滤导致返回条数不足 | ❌ 无用（而且会掩盖问题） |
| 块被切碎，语义不完整 | ❌ 无用 |

**判断标准很简单**：先测"正确答案在召回后的排位分布"。

- 如果 90% 的正确答案都在 top-10 里 → 排序不是瓶颈，rerank 收益很小
- 如果正确答案经常排在 15–40 位 → rerank 有价值
- 如果正确答案经常**不在 top-50 里** → 召回有问题，先修召回，别碰 rerank

**这一步不做，加 rerank 就是在黑箱里调参。** 而且它通常会"看起来有效"——因为重排会让输出顺序变化，你会误以为是改善。

---

## 三、标准配置

```
① 双路召回：向量 top-20 + BM25 top-20
② RRF 融合 → 得到候选池（约 20-30 条去重后）
③ rerank：cross-encoder 精排                      [已实现]
④ 阈值剪枝：分数低于阈值直接丢弃                    [已设计，尚未开发]
⑤ 裁剪：取前 topN 条进上下文（topN = base/2*2，为 0 时兜底 8）   [已实现]
```

两个细节：

**③ 的输入是融合后的候选池，不是单路结果**。对单路结果重排，等于放弃了另一路的召回。

**⑤ 那个 `/2*2` 不是“砍一半”**。`base=12` 时算出来还是 12：它只把奇数向下取偶（9 → 8），加上“为 0 时兜底 8”。所以真正的裁剪量就是 `top_n` 本身，不是它的一半。

**④ 阈值剪枝这一步没做**。现在只有两处"分数门槛"：rerank 的 topN 截断（按名次，不按分数），以及闸门一的最高分下限 `MIN_RERANK_SCORE = 0.05`（只看第一名够不够格，不看其余条目）。

后果要说清楚：候选池 12 条里有 9 条是 0.02 分的噪声，只要第 1 名过 0.05，整批都会进上下文。**这正是"给模型编造的机会"**。逐条剪枝不难（`score < threshold` 直接丢），难的是阈值要按模型标定——同一个 0.3，bge-reranker 和别的模型不是一个含义。所以先把"阈值剪枝"标成待开发，而不是随手填一个数。

---

## 四、没有 rerank 服务怎么办

这是我这里最实际的问题：**本地推理引擎通常不提供 rerank 接口**。

三种处理：

| 方案 | 做法 | 取舍 |
|---|---|---|
| **RRF 顺序兜底** | 没有 rerank 服务时，直接用 RRF 融合顺序 | 精度略低，零成本、零依赖 |
| **独立 rerank 服务** | 单独部署一个 cross-encoder 服务 | 多一个组件、多一份显存 |
| **用 LLM 打分** | 让生成模型给候选块打分 | 贵、慢、不稳定（不推荐） |

我选的是第一条为默认，第二条为可选。理由是：**RRF 的顺序在多数场景下已经够用**，而 rerank 的边际收益需要评测集才能证明。

**关键设计**：rerank 必须是"可选组件"，接口化，三态明确：

```java
public final class RerankResult {
    /** 三态都返回候选：未启用（原序）/ 成功（重排）/ 失败（原序 + note 写原因） */
    public final List<Map<String, Object>> candidates;
    /** 降级原因：未启用 / provider 未配置 / HTTP 4xx / 超时……写进响应与 trace */
    public final String note;
}

// provider = ""（未启用，RRF 兜底）| "service"（自建 /rerank）| "siliconflow"（云 API）
RerankResult rerank(Settings settings, String query,
                    List<Map<String, Object>> candidates, int topN);
```

实现上只有两个 provider：自建 `service`（老的 pairs 协议）和 SiliconFlow 云 API（平铺 documents + `results[].index` 回映）。**`provider` 留空但 `base_url` 非空会被推断成 `service`**，对着云 API 打过去只会 4xx 然后静默降级——配云 API 必须显式写 `provider: siliconflow`，这是踩过的坑。

**失败不能中断请求**。rerank 服务挂了，用户应该拿到"稍微差一点但可用"的答案，而不是 500。

但这三态都要能被测试锁住，也要能被观测到——否则"rerank 其实一直没生效"这种事，你半年后才会发现。所以 `note` 不是内部日志，它随 `rerank` 事件一起下发，页面上直接能看到"本轮重排未启用 / 服务失败已降级"。

---

## 五、rerank 与过滤的配合

一个容易忽略的组合问题：

```
先过滤后召回 → 召回 20 条 → rerank → 取 8 条
```

如果过滤把候选池压到只剩 6 条，rerank 后还是 6 条，最终进上下文 6 条。

**这没问题，但必须可观测**。你要能区分：

- 候选池本来就只有 6 条（**过滤太紧**）→ 看 `retrieval` 事件里两路各召回多少、`fuse` 后剩多少
- 候选池有 30 条，rerank 后只剩 8 条（**正常的 topN 截断**）→ 看 `rerank.before / after / dropped`
- 候选池有 30 条，rerank 正常，但第 1 名分数只有 0.01（**闸门一拦下**）→ 看 `gate` 结论里的最高分

三种情况在日志里如果长得一样，闸门一就会把前两种误判成"没有依据"，返回"未找到有效依据"——而用户明明知道库里有这份文件。

> 初稿还列了第四种"24 条被 rerank 阈值剪掉"，**这一种现在不会发生**，因为逐条阈值剪枝还没实现（见第三节）。等剪枝落地，`dropped` 要拆成 `dropped_by_rank` 与 `dropped_by_score` 两个数，否则又回到"三种原因长得一样"的老问题。

---

## 六、常见的三个误区

**误区一：rerank 能提升"召回率"**

不能。召回率由检索阶段决定，rerank 只改变**排序**。

如果正确答案不在候选池，rerank 无能为力。这也是为什么上面强调先测"排位分布"。

**误区二：rerank 模型越大越好**

大模型确实更准，但延迟也更高。检索要进 Prompt，**晚到的高延迟比略差的排序更伤体验**。

而且 rerank 的收益是边际递减的：从"没有 rerank"到"有个中等模型"收益最大，再往上模型变大，收益变小。

**误区三：rerank 之后不需要裁剪**

rerank 给的是排序，不是删减。

10 条不相关内容里夹 1 条相关，即使 rerank 把相关的排到第 1 位，剩下 9 条仍然会进上下文——**这就是给模型编造的机会**。

所以裁剪是必须的：**宁窄勿宽**。

---

## 七、验收测试

```java
@Test
void rerank_disabled_fallback() {              // 未启用时返回原顺序，不报错
    RerankResult r = client.rerank(settingsWithProvider(""), "q", candidates, 8);
    assertEquals(ids(candidates), ids(r.candidates));
    assertTrue(r.note.contains("未启用"));
}

@Test
void rerank_success_reorders() {               // 启用且成功时确实改变顺序
    RerankResult r = client.rerank(siliconflowSettings(), "q", candidates, 8);
    assertNotEquals(ids(candidates), ids(r.candidates));
}

@Test
void rerank_failure_degrades() {               // 服务失败时返回原顺序 + note 写原因
    // MockWebServer 返回 500
    RerankResult r = client.rerank(serviceSettings(), "q", candidates, 8);
    assertEquals(ids(candidates), ids(r.candidates));
    assertFalse(r.note.isEmpty());
}

// void threshold_prunes()  ← 暂缺：逐条阈值剪枝还没实现，没有可断言的阈值行为

@Test
void rerank_input_is_fused_pool() {            // 重排输入必须是融合后的候选池
    List<Map<String, Object>> pool = HybridSearch.fuse(bm25, vector);
    assertTrue(pool.size() >= Math.max(bm25.size(), vector.size()));
}
```

第三个测试（失败降级）最有价值：它锁住的是"服务挂了系统还能用"这条底线。

> 现有回归在 `retrieve/RetrieveTest` 里：用 MockWebServer 模拟 4xx/5xx/超时，断言降级顺序与 `note`；`rerank.before/after/dropped` 的字段形状也在同一批断言里。第五个（输入是融合池）是靠调用链保证的：`rerank` 只接收 `HybridSearch` 的输出，没有"从单路直接重排"的入口。

---

## 八、这篇的结论

1. **rerank 只精排，不召回**。它修不了"答案不在候选池里"。
2. **上 rerank 之前先测排位分布**，否则是在黑箱里调参。
3. **输入是融合后的候选池**，不是单路结果。
4. **裁剪已做，阈值剪枝未做**：现在只有 topN 截断 + 闸门一最高分下限 0.05，逐条剪枝是待开发项。
5. **rerank 必须是可选组件**，三态明确，失败不中断请求。
6. **"候选不足"的原因要能区分**：过滤太紧 / topN 截断 / 闸门拦下——三者观测字段不同，不能长得一样。

下一篇是整条链路的安全网：**评测集**。没有它，前面所有调参都是玄学。

---

*口径说明：候选池 20–50 / 输出 5–10 为常用配置，本项目默认 `top_n=12`、rerank 偶数化下限 8；逐条阈值剪枝未实现，`MIN_RERANK_SCORE=0.05` 是闸门一的最高分下限，不是逐条剪枝阈值。*
