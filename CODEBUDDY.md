# CODEBUDDY.md

This file provides guidance to CodeBuddy Code when working with code in this repository.

## What this repo is

A personal AI-engineering learning workspace: a monorepo aggregating several independent
subprojects side by side. There is no single build, package manifest, or test suite at the
root — each subproject is self-contained and is developed/run on its own.

The root README and the tree below list the same eight subproject directories (2026-11: the retired single-file portal was removed and `ai-tools/` added).

## Layout

```
personal-ai-engineering/
├── ai-agent-harness/ # Multi-agent runtime framework — Python 版 harness/ 包已于 2026-11-30 删除
│   └── harness-java/    # 现役实现 (JDK 1.8 + Spring Boot 2.7.18, OkHttp 手写 HTTP 薄客户端)
├── ai-agent-harness-alibaba/  # Spring AI Alibaba 多智能体管理平台 (2026-11-30 由 personal-multi-agent-java 并入)
├── ai-study-labs/    # AI study主工程: framework learning code + prompt collections (numbered dirs)
├── ai-study-note/    # Static course site + LLM interview question bank (HTML/JS)
├── ai-rag-ollama/    # Local Ollama chat + RAG experiments (Flask + Chroma)
├── ai-rag-dify/      # Dify / RAGFlow knowledge-base tooling + notes (relocated from ai-study-labs)
├── ai-rag-self-engineering/  # Self-built RAG engineering (ownrag): 公众号系列 (21 篇) + 内部资料 + FastAPI skeleton
├── ai-tools/         # Standalone tools/scripts (moved from ai-study-labs/50_tools in 2026-11)
├── README.md
├── CODEBUDDY.md
└── .gitignore
```

## ai-agent-harness

From-scratch reimplementation following the course《从 0 开始构建 Agent Harness》.

**2026-11-30: the entire Python line was retired** — `harness/` package plus `main.py` / `web.py` /
`gui.py` / `tests/` / `config/` / `demos/` / `web/` / `requirements.txt` / `setup_env.*` are all
deleted (git rm). The Java port `ai-agent-harness/harness-java/` (JDK 1.8 + Spring Boot 2.7.18,
OkHttp hand-written HTTP thin client, no model SDK) is now the only implementation. See
`ai-agent-harness/harness-java/README.md` for the module mapping and usage. Only `agnes-3.0-flash`
(OpenAI-compatible endpoint) is configured; key via `AGNES_API_KEY` or
`harness-java/config/config.yaml`.

`AGENTS.md`, `README.md` and `docs/` (course notes incl. `ARCHITECTURE.md`) remain as documentation
of the original Python design.

## ai-agent-harness-alibaba

企业级多智能体协作平台（2026-11-30 由 `personal-multi-agent-java` 并入并清理）。基于
**Spring AI Alibaba + ReactAgent**，前后端分离：后端 Spring Boot 3.5.3 + JDK 17 + H2，
前端 Vue3 + Ant Design X。

- 模块：智能体管理 / 工具管理 / 模型管理 / 工作空间（路由·串行·并行·主管四种协同）/ 技能商店 / HITL / 成本追踪 / 链路追踪
- 模型统一口径 `agnes-3.0-flash`（OpenAI 兼容，key 走 `AGNES_API_KEY` 或 `backend/.env`）
- 入口：`backend/`（`mvn spring-boot:run`）、`frontend/`（`npm run dev`）
- 旧版 v1 `backend/` 已删除，仅保留清理后的现役后端；构建产物 / H2 库 / 真实密钥均 gitignored

## ai-study-labs

Top-level dirs are numbered by purpose (slots reserved for 60+/70+):

| Dir | Contents |
|---|---|
| `10_prompts/` | prompt collections (SQL, DeepSeek, template prompts) |
| `20_learn/` | framework learning: pytorch, paddle, paddlex, huggingface, modelscope, langchain, ocr, ffmpeg_opencv, openMNT |

