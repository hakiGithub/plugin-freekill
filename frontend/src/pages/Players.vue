<template>
  <div class="players-page">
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
          <div>
            <span>在线玩家</span>
            <el-tag v-if="overview && !overview.unknown" type="success" size="small" style="margin-left: 8px">
              {{ overview.onlineCount }} 人
            </el-tag>
            <el-tag v-else-if="overview?.unknown" type="warning" size="small" style="margin-left: 8px">
              未知
            </el-tag>
          </div>
          <el-button size="small" @click="refresh" :loading="loading">刷新</el-button>
        </div>
      </template>

      <el-alert
        v-if="overview?.unknown"
        type="warning"
        :title="overview.warning || '无法解析 lsplayer 输出'"
        :closable="false"
        show-icon
        style="margin-bottom: 10px"
      >
        <template #default>
          <div class="hint">
            「未知」不等于「0 人在线」：服务端版本可能已修改输出格式。
            插件同时支持老版 <code>1 , "名"</code> 与新版 <code>名 {{ '{' }}id:, connId:, state:{{ '}' }}</code> 两种格式。
          </div>
        </template>
      </el-alert>

      <el-table :data="overview?.online ?? []" size="small" v-loading="loading">
        <el-table-column prop="name" label="玩家名" min-width="160" />
        <el-table-column prop="id" label="玩家 ID" width="100" />
        <el-table-column prop="connId" label="连接 ID" width="100" />
        <el-table-column prop="state" label="状态" width="100" />
        <el-table-column label="输出格式" width="110">
          <template #default="{ row }">
            <el-tag :type="row.format === 'NEW' ? 'success' : 'info'" size="small">
              {{ row.format === 'NEW' ? '新版' : '老版' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="330" fixed="right">
          <template #default="{ row }">
            <el-button link type="warning" size="small" @click="kick(row.name)">踢出</el-button>
            <el-button link type="danger" size="small" @click="ban(row.name)">封禁</el-button>
            <el-button link type="warning" size="small" @click="openTempBan(row.name)">临时封禁</el-button>
            <el-button link size="small" @click="banIp(row.name)">封 IP</el-button>
            <el-button link size="small" @click="resetPassword(row.name)">重置密码</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty
        v-if="!loading && !overview?.unknown && (overview?.online?.length ?? 0) === 0"
        description="当前没有玩家在线"
        :image-size="60"
      />
    </el-card>

    <el-card shadow="never" style="margin-top: 12px">
      <template #header>
        <div class="card-header">
          <span>全服广播</span>
          <span class="hint">换行会被自动剔除（防命令注入），单条上限 200 字</span>
        </div>
      </template>
      <el-input
        v-model="broadcastText"
        type="textarea"
        :rows="2"
        maxlength="200"
        show-word-limit
        placeholder="输入要广播给所有玩家的内容"
      />
      <div style="margin-top: 10px">
        <el-button type="primary" size="small" :loading="broadcasting" @click="sendBroadcast">
          发送广播
        </el-button>
      </div>
    </el-card>

    <el-card shadow="never" style="margin-top: 12px">
      <template #header>
        <div class="card-header">
          <span>玩家档案（本插件观测记录）</span>
          <el-button size="small" @click="loadProfiles" :loading="profileLoading">加载</el-button>
        </div>
      </template>
      <el-table :data="profiles" size="small" max-height="260">
        <el-table-column prop="name" label="资源名" min-width="180" />
        <el-table-column label="玩家名" min-width="140">
          <template #default="{ row }">{{ row.spec?.playerName ?? '-' }}</template>
        </el-table-column>
        <el-table-column label="首次观测" width="180">
          <template #default="{ row }">{{ formatTime(row.spec?.firstSeenAt) }}</template>
        </el-table-column>
        <el-table-column label="最近在线" width="180">
          <template #default="{ row }">{{ formatTime(row.spec?.lastSeenAt) }}</template>
        </el-table-column>
      </el-table>
      <el-empty v-if="profiles.length === 0" description="暂无档案记录" :image-size="60" />
    </el-card>

    <el-dialog v-model="tempBanVisible" title="临时封禁" width="420px">
      <el-form label-width="90px">
        <el-form-item label="玩家名">
          <el-input v-model="tempBanName" disabled />
        </el-form-item>
        <el-form-item label="时长">
          <el-select v-model="tempBanDuration" placeholder="选择时长">
            <el-option label="30 分钟" value="30m" />
            <el-option label="1 小时" value="1h" />
            <el-option label="1 天" value="1d" />
            <el-option label="7 天" value="7d" />
            <el-option label="30 天（1mo）" value="1mo" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="tempBanVisible = false">取消</el-button>
        <el-button type="warning" :loading="acting" @click="doTempBan">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getPlayers,
  getPlayerProfiles,
  kickPlayer,
  banPlayer,
  unbanPlayer,
  tempBanPlayer,
  banPlayerIp,
  resetPlayerPassword,
  broadcast
} from '@/api'
import type { PlayerOverview } from '@/api'
import { useInstanceId, usePolling, formatTime } from '@/composables/useInstance'

const instanceId = useInstanceId()
const overview = ref<PlayerOverview | null>(null)
const profiles = ref<Array<{ name: string; spec: Record<string, any> }>>([])
const loading = ref(false)
const profileLoading = ref(false)
const acting = ref(false)
const broadcasting = ref(false)
const broadcastText = ref('')

const tempBanVisible = ref(false)
const tempBanName = ref('')
const tempBanDuration = ref('30m')

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    overview.value = await getPlayers(instanceId.value)
  } catch (e: any) {
    // 通道不可用时也要明确提示，而不是让页面停在"0 人"
    overview.value = {
      unknown: true,
      online: [],
      onlineCount: null,
      unparsedLines: [],
      warning: `读取在线玩家失败: ${e.message}`
    }
  } finally {
    loading.value = false
  }
}

