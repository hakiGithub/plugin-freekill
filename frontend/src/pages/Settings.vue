<template>
  <div class="settings-page">
    <el-alert
      v-if="!instanceId"
      type="warning"
      :closable="false"
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）"
      show-icon
      style="margin-bottom: 12px"
    />

    <el-row :gutter="12">
      <el-col :span="16">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>服务器配置（freekill.server.config.json）</span>
              <div>
                <el-button size="small" @click="load" :loading="loading">重新加载</el-button>
                <el-button size="small" type="primary" :loading="saving" @click="save">保存并热重载</el-button>
              </div>
            </div>
          </template>

          <el-alert
            v-if="settings?.note"
            type="info"
            :title="settings.note"
            :closable="false"
            show-icon
            style="margin-bottom: 10px"
          />
          <el-alert
            v-if="settings?.error"
            type="error"
            :title="settings.error"
            :closable="false"
            show-icon
            style="margin-bottom: 10px"
          />

          <el-form label-width="150px" v-loading="loading">
            <el-form-item label="服务器容量">
              <el-input-number v-model="form.capacity" :min="1" :max="100000" />
              <span class="field-hint">全服最大玩家数（不是单房间上限）</span>
            </el-form-item>
            <el-form-item label="服务器简介">
              <el-input v-model="form.description" placeholder="FreeKill Server" />
              <span class="field-hint">加入服务器界面显示</span>
            </el-form-item>
            <el-form-item label="图标 URL">
              <el-input v-model="form.iconUrl" placeholder="default 或 https://... 网络图片" />
            </el-form-item>
            <el-form-item label="进服公告 MOTD">
              <el-input v-model="form.motd" type="textarea" :rows="3" placeholder="支持 markdown" />
            </el-form-item>
            <el-form-item label="违禁词">
              <el-input
                :model-value="(form.banwords || []).join(', ')"
                @update:model-value="(v: string) => (form.banwords = splitList(v))"
                placeholder="逗号分隔，例：脏话,广告"
              />
              <span class="field-hint">违禁词不能用作用户名/房间名，也不能出现在聊天中</span>
            </el-form-item>
            <el-form-item label="隐藏拓展包">
              <el-input
                :model-value="(form.hiddenPacks || []).join(', ')"
                @update:model-value="(v: string) => (form.hiddenPacks = splitList(v))"
                placeholder="逗号分隔的包名，玩家侧不显示"
              />
            </el-form-item>
            <el-form-item label="禁用功能">
              <el-select v-model="form.disabledFeatures" multiple style="width: 100%">
                <el-option label="AddRobot（加机器人）" value="AddRobot" />
                <el-option label="ChangeRoom（换房间）" value="ChangeRoom" />
              </el-select>
            </el-form-item>
            <el-form-item label="逃跑自动封禁（分钟）">
              <el-input-number v-model="form.tempBanTime" :min="0" :max="100000" />
              <span class="field-hint">0 = 关闭</span>
            </el-form-item>
            <el-form-item label="启用白名单">
              <el-switch v-model="form.enableWhitelist" />
              <span class="field-hint">
                开启后只有白名单内的玩家能登录（用控制台 whitelist add 维护）
              </span>
            </el-form-item>
            <el-form-item label="每线程房间数">
              <el-input-number v-model="form.roomCountPerThread" :min="1" :max="100000" />
              <span class="field-hint">每个 Lua 线程承载的房间数</span>
            </el-form-item>
            <el-form-item label="每设备账号数">
              <el-input-number v-model="form.maxPlayersPerDevice" :min="1" :max="1000" />
              <span class="field-hint">同一设备码最多注册的账号数</span>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="saving" @click="save">保存并热重载</el-button>
              <el-button @click="save(false)" :loading="saving">仅保存（不热重载）</el-button>
            </el-form-item>
          </el-form>
        </el-card>
      </el-col>

      <el-col :span="8">
        <el-card shadow="never" header="⚠ 版本与端口（重要）">
          <el-alert type="warning" :closable="false" show-icon style="margin-bottom: 10px">
            <template #title>升级服务端后，旧客户端会连不上</template>
            <template #default>
              <div class="hint">
                {{ status?.versionWarning ?? '服务端与客户端版本强绑定（握手时用 semver 区间硬校验）。' }}
              </div>
            </template>
          </el-alert>
          <el-descriptions :column="1" size="small" border>
            <el-descriptions-item label="最低客户端版本">
              <el-tag v-if="status?.udp?.minClientVersion" type="warning" size="small">
                {{ status.udp.minClientVersion }}
              </el-tag>
              <el-tag v-else type="info" size="small">未知（UDP 不可达）</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="在线 / 容量">
              <span v-if="status?.udp?.onlinePlayers !== null && status?.udp">
                {{ status.udp.onlinePlayers }} / {{ status.udp.capacity ?? '?' }}
              </span>
              <el-tag v-else type="info" size="small">未知</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="控制台通道">
              <el-tag :type="status?.console?.ok ? 'success' : 'danger'" size="small">
                {{ status?.console?.ok ? '可用' : '不可用' }}
              </el-tag>
            </el-descriptions-item>
          </el-descriptions>
          <div class="hint" style="margin-top: 10px">
            {{ status?.portHint ?? '' }}
          </div>
        </el-card>

        <el-card shadow="never" header="UDP 连通性排障" style="margin-top: 12px">
          <el-input v-model="probeHost" placeholder="主机地址，如 127.0.0.1" size="small" />
          <el-input-number v-model="probePort" :min="1" :max="65535" size="small" style="margin-top: 8px" />
          <el-button size="small" type="primary" style="margin-top: 8px" :loading="probing" @click="doProbe">
            探测 fkGetDetail
          </el-button>
          <el-alert
            v-if="probeResult"
            :type="probeResult.available ? 'success' : 'error'"
            :title="probeResult.available
              ? `在线 ${probeResult.onlinePlayers} 人 / 容量 ${probeResult.capacity ?? '?'}`
              : (probeResult.warning || 'UDP 不可达')"
            :closable="false"
            show-icon
            style="margin-top: 10px"
          />
          <div class="hint" style="margin-top: 8px">
            若这里能通但上方面板显示未知，说明插件侧 UDP 直连查询有问题；若这里也不通，
            请检查 compose 是否映射了 <code>&lt;端口&gt;:9527/udp</code>。
          </div>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { getSettings, getSettingsStatus, saveSettings, probeUdp } from '@/api'
