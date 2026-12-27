<template>
  <div class="console-page">
    <el-alert
      v-if="!instanceId"
      type="warning"
      :closable="false"
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）"
      show-icon
      style="margin-bottom: 12px"
    />

    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="控制台通道：宿主机 script + docker attach 容器主 pty（提示符 fk-asio>）"
      style="margin-bottom: 12px"
    >
      <template #default>
        <div class="channel-hint">
          命令经容器主 pty 送进 freekill-asio 的 readline，等提示符重新出现后自动分离；
          输出已剥离 ANSI 控制序列与 Shell[I] 日志前缀，只保留命令结果。
          <b>quit / crash 等关服命令不在白名单内</b>——停服请用平台实例页的停止/重启按钮。
        </div>
      </template>
    </el-alert>

    <el-card shadow="never" class="console-card">
      <template #header>
        <div class="card-header">
          <span>Web 控制台</span>
          <div class="quick-commands">
            <el-button size="small" @click="testChannel" :loading="testing">通道自检</el-button>
            <el-button v-for="cmd in quickCommands" :key="cmd" size="small" @click="command = cmd">
              {{ cmd }}
            </el-button>
          </div>
        </div>
      </template>

      <el-alert
        v-if="channelStatus"
        :type="channelStatus.ok ? 'success' : 'error'"
        :title="channelStatus.message"
        :closable="true"
        show-icon
        style="margin-bottom: 10px"
        @close="channelStatus = null"
      />

      <div ref="outputRef" class="console-output">
        <div v-for="(entry, i) in history" :key="i" class="console-line">
          <div class="console-head">
            <span class="console-time">{{ formatTs(entry.timestamp) }}</span>
            <span class="console-cmd" :class="{ failed: entry.error }">fk-asio&gt; {{ entry.command }}</span>
          </div>
          <pre class="console-text" :class="{ failed: entry.error }">{{ entry.output || '(无输出)' }}</pre>
        </div>
        <el-empty v-if="history.length === 0" description="暂无命令记录" :image-size="60" />
      </div>

      <div class="console-input">
        <el-input
          v-model="command"
          placeholder="输入控制台命令，如 lsplayer / lsroom / pkgs / stat / help"
          @keyup.enter="send"
          :disabled="!instanceId"
          clearable
        >
          <template #append>
            <el-button type="primary" @click="send" :loading="sending" :disabled="!instanceId">
              执行
            </el-button>
          </template>
        </el-input>
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import { executeConsole, getConsoleHistory, testConsole } from '@/api'
import type { ConsoleEntry, ChannelStatus } from '@/api'
import { useInstanceId, usePolling, formatTime } from '@/composables/useInstance'

const instanceId = useInstanceId()
const history = ref<ConsoleEntry[]>([])
const command = ref('')
const sending = ref(false)
const testing = ref(false)
const channelStatus = ref<ChannelStatus | null>(null)
const outputRef = ref<HTMLElement | null>(null)

const quickCommands = ['lsplayer', 'lsroom', 'pkgs', 'stat', 'help', 'checklobby']

function formatTs(ts: number): string {
  return formatTime(ts).split(' ').pop() ?? ''
}

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  try {
    history.value = await getConsoleHistory(instanceId.value, 50)
    await nextTick()
    outputRef.value?.scrollTo({ top: 0 })
  } catch {
    /* 轮询失败静默 */
  }
}

async function send(): Promise<void> {
  if (!instanceId.value || !command.value.trim()) return
  // 前端先拦一次换行（后端仍会校验，这里只是让提示更快）
  if (/[\r\n]/.test(command.value)) {
    ElMessage.warning('一次只能执行一条命令（不能包含换行）')
    return
  }
  sending.value = true
  try {
    await executeConsole(instanceId.value, command.value.trim())
    command.value = ''
    await refresh()
  } catch (e: any) {
    ElMessage.error(`执行失败: ${e.message}`)
    await refresh()
  } finally {
    sending.value = false
  }
}

async function testChannel(): Promise<void> {
  if (!instanceId.value) return
  testing.value = true
  try {
    channelStatus.value = await testConsole(instanceId.value)
  } catch (e: any) {
    channelStatus.value = { ok: false, message: e.message, sample: '' }
  } finally {
    testing.value = false
  }
}

usePolling(refresh, 4000)
</script>

<style scoped>
.console-page { padding: 4px; display: flex; flex-direction: column; }
.channel-hint { font-size: 12px; line-height: 1.6; }
.console-card { flex: 1; display: flex; flex-direction: column; }
.card-header { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; }
.quick-commands { display: flex; gap: 6px; flex-wrap: wrap; }
.console-output {
  min-height: 320px;
  max-height: 55vh;
  overflow-y: auto;
  background: var(--platform-surface-0, #0b1722);
  border: 1px solid var(--platform-line, #263847);
  border-radius: 6px;
  padding: 10px;
  font-family: var(--el-font-family-mono, Consolas, Monaco, monospace);
}
.console-line { margin-bottom: 10px; }
.console-head { display: flex; gap: 8px; align-items: baseline; }
.console-time { color: var(--el-text-color-secondary); font-size: 12px; }
.console-cmd { color: var(--el-color-primary); font-weight: 600; font-size: 12px; }
.console-cmd.failed { color: var(--el-color-danger); }
.console-text {
  margin: 4px 0 0 0;
  white-space: pre-wrap;
  word-break: break-all;
  color: var(--el-text-color-regular);
  font-size: 12px;
  line-height: 1.6;
}
.console-text.failed { color: var(--el-color-danger); }
.console-input { margin-top: 10px; }
</style>
