<template>
  <div class="packages-page">
    <el-alert
      v-if="!instanceId"
      type="warning"
      :closable="false"
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）"
      show-icon
      style="margin-bottom: 12px"
    />

    <!-- ★ 强制警示：任何拓展包写操作都会踢人 -->
    <el-alert type="error" :closable="false" show-icon style="margin-bottom: 12px">
      <template #title>
        <b>启用 / 禁用 / 安装 / 删除 / 升级拓展包会触发服务器刷新，所有未开始房间的玩家会被踢出</b>
      </template>
      <template #default>
        <div class="impact">
          <p v-if="impact">
            <b>影响范围：</b>{{ impact.scope }}
          </p>
          <p v-if="impact">
            <b>进行中的房间：</b>{{ impact.startedRooms }}
          </p>
          <p v-if="impact">
            <b>原因：</b>{{ impact.reason }}
          </p>
          <p v-if="impact">
            <b>建议：</b>{{ impact.recommendation }}
          </p>
          <p v-if="impact" class="unaffected">
            不受影响的命令：{{ impact.unaffectedCommands.join(' / ') }}
          </p>
        </div>
      </template>
    </el-alert>

    <el-row :gutter="12">
      <el-col :span="16">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <div>
                <span>已安装拓展包</span>
                <el-tag v-if="overview && !overview.unknown" type="success" size="small" style="margin-left: 8px">
                  {{ overview.packages.length }} 个
                </el-tag>
              </div>
              <div>
                <el-button size="small" :loading="loading" @click="refresh">刷新</el-button>
                <el-button size="small" :loading="statLoading" @click="showStat">stat</el-button>
              </div>
            </div>
          </template>

          <el-alert
            v-if="overview?.unknown"
            type="warning"
            :title="overview.warning || '无法解析 pkgs 输出'"
            :closable="false"
            show-icon
            style="margin-bottom: 10px"
          />

          <el-table :data="overview?.packages ?? []" size="small" v-loading="loading">
            <el-table-column prop="name" label="包名" min-width="180">
              <template #default="{ row }">
                {{ row.name }}
                <el-tag v-if="row.required" type="danger" size="small" style="margin-left: 6px">
                  必需
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="version" label="版本 / Hash" width="160">
              <template #default="{ row }">{{ row.version ?? '-' }}</template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag v-if="row.enabled === true" type="success" size="small">已启用</el-tag>
                <el-tag v-else-if="row.enabled === false" type="info" size="small">已禁用</el-tag>
                <span v-else>-</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="260" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.enabled !== true"
                  link
                  type="success"
                  size="small"
                  @click="doEnable(row.name)"
                >
                  启用
                </el-button>
                <el-button
                  v-else
                  link
                  type="warning"
                  size="small"
                  :disabled="row.required"
                  @click="doDisable(row.name)"
                >
                  禁用
                </el-button>
                <el-button link type="primary" size="small" @click="doUpgrade(row.name)">升级</el-button>
                <el-button link type="danger" size="small" :disabled="row.required" @click="doRemove(row.name)">
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-empty
            v-if="!loading && overview?.unknown"
            description="未能解析拓展包列表 — 可用下方「同步包清单」尝试修复"
            :image-size="60"
          />
        </el-card>
      </el-col>

      <el-col :span="8">
        <el-card shadow="never" header="官方必需包">
          <el-alert type="warning" :closable="false" show-icon style="margin-bottom: 10px">
            <template #default>
              <b>必须安装 freekill-core，否则无法游玩</b>；绝大多数拓展包还依赖 utility。
            </template>
          </el-alert>
          <div v-for="pack in overview?.required ?? requiredFallback" :key="pack.name" class="required-pack">
            <div class="pack-name">{{ pack.name }}</div>
            <div class="pack-desc">{{ pack.description }}</div>
            <div class="pack-url">{{ pack.url }}</div>
            <el-button size="small" type="primary" :loading="acting" @click="doInstall(pack.url, pack.name)">
              安装
            </el-button>
          </div>
        </el-card>

        <el-card shadow="never" header="安装拓展包" style="margin-top: 12px">
          <el-input
            v-model="gitUrl"
            placeholder="https://gitee.com/Qsgs-Fans/freekill-core"
            clearable
          />
          <div class="hint" style="margin-top: 8px">
            填 git 仓库地址（http/https/git），服务端用 libgit2 clone 到 packages/ 下。
            包名取 URL 最后一段（去掉 .git）。
          </div>
          <el-button
            size="small"
            type="primary"
            style="margin-top: 10px"
            :loading="acting"
            :disabled="!gitUrl.trim()"
            @click="doInstall(gitUrl.trim())"
          >
            安装
          </el-button>
        </el-card>

        <el-card shadow="never" header="维护" style="margin-top: 12px">
          <el-button size="small" :loading="acting" @click="doSync">同步包清单（syncpkgs）</el-button>
          <div class="hint" style="margin-top: 8px">
            按文件系统重算每个包的 hash 并写回 packages.db，用于修复「包在但客户端 md5 一直对不上」。
            <b>同样会踢人。</b>
          </div>
          <el-divider />
          <el-button size="small" type="success" :loading="acting" @click="doReloadConf">
            热重载配置（reloadconf）
          </el-button>
          <div class="hint" style="margin-top: 8px">
            reloadconf 只重读 freekill.server.config.json，<b>不重算包清单，不会踢人</b>。
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-dialog v-model="statVisible" title="服务器统计（stat）" width="600px">
      <pre class="stat-output">{{ statText || '(无输出)' }}</pre>
    </el-dialog>

    <!-- 操作结果 -->
    <el-dialog v-model="resultVisible" title="操作结果" width="640px">
      <el-alert
        type="success"
        :closable="false"
        show-icon
        :title="`已执行：${result?.command ?? ''}`"
        style="margin-bottom: 10px"
      />
      <el-alert
        v-if="result?.refreshImpact?.kicksPlayers"
        type="warning"
        :closable="false"
        show-icon
        title="服务端已重算包清单，未开始房间的玩家已被踢出"
        style="margin-bottom: 10px"
      />
      <pre class="stat-output">{{ result?.output || '(无输出)' }}</pre>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, watch, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getPackages,
  installPackage,
  enablePackage,
  disablePackage,
  upgradePackage,
  removePackage,
  syncPackages,
  reloadConf,
  getServerStat,
  getInfo
} from '@/api'
import type { PackageOverview, PackageActionResult, PackageRefreshImpact, RequiredPack } from '@/api'
import { useInstanceId } from '@/composables/useInstance'