import type { ServerSettings, SettingsStatus, UdpDetail } from '@/api'
import { useInstanceId } from '@/composables/useInstance'

const instanceId = useInstanceId()
const settings = ref<ServerSettings | null>(null)
const status = ref<SettingsStatus | null>(null)
const loading = ref(false)
const saving = ref(false)
const probing = ref(false)
const probeHost = ref('127.0.0.1')
const probePort = ref(9527)
const probeResult = ref<UdpDetail | null>(null)

/** 只提交可编辑字段；服务端会拒绝白名单外的键 */
const form = reactive<Record<string, any>>({
  capacity: 100,
  description: '',
  iconUrl: 'default',
  motd: '',
  banwords: [],
  hiddenPacks: [],
  disabledFeatures: [],
  tempBanTime: 20,
  enableWhitelist: false,
  roomCountPerThread: 2000,
  maxPlayersPerDevice: 50
})

const EDITABLE = [
  'capacity',
  'description',
  'iconUrl',
  'motd',
  'banwords',
  'hiddenPacks',
  'disabledFeatures',
  'tempBanTime',
  'enableWhitelist',
  'roomCountPerThread',
  'maxPlayersPerDevice'
]

function splitList(v: string): string[] {
  return v
    .split(/[,，]/)
    .map((s) => s.trim())
    .filter(Boolean)
}

async function load(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    settings.value = await getSettings(instanceId.value)
    const cfg = settings.value.config ?? {}
    for (const key of EDITABLE) {
      if (cfg[key] !== undefined && cfg[key] !== null) {
        form[key] = cfg[key]
      }
    }
  } catch (e: any) {
    ElMessage.error(`读取配置失败: ${e.message}`)
  } finally {
    loading.value = false
    void loadStatus()
  }
}

async function loadStatus(): Promise<void> {
  if (!instanceId.value) return
  try {
    status.value = await getSettingsStatus(instanceId.value)
  } catch {
    /* 状态是锦上添花，失败不打断 */
  }
}

async function save(reload = true): Promise<void> {
  if (!instanceId.value) return
  saving.value = true
  try {
    const config: Record<string, any> = {}
    for (const key of EDITABLE) {
      config[key] = form[key]
    }
    const res = await saveSettings(instanceId.value, config, reload)
    if (reload && res.reloaded === false) {
      ElMessage.warning(`${res.reloadError ?? '配置已落盘，但热重载失败，服务端仍在用旧配置'}`)
    } else if (reload) {
      ElMessage.success('配置已保存并热重载（无需重启）')
    } else {
      ElMessage.success('配置已保存，重启或 reloadconf 后生效')
    }
    await load()
  } catch (e: any) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

async function doProbe(): Promise<void> {
  probing.value = true
  try {
    probeResult.value = await probeUdp(probeHost.value, probePort.value)
  } catch (e: any) {
    ElMessage.error(e.message)
  } finally {
    probing.value = false
  }
}

watch(instanceId, () => {
  void load()
})
void load()
</script>

<style scoped>
.settings-page { padding: 4px; }
.card-header { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
.field-hint { margin-left: 10px; font-size: 12px; color: var(--el-text-color-secondary); }
.hint { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.6; }
.hint code { font-family: var(--el-font-family-mono, monospace); color: var(--el-color-primary); }
</style>