async function loadProfiles(): Promise<void> {
  if (!instanceId.value) return
  profileLoading.value = true
  try {
    profiles.value = await getPlayerProfiles(instanceId.value)
  } catch (e: any) {
    ElMessage.error(`加载档案失败: ${e.message}`)
  } finally {
    profileLoading.value = false
  }
}

async function run(action: () => Promise<string>, success: string): Promise<void> {
  acting.value = true
  try {
    await action()
    ElMessage.success(success)
    await refresh()
  } catch (e: any) {
    ElMessage.error(e.message)
  } finally {
    acting.value = false
  }
}

async function kick(name: string): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认将玩家「${name}」踢出服务器？`, '踢出玩家', { type: 'warning' })
  } catch {
    return
  }
  await run(() => kickPlayer(instanceId.value!, name), `已踢出 ${name}`)
}

async function ban(name: string): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认封禁玩家「${name}」？\n封禁会同时封掉该账号与设备码（UUID），玩家将无法再登录。`,
      '封禁玩家',
      { type: 'error', confirmButtonText: '确认封禁' }
    )
  } catch {
    return
  }
  await run(() => banPlayer(instanceId.value!, name), `已封禁 ${name}`)
}

function openTempBan(name: string): void {
  tempBanName.value = name
  tempBanDuration.value = '30m'
  tempBanVisible.value = true
}

async function doTempBan(): Promise<void> {
  await run(
    () => tempBanPlayer(instanceId.value!, tempBanName.value, tempBanDuration.value),
    `已临时封禁 ${tempBanName.value}（${tempBanDuration.value}）`
  )
  tempBanVisible.value = false
}

async function unban(name: string): Promise<void> {
  await run(() => unbanPlayer(instanceId.value!, name), `已解封 ${name}`)
}

async function banIp(name: string): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认封禁玩家「${name}」最近登录的 IP？\n（服务端按用户名查 lastLoginIp，不是按 IP 字符串）`,
      '封禁 IP',
      { type: 'warning' }
    )
  } catch {
    return
  }
  await run(() => banPlayerIp(instanceId.value!, name), `已封禁 ${name} 的 IP`)
}

async function resetPassword(name: string): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认将玩家「${name}」的密码重置为 1234？\n玩家下次登录必须改密码。`,
      '重置密码',
      { type: 'warning' }
    )
  } catch {
    return
  }
  await run(() => resetPlayerPassword(instanceId.value!, name), `已重置 ${name} 的密码为 1234`)
}

async function sendBroadcast(): Promise<void> {
  if (!instanceId.value || !broadcastText.value.trim()) return
  broadcasting.value = true
  try {
    await broadcast(instanceId.value, broadcastText.value)
    ElMessage.success('广播已发送')
    broadcastText.value = ''
  } catch (e: any) {
    ElMessage.error(e.message)
  } finally {
    broadcasting.value = false
  }
}

watch(instanceId, () => {
  void refresh()
  void loadProfiles()
})
usePolling(refresh, 8000)
</script>

<style scoped>
.players-page { padding: 4px; }
.card-header { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
.hint { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.6; }
.hint code { font-family: var(--el-font-family-mono, monospace); color: var(--el-color-primary); }
</style>
