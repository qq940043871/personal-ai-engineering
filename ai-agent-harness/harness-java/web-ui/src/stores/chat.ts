import { defineStore } from 'pinia'
import { ElMessage } from 'element-plus'
import { http } from '@/api/http'
import { streamChat, type ChatRequest } from '@/api/events'

export interface ToolCallItem {
  name: string
  args: string
  result?: string
  /** UI 折叠态（工具块展开/收起） */
  expanded?: boolean
}

export interface ChatMessage {
  role: 'user' | 'assistant' | 'system'
  content: string
  toolCalls: ToolCallItem[]
  ts: number
}

export interface SessionInfo {
  session_id: string
  task_description: string
  turns: number
  total_tokens: number
  created_at: number
  status: string
}

interface DoneInfo {
  status: string
  stats: Record<string, number>
}

function systemNotice(text: string): ChatMessage {
  return { role: 'system', content: text, toolCalls: [], ts: Date.now() }
}

export const useChatStore = defineStore('chat', {
  state: () => ({
    messages: [] as ChatMessage[],
    streaming: false,
    /** 当前正在接收 delta 的 assistant 消息引用 */
    currentAssistant: null as ChatMessage | null,
    /** done 事件携带的最终统计 */
    doneInfo: null as DoneInfo | null,
    /** token_update 事件的实时累计（流式期间显示） */
    liveTokens: 0,
    sessions: [] as SessionInfo[],
    /** 空字符串 = 新会话（不持久化）；其余为已有 session_id */
    sessionId: ''
  }),

  actions: {
    async loadSessions() {
      try {
        const res = await http.get<{ sessions: SessionInfo[] }>('/sessions')
        this.sessions = res.data.sessions ?? []
      } catch {
        // 会话列表仅用于选择，失败不打断对话
      }
    },

    /** 发送一条消息并流式接收（token_delta / tool_call / tool_result / done）。 */
    async sendMessage(text: string) {
      const body: ChatRequest = { message: text, session_id: this.sessionId }
      this.messages.push({ role: 'user', content: text, toolCalls: [], ts: Date.now() })
      const assistant: ChatMessage = { role: 'assistant', content: '', toolCalls: [], ts: Date.now() }
      this.messages.push(assistant)
      this.currentAssistant = assistant
      this.streaming = true
      this.doneInfo = null
      this.liveTokens = 0

      try {
        await streamChat(body, (event, data) => this.handleEvent(event, data))
        if (this.sessionId) void this.loadSessions()
      } catch (e) {
        assistant.content += `\n\n[请求失败] ${e instanceof Error ? e.message : String(e)}`
        ElMessage.error('对话流中断：' + (e instanceof Error ? e.message : String(e)))
      } finally {
        this.streaming = false
        this.currentAssistant = null
      }
    },

    handleEvent(event: string, data: Record<string, unknown>) {
      switch (event) {
        case 'token_delta':
          if (this.currentAssistant && typeof data.delta === 'string') {
            this.currentAssistant.content += data.delta
          }
          break
        case 'tool_call':
          if (this.currentAssistant) {
            this.currentAssistant.toolCalls.push({
              name: String(data.tool_name ?? '?'),
              args: String(data.arguments ?? '{}')
            })
          }
          break
        case 'tool_result': {
          const msg = this.currentAssistant
          if (!msg) break
          const pending = msg.toolCalls.find((t) => t.result === undefined)
          if (pending) {
            pending.result = typeof data.result === 'string' ? data.result : JSON.stringify(data.result)
          }
          break
        }
        case 'token_update':
          this.liveTokens = Number(data.total_tokens ?? 0)
          break
        case 'turn_start':
          this.messages.push(
            systemNotice(`—— 第 ${data.turn} 轮 / 上限 ${data.max_turns} ——`)
          )
          break
        case 'compaction':
          this.messages.push(systemNotice(`上下文自动压缩（用量比 ${data.usage_ratio}）`))
          break
        case 'checkpoint':
          this.messages.push(
            systemNotice(`检查点已保存（第 ${data.turn} 轮，${data.messages} 条消息）`)
          )
          break
        case 'done': {
          const stats = (data.stats ?? {}) as Record<string, number>
          this.doneInfo = { status: String(data.status ?? ''), stats }
          this.liveTokens = Number(stats.total_tokens ?? this.liveTokens)
          break
        }
      }
    },

    /** 清空对话区（服务端历史保留，仅清 UI）。 */
    clearLocal() {
      this.messages = []
      this.doneInfo = null
      this.liveTokens = 0
    }
  }
})
