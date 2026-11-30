<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { View } from '@element-plus/icons-vue'
import { http } from '@/api/http'
import type { SessionInfo } from '@/stores/chat'

interface SessionMessages {
  session_id: string
  meta: Record<string, unknown>
  messages: Array<Record<string, unknown>>
}

const sessions = ref<SessionInfo[]>([])
const loading = ref(false)
const drawerVisible = ref(false)
const drawerSession = ref<SessionInfo | null>(null)
const messages = ref<SessionMessages['messages']>([])
const msgLoading = ref(false)

async function load() {
  loading.value = true
  try {
    const res = await http.get<{ sessions: SessionInfo[] }>('/sessions')
    sessions.value = res.data.sessions ?? []
  } catch (e) {
    ElMessage.error('加载会话失败：' + (e instanceof Error ? e.message : String(e)))
  } finally {
    loading.value = false
  }
}

async function openMessages(session: SessionInfo) {
  drawerSession.value = session
  drawerVisible.value = true
  msgLoading.value = true
  messages.value = []
  try {
    const res = await http.get<SessionMessages>(`/sessions/${session.session_id}/messages`)
    messages.value = res.data.messages ?? []
  } catch {
    messages.value = []
  } finally {
    msgLoading.value = false
  }
}

function fmtTime(ts: number): string {
  if (!ts) return '-'
  return new Date(ts * 1000).toLocaleString()
}

function fmtContent(m: Record<string, unknown>): string {
  const c = m.content
  if (typeof c === 'string') return c
  try {
    return JSON.stringify(c)
  } catch {
    return String(c)
  }
}

onMounted(load)
</script>

<template>
  <el-card shadow="never">
    <template #header>
      <div class="card-head">
        <span>会话列表（{{ sessions.length }}）</span>
        <el-button size="small" @click="load">刷新</el-button>
      </div>
    </template>

    <el-table v-loading="loading" :data="sessions" stripe @row-click="openMessages">
      <el-table-column label="会话 ID" width="230">
        <template #default="{ row }">
          <el-link type="primary" :underline="false" @click="openMessages(row)">
            {{ row.session_id }}
          </el-link>
        </template>
      </el-table-column>
      <el-table-column label="任务" min-width="200">
        <template #default="{ row }">
          {{ row.task_description || '（无描述）' }}
        </template>
      </el-table-column>
      <el-table-column prop="turns" label="轮次" width="80" />
      <el-table-column prop="total_tokens" label="tokens" width="100" />
      <el-table-column label="创建时间" width="180">
        <template #default="{ row }">{{ fmtTime(row.created_at) }}</template>
      </el-table-column>
      <el-table-column prop="status" label="状态" width="90" />
      <el-table-column label="" width="70" fixed="right">
        <template #default="{ row }">
          <el-button :icon="View" size="small" link @click.stop="openMessages(row)">查看</el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-card>

  <el-drawer
    v-model="drawerVisible"
    :title="`会话消息${drawerSession ? ' · ' + drawerSession.session_id : ''}`"
    size="520px"
  >
    <el-timeline v-loading="msgLoading">
      <el-timeline-item
        v-for="(m, i) in messages"
        :key="i"
        :timestamp="fmtTime(Number(m.created_at ?? 0))"
        :type="m.role === 'user' ? 'primary' : m.role === 'assistant' ? 'success' : 'info'"
      >
        <el-tag size="small" effect="plain">{{ m.role }}</el-tag>
        <pre class="msg-content">{{ fmtContent(m) }}</pre>
      </el-timeline-item>
      <el-empty v-if="!msgLoading && messages.length === 0" description="无消息" />
    </el-timeline>
  </el-drawer>
</template>

<style scoped>
.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.msg-content {
  max-height: 240px;
  overflow: auto;
  margin: 6px 0 0;
  white-space: pre-wrap;
  word-break: break-all;
  font-size: 12px;
}
</style>