No unified entrypoint — scripts are run individually. `ai-study-labs/README.md` contains a
historical path-mapping table (2026-10 reorg). dify/RAGFlow content was moved out in the same
reorg to the top-level `ai-rag-dify/`; the former `30_slides/` HTML course decks moved to
`ai-study-note/slides/` (2026-11), `quick_guide/` moved to `ai-study-note/quick_guide/`
(2026-11), and the former `40_projects/` was folded into `50_tools/`. **In 2026-11 `50_tools/`
itself moved out to the top-level `ai-tools/`** — see that section below; `ai-study-labs` now
only holds `10_prompts/` and `20_learn/`.

## ai-study-note (static site, no build step)

```bash
cd ai-study-note
./start.bat              # or: npx http-server -p 3001
python -m http.server 3001
# open http://localhost:3001
```

Entry `index.html`; Markdown viewer is `md-viewer.html?file=<relative-path>`; question bank
under `exam/`. `slides/` holds the paginated HTML course decks (`llm_base10/`, `llm_base20/`,
each with `index.html` carousel + `slide/00N.html`). `quick_guide/` holds the per-tech
"快速学习手册" Markdown handbooks (Dify, LangChain, Qwen, vector DBs, Canal, …).

## ai-rag-ollama

Flask-based local Ollama experiments (`01_ollama*.py`, `02_search_engine.py`,
`03_ollama_rag.py` + notebook). Requires a local Ollama install with models pulled
(e.g. `qwen2.5:0.5b`, `nomic-embed-text`). Pipeline deps: flask, flask-cors, requests,
chromadb, langchain — install per-script.

## ai-tools

Standalone tools and small projects: moved here from `ai-study-labs/50_tools/` in 2026-11, plus
several newer self-contained projects. No unified entrypoint — run each script from its own dir.

- Numbered scripts: `01_dydown/` (Douyin), `02_bibidown/` (Bilibili), `03_import_wset/`,
  `04_currency_list/`, and `10_*`-`43_*` (mock data, map plots, folder scans, batch renames, JVM diag)
- Self-contained projects: `doubao/` (Ark image/video, PDF diff), `time_task/`, `opengauss/`,
  `disk_cleaner/`, `doubao_multi_login/`, `meeting_minutes/`, `personal-wechat-jobs/`,
  `opencode-go-proxy/`
- `meeting_minutes/` and `personal-wechat-jobs/` ship their own `requirements.txt` / `setup.py`;
  12 standalone `test_*.py` scripts live in this subtree
- Runtime artifacts are gitignored: downloaded `video/`, `*.db`, recordings `*.wav`,
  `jvm_diag_*/` dumps, `cookie_*.txt`, and `dy-*.yaml` (login cookies — only the
  `dy-config.example.yaml` placeholder is committed)
- Many scripts contain stale absolute paths from older workspaces; fix them before running

## Tutorial-video pipeline (moved out — now a plugin)