const instanceId = useInstanceId()
const overview = ref<PackageOverview | null>(null)
const impact = ref<PackageRefreshImpact | null>(null)
const requiredFallback = ref<RequiredPack[]>([])
const gitUrl = ref('')
const loading = ref(false)
const acting = ref(false)
const statLoading = ref(false)
const statVisible = ref(false)
const statText = ref('')
const resultVisible = ref(false)
const result = ref<PackageActionResult | null>(null)

const KICK_WARNING =
  '此操作会触发服务器刷新（重算拓展包清单 md5），' +
  '**所有未开始房间的玩家会被立即踢出**，进行中的房间会收到「房间已过期」提示。\n\n' +
  '确定要继续吗？'

/** 二次确认：必须让用户显式勾选/点击「我已了解影响」 */
async function confirmKick(action: string, detail: string): Promise<boolean> {
  try {
    await ElMessageBox.confirm(
      `${KICK_WARNING.replace(/\*\*/g, '')}\n\n操作：${action}\n${detail}`,
      '⚠ 确认踢出玩家？',
      {
        type: 'error',
        confirmButtonText: '我已知晓，继续执行',
        cancelButtonText: '取消',
        distinguishCancelAndClose: true
      }
    )
    return true
  } catch {
    return false
  }
}

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    const data = await getPackages(instanceId.value)
    overview.value = data
    impact.value = data.refreshImpact
  } catch (e: any) {
    overview.value = {
      packages: [],
      unknown: true,
      warning: `读取拓展包列表失败: ${e.message}`,
      required: requiredFallback.value,
      refreshImpact: impact.value as PackageRefreshImpact
    }
  } finally {
    loading.value = false
  }
}

