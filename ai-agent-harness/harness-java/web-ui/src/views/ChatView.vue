<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Promotion, Delete, RefreshRight, ChatLineRound } from '@element-plus/icons-vue'
import { useChatStore } from '@/stores/chat'

const store = useChatStore()
const input = ref('')
const scrollRef = ref<HTMLElement | null>(null)

const sending = computed(() => store.streaming)
const stats = computed(() => store.doneInfo?.stats ?? null)
const liveStats = computed(() =>
  store.streaming
    ? { turns: '…', tool_calls: '…', total_tokens: store.liveTokens, elapsed_seconds: '…', error_count: 0 }
    : null
)

function scrollToBottom() {
  nextTick(() => {
    const el = scrollRef.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

watch(
  () => store.messages.length,
  () => scrollToBottom()
)
watch(
  () => store.currentAssistant?.content.length,
  () => scrollToBottom()
)

async function send() {
  const text = input.value.trim()
  if (!text || store.streaming) return
  input.value = ''
  await store.sendMessage(text)
}

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    void send()
  }
}

function onSessionChange(id: string) {
  store.sessionId = id
  ElMessage.success(id ? '已切换到会话 ' + id : '新会话（不持久化）')
}

onMounted(() => {
  void store.loadSessions()
})
</script>

<template>
  <el-container class="chat-shell">
    <el-header class="chat-toolbar" height="auto">
      <span class="label">会话</span>
      <el-select
        :model-value="store.sessionId"
        placeholder="新会话（不持久化）"
        style="width: 320px"
        @change="onSessionChange"
      >
        <el-option label="（新会话，不持久化）" value="" />
        <el-option
          v-for="s in store.sessions"
          :key="s.session_id"
          :label="`${s.session_id} · ${s.task_description || '无描述'}`"
          :value="s.session_id"
        />
      </el-select>
      <el-button
        :icon="Delete"
        :disabled="sending || store.messages.length === 0"
        @click="store.clearLocal()"
      >
        清空
      </el-button>
    </el-header>

    <div ref="scrollRef" class="msg-list">
      <el-empty v-if="store.messages.length === 0" description="输入任务开始与 Agent 对话" />

      <template v-for="(msg, i) in store.messages" :key="i">
        <!-- 系统提示（轮次/压缩/检查点） -->
        <div v-if="msg.role === 'system'" class="sys-notice">{{ msg.content }}</div>

        <!-- 用户消息 -->
        <div v-else-if="msg.role === 'user'" class="bubble user-bubble">
          <div class="bubble-role">我</div>
          <div class="bubble-body">{{ msg.content }}</div>
        </div>

        <!-- Assistant 消息（含工具调用块） -->
        <div v-else class="bubble assistant-bubble">
          <div class="bubble-role">
            <el-icon><ChatLineRound /></el-icon> Agent
            <span v-if="sending && msg === store.currentAssistant" class="typing">…</span>
          </div>
          <div v-if="msg.toolCalls.length" class="tool-blocks">
            <div v-for="(tc, j) in msg.toolCalls" :key="j" class="tool-block">
              <div class="tool-head" @click="tc.expanded = !tc.expanded">
                <el-icon><Promotion /></el-icon>
                <span class="tool-name">{{ tc.name }}</span>
                <el-icon class="tool-arrow" :class="{ open: tc.expanded }">
                  <RefreshRight />
                </el-icon>
              </div>
              <div v-show="tc.expanded" class="tool-body">
                <div class="tool-args">
                  <span class="k">参数</span>
                  <pre>{{ tc.args }}</pre>
                </div>
                <div v-if="tc.result !== undefined" class="tool-result">
                  <span class="k">结果</span>
                  <pre>{{ tc.result }}</pre>
                </div>
                <div v-else class="tool-result pending">执行中…</div>
              </div>
            </div>
          </div>
          <div v-if="msg.content" class="bubble-body markdown">{{ msg.content }}</div>
        </div>
      </template>
    </div>

    <el-footer class="chat-footer" height="auto">
      <div v-if="liveStats" class="stats-strip live">
        流式中 · tokens {{ liveStats.total_tokens }}
      </div>
      <div v-else-if="stats" class="stats-strip">
        轮次 {{ stats.turns }} · 工具 {{ stats.tool_calls }} 次 · tokens
        {{ stats.total_tokens }} · {{ stats.elapsed_seconds }}s · 错误 {{ stats.error_count }}
        <el-tag v-if="store.doneInfo" size="small" type="success" effect="plain">
          {{ store.doneInfo.status }}
        </el-tag>
      </div>
      <el-input
        v-model="input"
        type="textarea"
        :rows="2"
        resize="none"
        placeholder="输入任务，Enter 发送，Shift+Enter 换行"
        :disabled="sending"
        @keydown="onKeydown"
      />
      <el-button
        type="primary"
        :icon="Promotion"
        :disabled="sending || !input.trim()"
        @click="send"
      >
        {{ sending ? '执行中…' : '发送' }}
      </el-button>
    </el-footer>
  </el-container>
</template>

<style scoped>
.chat-shell {
  height: calc(100vh - 40px);
}
.chat-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 0;
  background: #fff;
  border: 1px solid #e4e7ed;
  border-radius: 8px;
}
.label {
  color: #5e6d82;
  font-size: 13px;
}
.msg-list {
  flex: 1;
  overflow-y: auto;
  padding: 16px;
  background: #fff;
  border: 1px solid #e4e7ed;
  border-radius: 8px;
  margin: 12px 0;
}
.sys-notice {
  align-self: center;
  max-width: 70%;
  padding: 4px 12px;
  border-radius: 999px;
  background: #f4f4f5;
  color: #909399;
  font-size: 12px;
  text-align: center;
}
.bubble {
  max-width: 78%;
  margin-bottom: 14px;
  border-radius: 10px;
  padding: 10px 14px;
  line-height: 1.6;
  font-size: 14px;
  word-break: break-word;
}
.user-bubble {
  margin-left: auto;
  background: #ecf5ff;
  border: 1px solid #d9ecff;
}
.assistant-bubble {
  margin-right: auto;
  background: #f3f4f6;
  border: 1px solid #e4e7ed;
}
.bubble-role {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
  color: #5e6d82;
  font-size: 12px;
  font-weight: 600;
}
.typing {
  animation: blink 1s step-end infinite;
}
@keyframes blink {
  50% {
    opacity: 0;
  }
}
.tool-blocks {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 8px;
}
.tool-block {
  border: 1px solid #dcdfe6;
  border-radius: 8px;
  overflow: hidden;
  font-size: 13px;
}
.tool-head {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 10px;
  background: #fafafa;
  cursor: pointer;
  user-select: none;
}
.tool-name {
  font-weight: 600;
  color: #409eff;
}
.tool-arrow {
  margin-left: auto;
  transition: transform 0.2s;
}
.tool-arrow.open {
  transform: rotate(180deg);
}
.tool-body {
  padding: 8px 10px;
}
.tool-args pre,
.tool-result pre {
  max-height: 260px;
  overflow: auto;
  margin: 4px 0 0;
  padding: 8px;
  background: #f5f7fa;
  border-radius: 6px;
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
}
.k {
  color: #909399;
  font-size: 12px;
}
.tool-result.pending {
  color: #e6a23c;
  font-size: 12px;
}
.bubble-body.markdown {
  white-space: pre-wrap;
}
.chat-footer {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px;
  background: #fff;
  border: 1px solid #e4e7ed;
  border-radius: 8px;
}
.stats-strip {
  color: #5e6d82;
  font-size: 12px;
  display: flex;
  align-items: center;
  gap: 8px;
}
.stats-strip.live {
  color: #409eff;
}
</style>