The former `ai-tutorial-video/` subproject was packaged as a plugin in 2026-11 and relocated to
`C:\Users\qq940\.agents\plugins\tutorial-video\` (plugin `tutorial-video` / 教程视频工坊, skill
`tool-tutorial-video`). **There is no copy left in this repo** — do not look for it here.

Pipeline unchanged: storyboard JSON → edge-tts narration → Playwright frame capture → ffmpeg MP4.
Inside the skill, `scripts/` holds the code (`build_video.py` orchestrates, `extract_course.py`
drafts a storyboard from course HTML, `merge_series.py` concatenates a series; `encode.py`,
`render.py`, `storyboard.py`, `tts.py`, `paths.py` are libraries imported by bare name),
`templates/scene.html` + `storyboards/*.json` are data. All paths derive from `paths.py`
(`__file__`-relative), so entries run from **any** working directory and write artifacts to
`./tutorial-video-output/` in that cwd.

```bash
PY="C:/Users/qq940/anaconda3/python.exe"   # bare python lacks playwright/edge-tts
SK="C:/Users/qq940/.agents/plugins/tutorial-video/skills/tool-tutorial-video"
"$PY" "$SK/scripts/build_video.py" --storyboard "$SK/storyboards/llm_base10.json" --dry-run
```

If a task involves the tutorial-video pipeline, work in the plugin directory above, not here.

## ai-rag-dify

Tooling and notes for Dify / RAGFlow knowledge bases: `01-minerU-block/` (uploader scripts +
`knowledge.spec`), `02-ocr/`, `03-dify-uploader/` (`api/` notes), and `04-ragflow-uploader/`
(`httpapi.md`). The uploaders are Tkinter GUIs with
hard-coded API base URLs — update host/key before running.

## ai-rag-self-engineering

Self-built RAG engineering ("ownrag") — what a fully self-developed RAG stack looks like without
Dify. Relocated 2026-11-02 from `personal-investment-notes/02-AI智能体/04-自研RAG工程/`.

- Docs: **`公众号系列/`** — 21 篇面向公众号发布的整合稿，是这套工程的对外版本（`README.md` 是导航：
  发布顺序、可合并/可拆条建议、统一口径纪律）。结构：`00` 总览 / `01` 全景流程 / `02-文档解析`(6) /
  `03-文档向量化`(3) / `04-检索`(3) / `05-重排序` / `06-评测集` / `07-生产问题排查`(3) /
  `08-RAG优化方案` / `09-工程落地`。
  2026-11-23 已把旧的 `00-总览与口径.md` … `11-查询路由与多源编排.md`、`文档解析/`、`校验准确/`
  全部并入该目录后**删除**——按旧路径找不到文档，不要重建旧结构。
- `内部资料/` — 面试问答卡片（37 张）、白板讲解脚本。不对外发布，不属于公众号系列。
- Code: `ownrag/` (Python 3.10+ / FastAPI, `pip install -e .` inside it, `python -m pytest` for
  contract tests — no external services needed). `ownrag/scripts/check_parse_accuracy.py` 是解析质量
  校验工具（L0 水位 / L1 文本层对账 / L2 表格对账，退出码可作 CI 闸门）。
- **Cross-repo references** into the notes vault must use `../personal-investment-notes/...`
  (relative to this directory); do not copy those docs back here.

## Repo conventions (important)

- **Large artifacts are gitignored, not committed**: model weights (`*.pth/.pt/.onnx/
  *.safetensors/*.gguf/*.npz`), datasets (`ai-study-labs/20_learn/pytorch/data/`), run data
  (`output/`, `sessions/`, `logs/`, `ai-tools/**/jvm_diag_*/` diagnostic dumps), generated
  `pdf_diff` reports (`合同差异比对报告*.md`, `token消耗统计.json`) and API dumps, build outputs
  (`build/`, `dist/`, `*.exe`), downloaded video, contract PDFs (`pdf_diff/*.pdf`), and tool state
  (`.workbuddy/`, `.codebuddy/`, `.zcode/`). Don't `git add -f` these.
- **Secrets are masked in-repo**: real API keys are replaced with placeholders like
  `sk-REPLACE_WITH_YOUR_KEY` / `dataset-REPLACE_WITH_YOUR_KEY`. `config.yaml`, `.env`,
  `cookies.txt`, and `secrets_backup.txt` are gitignored. Never commit real keys.
- **`ai-tools/` credentials & artifacts**: `dy-*.yaml` (login cookies), `*.db`, `*.wav`
  recordings, `cookie_*.txt` and the proxy model entry file are all gitignored; only
  `dy-config.example.yaml` is kept as a placeholder. The old `ai-study-labs/50_tools/...`
  ignore rules were replaced when that tree moved out.
- **Historical absolute paths**: the OCR examples and the ai-tools data scripts
  (`40_*`, `42_*`, `03_import_wset`, `opengauss`, `time_task/parse_models.py`) now resolve paths
  from `__file__`. Some learning scripts under `ai-study-labs/20_learn/` and a few tools still
  contain stale paths (e.g. `d:\ai_coder\p000_ai_study_py\...`, `D:\workspace\...`); fix to
  relative/current paths before running. See `ai-tools/README.md` for the per-file list.
- **Subdir file layout** in ai-study-labs: source at dir root, notes in `notes/`, packaging
  rebuildable from `.spec` / `pipinstaller.bat`.

## Environment notes

Windows (win32) workspace; `.bat` launchers assume Windows. In this shell use forward-slash
paths (Git Bash). Prefer the dedicated Read/Edit/Write tools over shell `cat`/`sed`/`echo`.