async function loadInfo(): Promise<void> {
  try {
    const info = await getInfo()
    requiredFallback.value = info.requiredPacks ?? []
    if (!impact.value) impact.value = info.packageRefreshImpact
  } catch {
    /* ignore */
  }
}

async function apply(
  action: string,
  detail: string,
  fn: () => Promise<PackageActionResult>
): Promise<void> {
  if (!(await confirmKick(action, detail))) return
  acting.value = true
  try {
    result.value = await fn()
    resultVisible.value = true
    await refresh()
  } catch (e: any) {
    ElMessage.error(e.message)
  } finally {
    acting.value = false
  }
}

function doEnable(name: string): void {
  void apply(`启用拓展包 ${name}`, '', () => enablePackage(instanceId.value!, name))
}

function doDisable(name: string): void {
  void apply(`禁用拓展包 ${name}`, '', () => disablePackage(instanceId.value!, name))
}

function doUpgrade(name: string): void {
  void apply(`升级拓展包 ${name}（git pull）`, '升级可能需要数分钟。',
    () => upgradePackage(instanceId.value!, name))
}

function doRemove(name: string): void {
  void apply(`删除拓展包 ${name}`, '包目录会被整体删除（git 历史一并丢失）。',
    () => removePackage(instanceId.value!, name))
}

function doInstall(url: string, name?: string): void {
  void apply(`安装拓展包 ${name ?? url}`, `仓库：${url}`,
    () => installPackage(instanceId.value!, url))
}

function doSync(): void {
  void apply('同步包清单（syncpkgs）', '', () => syncPackages(instanceId.value!))
}

async function doReloadConf(): Promise<void> {
  if (!instanceId.value) return
  acting.value = true
  try {
    const res = await reloadConf(instanceId.value)
    ElMessage.success('配置已热重载（不影响在线玩家）')
    result.value = res
    resultVisible.value = true
  } catch (e: any) {
    ElMessage.error(e.message)
  } finally {
    acting.value = false
  }
}

async function showStat(): Promise<void> {
  if (!instanceId.value) return
  statLoading.value = true
  try {
    statText.value = await getServerStat(instanceId.value)
    statVisible.value = true
  } catch (e: any) {
    ElMessage.error(e.message)
  } finally {
    statLoading.value = false
  }
}

const hasRequired = computed(() =>
  (overview.value?.packages ?? []).some((p) => p.required)
)

watch(instanceId, () => {
  void refresh()
  void loadInfo()
})
void loadInfo()
</script>

<style scoped>
.packages-page { padding: 4px; }
.card-header { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
.impact { font-size: 12px; line-height: 1.7; }
.impact p { margin: 2px 0; }
.impact .unaffected { color: var(--el-color-success); }
.hint { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.6; }
.required-pack {
  padding: 10px;
  margin-bottom: 10px;
  border: 1px solid var(--platform-line, #263847);
  border-radius: 6px;
}
.pack-name { font-weight: 600; margin-bottom: 4px; }
.pack-desc { font-size: 12px; color: var(--el-text-color-secondary); margin-bottom: 4px; }
.pack-url {
  font-size: 11px;
  color: var(--el-color-primary);
  word-break: break-all;
  margin-bottom: 8px;
  font-family: var(--el-font-family-mono, monospace);
}
.stat-output {
  margin: 0;
  padding: 10px;
  max-height: 400px;
  overflow: auto;
  font-size: 12px;
  font-family: var(--el-font-family-mono, monospace);
  background: var(--platform-surface-0, #0b1722);
  border: 1px solid var(--platform-line, #263847);
  border-radius: 4px;
  white-space: pre-wrap;
}
</style>
