<template>
  <div class="rooms-page">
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
      title="房间由玩家客户端创建"
      style="margin-bottom: 12px"
    >
      <template #default>
        <div class="hint">
          模式、人数上限、密码都在客户端「创建房间」界面设置，<b>服务端没有对应的配置项</b>
          （配置里的 capacity 是全服总容量，roomCountPerThread 是每个 Lua 线程承载的房间数）。
          这里能做的只有：查看（lsroom）、解散整个房间（killroom）、房间内广播（msgroom）。
        </div>
      </template>
    </el-alert>

    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <div>
            <span>房间列表</span>
            <el-tag v-if="overview && !overview.unknown" type="success" size="small" style="margin-left: 8px">
              {{ overview.roomCount }} 个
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
        :title="overview.warning || '无法解析 lsroom 输出'"
        :closable="false"
        show-icon
        style="margin-bottom: 10px"
      >
        <template #default>
          <div class="hint">
            「未知」不等于「0 个房间」。插件同时支持老版 <code>1 , "名"</code> 与
            新版 <code>1, 房名 {{ '{' }}mode:, running=, pw:{{ '}' }}</code> 两种格式。
          </div>
        </template>
      </el-alert>

      <el-table :data="overview?.rooms ?? []" size="small" v-loading="loading">
        <el-table-column prop="id" label="房间 ID" width="100" />
        <el-table-column prop="name" label="房间名" min-width="180" />
        <el-table-column prop="mode" label="模式" width="90" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag v-if="row.running === true" type="success" size="small">进行中</el-tag>
            <el-tag v-else-if="row.running === false" type="info" size="small">等待中</el-tag>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="密码" width="90">
          <template #default="{ row }">
            <el-tag v-if="row.hasPassword === true" type="warning" size="small">有</el-tag>
            <el-tag v-else-if="row.hasPassword === false" size="small">无</el-tag>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="输出格式" width="100">
          <template #default="{ row }">
            <el-tag :type="row.format === 'NEW' ? 'success' : 'info'" size="small">
              {{ row.format === 'NEW' ? '新版' : '老版' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openBroadcast(row)">房间广播</el-button>
            <el-button link type="danger" size="small" @click="kill(row)">解散房间</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty
        v-if="!loading && !overview?.unknown && (overview?.rooms?.length ?? 0) === 0"
        description="当前没有房间"
        :image-size="60"
      />
    </el-card>

    <el-card shadow="never" style="margin-top: 12px">
      <template #header>服务器统计（stat）</template>
      <div class="stat-block">
        <el-button size="small" :loading="statLoading" @click="loadStat">读取 stat</el-button>
        <pre v-if="statText" class="stat-output">{{ statText }}</pre>
        <el-empty v-else description="点击读取 uptime / 登录人数 / RoomThread 房间数" :image-size="60" />
      </div>
    </el-card>

    <el-dialog v-model="broadcastVisible" title="房间内广播" width="480px">
      <el-form label-width="80px">
        <el-form-item label="房间">
          <el-input :model-value="`${broadcastRoom?.name ?? ''}（ID ${broadcastRoom?.id ?? '-'}）`" disabled />
        </el-form-item>
        <el-form-item label="内容">
          <el-input v-model="broadcastMessage" type="textarea" :rows="3" maxlength="200" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="broadcastVisible = false">取消</el-button>
        <el-button type="primary" :loading="sending" @click="doBroadcast">发送</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getRooms, killRoom, broadcastToRoom, getServerStat } from '@/api'
import type { RoomOverview, Room } from '@/api'
import { useInstanceId, usePolling } from '@/composables/useInstance'

const instanceId = useInstanceId()
const overview = ref<RoomOverview | null>(null)
const loading = ref(false)
const statLoading = ref(false)
const statText = ref('')
const sending = ref(false)

const broadcastVisible = ref(false)
const broadcastRoom = ref<Room | null>(null)
const broadcastMessage = ref('')

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    overview.value = await getRooms(instanceId.value)
  } catch (e: any) {
    overview.value = {
      unknown: true,
      rooms: [],
      roomCount: null,
      unparsedLines: [],
      warning: `读取房间列表失败: ${e.message}`,
      note: ''
    }
  } finally {
    loading.value = false
  }
}

async function loadStat(): Promise<void> {
  if (!instanceId.value) return
  statLoading.value = true
  try {
    statText.value = await getServerStat(instanceId.value)
  } catch (e: any) {
    ElMessage.error(e.message)
  } finally {
    statLoading.value = false
  }
}

async function kill(room: Room): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认解散房间「${room.name}」（ID ${room.id}）？\n房间内所有玩家会被踢出且房间被废弃。`,
      '解散房间',
      { type: 'warning', confirmButtonText: '确认解散' }
    )
  } catch {
    return
  }
  if (room.id === null) {
    ElMessage.warning('该房间没有可用的 ID（输出格式无 ID 字段），无法解散')
    return
  }
  try {
    await killRoom(instanceId.value!, room.id)
    ElMessage.success('房间已解散')
    await refresh()
  } catch (e: any) {
    ElMessage.error(e.message)
  }
}

function openBroadcast(room: Room): void {
  broadcastRoom.value = room
  broadcastMessage.value = ''
  broadcastVisible.value = true
}

async function doBroadcast(): Promise<void> {
  if (!broadcastRoom.value?.id && broadcastRoom.value?.id !== 0) {
    ElMessage.warning('该房间没有可用的 ID')
    return
  }
  sending.value = true
  try {
    await broadcastToRoom(instanceId.value!, broadcastRoom.value!.id!, broadcastMessage.value)
    ElMessage.success('已发送')
    broadcastVisible.value = false
  } catch (e: any) {
    ElMessage.error(e.message)
  } finally {
    sending.value = false
  }
}

watch(instanceId, () => {
  void refresh()
})
usePolling(refresh, 8000)
</script>

<style scoped>
.rooms-page { padding: 4px; }
.card-header { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
.hint { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.6; }
.hint code { font-family: var(--el-font-family-mono, monospace); color: var(--el-color-primary); }
.stat-block { display: flex; flex-direction: column; gap: 10px; }
.stat-output {
  margin: 0;
  padding: 10px;
  max-height: 220px;
  overflow: auto;
  font-size: 12px;
  font-family: var(--el-font-family-mono, monospace);
  background: var(--platform-surface-0, #0b1722);
  border: 1px solid var(--platform-line, #263847);
  border-radius: 4px;
  white-space: pre-wrap;
}
</style>
