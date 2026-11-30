# 视频号半自动上传

把「传视频、填标题话题、等转码」这些重复劳动交给脚本，**「发表」那一下永远由你自己在浏览器里点**。

之所以不全自动：视频号没有开放发布 API，任何自动点「发表」的方案本质都是模拟真人操作，属于平台灰色地带。脚本把高风险动作留在人手里，既省事，又不把账号交给一段可能被风控盯上的代码。

## 环境

本机用这个解释器（已装 playwright + chromium）：

```bash
PY="C:/Users/qq940/anaconda3/python.exe"
TOOL="D:/ai_person/personal-ai-engineering/ai-tools/weixin-channels-upload/channels_upload.py"
```

## 第一步：扫码登录（只做一次）

```bash
"$PY" "$TOOL" login
```

会弹出一个真实浏览器窗口打开视频号助手。用微信扫码登录，登录后回到终端按回车，登录态保存到同目录的 `channels_state.json`。

登录态失效时（通常几周到几个月不等，微信说不准）重新跑一次即可。

## 第二步：上传并填写

以刚做好的 RAG 视频为例：

```bash
"$PY" "$TOOL" prepare \
  --video "D:/ai_person/personal-ai-engineering/ai-rag-self-engineering/video-output/rag_fullchain_vertical.mp4" \
  --title "RAG 全链路九个环节（AI 生成讲解）" \
  --tags "RAG,大模型,架构,AI" \
  --cover "D:/ai_person/personal-ai-engineering/ai-rag-self-engineering/video-output/rag_fullchain_cover.png"
```

脚本会：

1. 用保存的登录态打开视频号发表页（**必须用系统 Chrome**，Playwright 精简版 Chromium 无 H.264 解码器，会报"不支持此视频格式"）
2. 上传视频（普通定位 → shadow DOM 标记 → CDP 穿透，三级兜底）
3. 填标题和 `#话题`
4. 等上传转码完成（默认最多等 4 分钟，可用 `--wait 600` 加长）
5. 若指定 `--cover`，上传封面图（视频号封面控件在上传视频后才出现）
6. 截图存到 `pre_publish.png`，然后**停下来等你**

> **视频编码要求**：必须用恒定帧率（CFR）。VFR 视频（如逐帧截屏直接编码，`avg_frame_rate` 是非整数分数）会导致视频号进度条错乱。修复方法：
> `ffmpeg -i in.mp4 -vf "fps=24" -c:v libx264 -preset veryfast -crf 18 -pix_fmt yuv420p -c:a copy -movflags +faststart out.mp4`

你在浏览器里检查封面、话题、原创声明，确认无误后**自己点「发表」**。回到终端按回车关闭浏览器。

## 注意事项

- **AI 生成标识**：这条视频是 AI 旁白 + 程序生成画面，按《人工智能生成合成内容标识办法》和视频号规范 6.4 条，发布时需要显著标识 AI 生成。
- **不要批量高频发**：个人号尤其别用脚本批量发同质化内容，容易触发限流。
- **页面改版**：视频号前端选择器说变就变。如果上传失败，脚本会打印三级定位的失败原因，用有头浏览器人工看一眼页面，更新 `channels_upload.py` 里的选择器即可。
- **登录态安全**：`channels_state.json` 等同于你的登录凭证，**不要提交到 git**（本目录已加 `.gitignore`），也别发给任何人。

## 文件

| 文件 | 作用 |
|---|---|
| `channels_upload.py` | 主脚本，两个子命令：`login` / `prepare` |
| `channels_state.json` | 登录态（首次登录后生成，勿外传） |
| `pre_publish.png` | 每次发布前的页面截图，方便留档核对 |
