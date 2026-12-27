<template>
  <div class="logs-page">
    <el-alert
      v-if="!instanceId"
      type="warning"
      :closable="false"
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）"
      show-icon
      style="margin-bottom: 12px"
    />

    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>日志</span>
          <div class="controls">
            <el-input-number v-model="lines" :min="50" :max="5000" :step="100" size="small" />
            <el-input
              v-model="keyword"
              placeholder="关键字过滤"
              size="small"
              clearable
              style="width: 180px"
              @keyup.enter="reload"
            />
            <el-button size="small" type="primary" :loading="loading" @click="reload">刷新</el-button>
            <el-switch v-model="autoRefresh" active-text="自动刷新" size="small" />
          </div>
        </div>
      </template>

      <el-tabs v-model="tab" @tab-change="onTabChange">
        <el-tab-pane label="应用日志 freekill.log" name="app">
          <el-alert
            v-if="appLog && !appLog.available"
            type="warning"
            :title="appLog.error"
            :closable="false"
            show-icon
            style="margin-bottom: 10px"
          >
            <template #default>
              <div class="hint">{{ appLog.hint }}</div>
            </template>
          </el-alert>
          <div class="meta-row">
            <span class="hint">
              {{ appLog?.source }} · {{ appLog?.content?.length ?? 0 }} 行
              <template v-if="appLog?.fileSize"> · {{ formatSize(appLog.fileSize) }}</template>
            </span>
            <span class="hint">{{ appLog?.rollover }}</span>
          </div>
          <pre class="log-output">{{ (appLog?.content ?? []).join('\n') || '(无内容)' }}</pre>
        </el-tab-pane>

        <el-tab-pane label="容器日志（崩溃栈）" name="container">
          <el-alert
            type="info"
            :closable="false"
            show-icon
            title="C++ 段错误等崩溃栈只出现在容器 stdout/stderr，不会写进 freekill.log"
            style="margin-bottom: 10px"
          />
          <pre class="log-output">{{ (containerLog?.content ?? []).join('\n') || '(无内容)' }}</pre>
        </el-tab-pane>

        <el-tab-pane label="关键事件" name="events">
          <el-alert type="info" :closable="false" show-icon style="margin-bottom: 10px">
            <template #default>
              从应用日志提取登录 / 登出 / 重连 / 断线 / 临时封禁 / 启动 / 版本不匹配。
              <b>房间创建与玩家进出房间不写日志</b>，房间信息请到「房间」页查看。
            </template>
          </el-alert>
          <el-table :data="events" size="small" max-height="480">
            <el-table-column label="类型" width="140">
              <template #default="{ row }">
                <el-tag :type="eventTagType(row.type)" size="small">{{ eventLabel(row.type) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="line" label="原始日志行" min-width="400" show-overflow-tooltip />
          </el-table>
          <el-empty v-if="events.length === 0" description="未识别到事件" :image-size="60" />
        </el-tab-pane>

        <el-tab-pane label="日志文件" name="files">
          <el-table :data="files" size="small">
            <el-table-column prop="name" label="文件名" min-width="180" />
            <el-table-column label="大小" width="140">
              <template #default="{ row }">{{ formatSize(row.size) }}</template>
            </el-table-column>
            <el-table-column label="最后修改" min-width="180">
              <template #default="{ row }">{{ formatTime(row.lastModified) }}</template>
            </el-table-column>
          </el-table>
          <el-empty v-if="files.length === 0" description="未发现日志文件" :image-size="60" />
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, watch, onUnmounted } from 'vue'
import { ElMessage } from 'element-plus'
import { getLogs, getContainerLogs, getLogEvents, getLogFiles } from '@/api'
import type { LogResult, LogEvent } from '@/api'
import { useInstanceId, formatTime } from '@/composables/useInstance'

const instanceId = useInstanceId()
const tab = ref('app')
const lines = ref(300)
const keyword = ref('')
const loading = ref(false)
const autoRefresh = ref(false)
const appLog = ref<LogResult | null>(null)
const containerLog = ref<LogResult | null>(null)
const events = ref<LogEvent[]>([])
const files = ref<Array<{ name: string; size: number | null; lastModified: number | null }>>([])

let timer: ReturnType<typeof setInterval> | null = null

function formatSize(size?: number | null): string {
  if (size === null || size === undefined) return '-'
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / 1024 / 1024).toFixed(2)} MB`
}

function eventLabel(type: string): string {
  const map: Record<string, string> = {
    login: '登录',
    logout: '登出',
    reconnect: '重连',
    disconnect: '断线',
    tempban: '临时封禁',
    bannedUuid: '拒绝封禁设备',
    started: '启动就绪',
    versionMismatch: '版本不匹配'
  }
  return map[type] ?? type
}

function eventTagType(type: string): 'success' | 'info' | 'warning' | 'danger' {
  if (type === 'login' || type === 'started' || type === 'reconnect') return 'success'
  if (type === 'logout' || type === 'disconnect') return 'info'
  if (type === 'tempban' || type === 'versionMismatch') return 'warning'
  return 'danger'
}

async function reload(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    if (tab.value === 'app') {
      appLog.value = await getLogs(instanceId.value, lines.value, keyword.value || undefined)
    } else if (tab.value === 'container') {
      containerLog.value = await getContainerLogs(instanceId.value, lines.value)
    } else if (tab.value === 'events') {
      events.value = await getLogEvents(instanceId.value, Math.max(lines.value, 1000))
    } else {
      files.value = await getLogFiles(instanceId.value)
    }
  } catch (e: any) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function onTabChange(): void {
  void reload()
}

function syncTimer(): void {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
  if (autoRefresh.value) {
    timer = setInterval(() => void reload(), 5000)
  }
}

watch(autoRefresh, syncTimer)
watch(instanceId, () => {
  void reload()
})
watch([lines, keyword], () => {
  if (tab.value === 'app') void reload()
})
onUnmounted(() => {
  if (timer) clearInterval(timer)
})
void reload()
</script>

<style scoped>
.logs-page { padding: 4px; }
.card-header { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
.controls { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
.hint { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.6; }
.meta-row { display: flex; justify-content: space-between; margin-bottom: 8px; }
.log-output {
  margin: 0;
  padding: 10px;
  max-height: 60vh;
  overflow: auto;
  font-size: 12px;
  line-height: 1.6;
  font-family: var(--el-font-family-mono, monospace);
  background: var(--platform-surface-0, #0b1722);
  border: 1px solid var(--platform-line, #263847);
  border-radius: 4px;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
