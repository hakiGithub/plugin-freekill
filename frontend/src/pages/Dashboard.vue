<template>
  <div class="dashboard">
    <el-alert
      v-if="!instanceId"
      type="warning"
      :closable="false"
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）"
      show-icon
      style="margin-bottom: 12px"
    />

    <!-- 常驻提示：版本强绑定 / 镜像滞后 / UDP 映射 / 拓展包踢人（后端产出） -->
    <div v-if="notices.length" class="notices">
      <el-alert
        v-for="(notice, i) in notices"
        :key="i"
        :type="notice.level"
        :title="notice.title"
        :closable="false"
        show-icon
      >
        <template #default>
          <span class="notice-text">{{ notice.message }}</span>
        </template>
      </el-alert>
    </div>

    <el-row :gutter="12">
      <el-col :span="6" v-for="card in cards" :key="card.label">
        <el-card shadow="never">
          <div class="stat-label">{{ card.label }}</div>
          <div class="stat-value" :class="card.tone">{{ card.value }}</div>
          <div class="stat-sub">{{ card.sub }}</div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="12" style="margin-top: 12px">
      <el-col :span="12">
        <el-card shadow="never" header="服务器信息（UDP fkGetDetail）">
          <el-descriptions :column="1" size="small" border>
            <el-descriptions-item label="在线人数">
              <span v-if="udp.onlinePlayers !== null">{{ udp.onlinePlayers }}</span>
              <el-tag v-else type="info" size="small">未知</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="容量">
              <span v-if="udp.capacity !== null">{{ udp.capacity }}</span>
              <el-tag v-else type="info" size="small">未知</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="最低客户端版本">
              <el-tag v-if="udp.minClientVersion" type="warning" size="small">
                {{ udp.minClientVersion }}
              </el-tag>
              <el-tag v-else type="info" size="small">未知</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="服务器描述">
              {{ udp.description ?? '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="端口">{{ port ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="数据来源">
              <el-tag :type="udp.available ? 'success' : 'danger'" size="small">
                {{ udp.available ? 'UDP 可达' : 'UDP 不可达' }}
              </el-tag>
            </el-descriptions-item>
          </el-descriptions>
          <el-alert
            v-if="udp.warning"
            type="warning"
            :title="udp.warning"
            :closable="false"
            show-icon
            style="margin-top: 8px"
          />
        </el-card>
      </el-col>

      <el-col :span="12">
        <el-card shadow="never" header="控制台通道">
          <template v-if="consoleStatus">
            <el-alert
              :type="consoleStatus.ok ? 'success' : 'error'"
              :title="consoleStatus.message"
              :closable="false"
              show-icon
            />
            <pre v-if="consoleStatus.sample" class="console-sample">{{ consoleStatus.sample }}</pre>
          </template>
          <el-empty v-else description="轮询中未做深度检查" :image-size="60" />
          <div class="hint">
            控制台通道依赖容器同时具备 <code>tty: true</code> 与 <code>stdin_open: true</code>；
            缺少任一项时踢人 / 封禁 / 广播 / 房间列表都不可用。
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="12" style="margin-top: 12px">
      <el-col :span="12">
        <el-card shadow="never" header="在线玩家">
          <el-alert
            v-if="players?.unknown"
            type="warning"
            :title="players.warning || '无法解析玩家列表'"
            :closable="false"
            show-icon
          />
          <el-table v-else :data="players?.online ?? []" size="small" max-height="260">
            <el-table-column prop="name" label="玩家名" min-width="140" />
            <el-table-column prop="id" label="ID" width="80" />
            <el-table-column prop="connId" label="连接" width="80" />
            <el-table-column prop="format" label="格式" width="90" />
          </el-table>
        </el-card>
      </el-col>
      <el-col :span="12">
        <el-card shadow="never" header="房间">
          <el-alert
            v-if="rooms?.unknown"
            type="warning"
            :title="rooms.warning || '无法解析房间列表'"
            :closable="false"
            show-icon
          />
          <el-table v-else :data="rooms?.rooms ?? []" size="small" max-height="260">
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="name" label="房间名" min-width="140" />
            <el-table-column prop="mode" label="模式" width="80" />
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag v-if="row.running === true" type="success" size="small">进行中</el-tag>
                <el-tag v-else-if="row.running === false" type="info" size="small">等待中</el-tag>
                <span v-else>-</span>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref, computed, watch } from 'vue'
import { getDashboard, getInfo } from '@/api'
import type { FkNotice, UdpDetail, ChannelStatus, PlayerOverview, RoomOverview } from '@/api'
import { useInstanceId, usePolling } from '@/composables/useInstance'

const instanceId = useInstanceId()

const data = reactive<Record<string, any>>({})
const udp = reactive<UdpDetail>({
  available: false,
  onlinePlayers: null,
  capacity: null,
  minClientVersion: null,
  description: null,
  iconUrl: null,
  warning: null
})
const consoleStatus = ref<ChannelStatus | null>(null)
const players = ref<PlayerOverview | null>(null)
const rooms = ref<RoomOverview | null>(null)
const notices = ref<FkNotice[]>([])

/** 在线人数：**未知就显示未知**，绝不显示 0（0 与"查不到"在运维上完全不同） */
const cards = computed(() => [
  {
    label: '运行状态',
    value: data.runStatusDesc ?? (data.statusError ? '未知' : '-'),
    sub: data.instanceName ?? '',
    tone: ''
  },
  {
    label: '在线玩家',
    value: udp.onlinePlayers === null ? '未知' : String(udp.onlinePlayers),
    sub: udp.capacity === null ? (udp.available ? '' : udp.warning ?? '') : `/ ${udp.capacity} 容量`,
    tone: udp.onlinePlayers === null ? 'muted' : ''
  },
  {
    label: '在线房间',
    value: rooms.value?.unknown === true || rooms.value === null
      ? (rooms.value === null ? '-' : '未知')
      : String(rooms.value.roomCount ?? 0),
    sub: rooms.value?.unknown ? '输出格式无法识别' : '',
    tone: rooms.value?.unknown ? 'muted' : ''
  },
  {
    label: '客户端版本要求',
    value: udp.minClientVersion ?? '未知',
    sub: '低于此版本的客户端无法连接',
    tone: udp.minClientVersion ? 'warn' : 'muted'
  }
])

async function refresh(deep = false): Promise<void> {
  if (!instanceId.value) return
  try {
    const result = await getDashboard(instanceId.value, deep)
    Object.assign(data, result)
    if (result.udp) Object.assign(udp, result.udp)
    if (result.console) consoleStatus.value = result.console as ChannelStatus
    if (result.players) players.value = result.players as PlayerOverview
    if (result.rooms) rooms.value = result.rooms as RoomOverview
  } catch (e: any) {
    data.statusError = e.message
  }
}

async function loadInfo(): Promise<void> {
  try {
    const info = await getInfo()
    notices.value = info.notices ?? []
  } catch {
    /* ignore */
  }
}

// immediate：首屏（instanceId 在 setup 前已确定）也要做一次 deep 查询，
// 否则 players/rooms/console 卡片永远停在「- / 轮询中未做深度检查」
watch(instanceId, () => {
  void refresh(true)
}, { immediate: true })
    // 轮询只刷廉价卡片（实例状态 + UDP），避免每 3 秒发三条控制台命令（每次 attach 约 0.6s）
usePolling(() => refresh(false), 5000)
void loadInfo()
</script>

<style scoped>
.dashboard { padding: 4px; }
.notices { display: flex; flex-direction: column; gap: 8px; margin-bottom: 12px; }
.notice-text { font-size: 12px; line-height: 1.6; }
.stat-label { font-size: 13px; color: var(--el-text-color-secondary); }
.stat-value { font-size: 24px; font-weight: 600; margin: 6px 0 2px; }
.stat-value.muted { color: var(--el-text-color-placeholder); font-size: 18px; }
.stat-value.warn { color: var(--el-color-warning); font-size: 18px; }
.stat-sub { font-size: 12px; color: var(--el-text-color-secondary); min-height: 16px; }
.console-sample {
  margin: 8px 0 0;
  padding: 8px;
  max-height: 140px;
  overflow: auto;
  font-size: 12px;
  font-family: var(--el-font-family-mono, monospace);
  background: var(--platform-surface-0, #0b1722);
  border: 1px solid var(--platform-line, #263847);
  border-radius: 4px;
  white-space: pre-wrap;
}
.hint { margin-top: 10px; font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.6; }
.hint code { font-family: var(--el-font-family-mono, monospace); color: var(--el-color-primary); }
</style>
