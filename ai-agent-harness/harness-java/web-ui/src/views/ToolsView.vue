<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { VideoPlay } from '@element-plus/icons-vue'
import { http } from '@/api/http'

interface ToolDef {
  name: string
  description: string
  parameters: {
    type: string
    properties: Record<string, { type: string; description?: string }>
    required?: string[]
  }
}

interface ToolList {
  tools: ToolDef[]
  names: string[]
  categories: Record<string, string[]>
}

const tools = ref<ToolDef[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const currentTool = ref<ToolDef | null>(null)
const argsText = ref('{}')
const invokeResult = ref<null | { success: boolean; result?: string; error?: string }>(null)
const invoking = ref(false)

/** 从 schema 生成示例参数（string → "value"，integer → 0）。 */
function sampleArgs(tool: ToolDef): string {
  const props = tool.parameters?.properties ?? {}
  const sample: Record<string, unknown> = {}
  for (const [key, prop] of Object.entries(props)) {
    sample[key] = prop.type === 'integer' ? 0 : 'value'
  }
  return JSON.stringify(sample, null, 2)
}

async function load() {
  loading.value = true
  try {
    const res = await http.get<ToolList>('/tools')
    tools.value = res.data.tools ?? []
  } catch (e) {
    ElMessage.error('加载工具失败：' + (e instanceof Error ? e.message : String(e)))
  } finally {
    loading.value = false
  }
}

function openDebug(tool: ToolDef) {
  currentTool.value = tool
  argsText.value = sampleArgs(tool)
  invokeResult.value = null
  dialogVisible.value = true
}

async function invoke() {
  if (!currentTool.value) return
  invoking.value = true
  invokeResult.value = null
  try {
    let args: Record<string, unknown> = {}
    try {
      args = JSON.parse(argsText.value || '{}')
    } catch {
      invokeResult.value = { success: false, error: '参数不是合法 JSON' }
      return
    }
    const res = await http.post(`/tools/${currentTool.value.name}`, args)
    invokeResult.value = res.data as { success: boolean; result?: string; error?: string }
  } catch (e) {
    invokeResult.value = { success: false, error: e instanceof Error ? e.message : String(e) }
  } finally {
    invoking.value = false
  }
}

function truncate(s: string, n: number) {
  return s.length > n ? s.slice(0, n) + '…' : s
}

onMounted(load)
</script>

<template>
  <el-card shadow="never">
    <template #header>
      <div class="card-head">
        <span>已注册工具（{{ tools.length }}）</span>
        <el-button :icon="VideoPlay" size="small" @click="load">刷新</el-button>
      </div>
    </template>

    <el-table v-loading="loading" :data="tools" stripe>
      <el-table-column prop="name" label="名称" width="160" />
      <el-table-column label="说明">
        <template #default="{ row }">
          {{ truncate(row.description, 80) }}
        </template>
      </el-table-column>
      <el-table-column label="必填参数" width="180">
        <template #default="{ row }">
          <el-tag v-for="r in row.parameters?.required ?? []" :key="r" size="small" effect="plain">
            {{ r }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="100" fixed="right">
        <template #default="{ row }">
          <el-button size="small" type="primary" link @click="openDebug(row)">调试调用</el-button>
        </template>
      </el-table-column>
    </el-table>
  </el-card>

  <el-dialog
    v-model="dialogVisible"
    :title="`调试调用：${currentTool?.name ?? ''}`"
    width="640px"
  >
    <el-form label-position="top">
      <el-form-item label="参数（JSON）">
        <el-input v-model="argsText" type="textarea" :rows="8" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">关闭</el-button>
      <el-button type="primary" :loading="invoking" @click="invoke">执行</el-button>
    </template>
    <el-alert
      v-if="invokeResult"
      :title="invokeResult.success ? '执行成功' : '执行失败'"
      :type="invokeResult.success ? 'success' : 'error'"
      :description="invokeResult.success ? invokeResult.result : invokeResult.error"
      :closable="false"
      show-icon
    />
  </el-dialog>
</template>

<style scoped>
.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
</style>
