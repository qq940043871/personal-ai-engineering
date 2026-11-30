/**
 * SSE 流式对话：POST /api/chat/stream。
 * 浏览器原生 EventSource 只支持 GET，这里用 fetch + ReadableStream 手解 SSE。
 *
 * 后端事件（name → data 字段）：
 *   turn_start    { turn, max_turns }
 *   token_delta   { delta }                      token 级流式文本
 *   tool_call     { tool_name, arguments }
 *   tool_result   { tool_name, result }
 *   token_update  { prompt_tokens, completion_tokens, cost, total_tokens }
 *   compaction    { usage_ratio }                上下文自动压缩
 *   checkpoint    { turn, messages }             循环内检查点落盘
 *   done          { status, content, stats }
 */
export interface ChatRequest {
  message: string
  session_id?: string
}

export type SseHandler = (event: string, data: Record<string, unknown>) => void

export async function streamChat(
  body: ChatRequest,
  onEvent: SseHandler,
  signal?: AbortSignal
): Promise<void> {
  const res = await fetch('/api/chat/stream', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
    signal
  })
  if (!res.ok || !res.body) {
    throw new Error(`HTTP ${res.status} ${res.statusText}`)
  }

  const reader = res.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''

  for (;;) {
    const { value, done } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })

    // SSE 帧以空行分隔
    const frames = buffer.split('\n\n')
    buffer = frames.pop() ?? ''
    for (const frame of frames) {
      let name = 'message'
      let data = ''
      for (const line of frame.split('\n')) {
        if (line.startsWith('event:')) name = line.slice(6).trim()
        else if (line.startsWith('data:')) data += line.slice(5).trim()
      }
      if (!data) continue
      try {
        onEvent(name, JSON.parse(data))
      } catch {
        // 坏帧忽略，不中断流
      }
    }
  }
}
