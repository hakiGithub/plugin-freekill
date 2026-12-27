/**
 * FreeKill 插件 API：与后端 /api/plugin/freekill 控制器一一对应
 *
 * 后缀对照（后端 controller → 前端函数）
 * - FkDashboardController   GET  /instances/{id}/dashboard
 * - FkConsoleController     POST /instances/{id}/console
 *                           GET  /instances/{id}/console/history
 *                           GET  /instances/{id}/console/test
 * - FkInfoController        GET  /info
 *                           GET  /udp/probe
 * - FkPlayerController      GET  /instances/{id}/players
 *                           GET  /instances/{id}/players/profiles
 *                           POST /instances/{id}/players/{kick|ban|unban|tempban|banip|resetpassword|broadcast}
 * - FkRoomController        GET  /instances/{id}/rooms
 *                           POST /instances/{id}/rooms/{kill|broadcast}
 * - FkPackageController     GET  /instances/{id}/packages
 *                           POST /instances/{id}/packages/{install|enable|disable|upgrade|remove|sync|reloadconf}
 *                           GET  /instances/{id}/packages/stat
 * - FkSettingsController    GET  /instances/{id}/settings
 *                           GET  /instances/{id}/settings/status
 *                           POST /instances/{id}/settings
 * - FkLogsController        GET  /instances/{id}/logs
 *                           GET  /instances/{id}/logs/container
 *                           GET  /instances/{id}/logs/files
 *                           GET  /instances/{id}/logs/events
 */
import api from './request'

// ============ 通用类型 ============

export interface FkNotice {
  level: 'info' | 'warning' | 'error' | 'success'
  title: string
  message: string
}

export interface PackageRefreshImpact {
  kicksPlayers: boolean
  scope: string
  startedRooms: string
  reason: string
  recommendation: string
  affectedCommands: string[]
  unaffectedCommands: string[]
}

export interface RequiredPack {
  name: string
  url: string
  description: string
}

export interface PluginInfo {
  gameCode: string
  gameName: string
  pluginVersion: string
  serverPort: number
  prompt: string
  channels: Record<string, string>
  notices: FkNotice[]
  packageRefreshImpact: PackageRefreshImpact
  requiredPacks: RequiredPack[]
  udpTimeoutMs: number
  portRange: { min: number; max: number }
  portHint: string
}

export interface UdpDetail {
  available: boolean
  onlinePlayers: number | null
  capacity: number | null
  minClientVersion: string | null
  description: string | null
  iconUrl: string | null
  elementCount?: number
  warning: string | null
}

export interface ConsoleEntry {
  timestamp: number
  command: string
  output: string
  error: boolean
}

export interface ChannelStatus {
  ok: boolean
  message: string
  sample: string
}

// ============ 信息 / 仪表盘 ============

export function getInfo() {
  return api.get<PluginInfo>('/info')
}

export function probeUdp(host: string, port = 9527) {
  return api.get<UdpDetail>('/udp/probe', { host, port })
}

export function getDashboard(instanceId: number, deep = true) {
  return api.get<Record<string, any>>(`/instances/${instanceId}/dashboard`, { deep })
}

// ============ 控制台 ============

export function executeConsole(instanceId: number, command: string) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/console`, { command })
}

export function getConsoleHistory(instanceId: number, limit = 50) {
  return api.get<ConsoleEntry[]>(`/instances/${instanceId}/console/history`, { limit })
}

export function testConsole(instanceId: number) {
  return api.get<ChannelStatus>(`/instances/${instanceId}/console/test`)
}

// ============ 玩家 ============

export interface OnlinePlayer {
  name: string
  id: number | null
  connId: number | null
  state: number | null
  format: 'NEW' | 'LEGACY'
}

export interface PlayerOverview {
  unknown: boolean
  online: OnlinePlayer[]
  onlineCount: number | null
  unparsedLines: string[]
  warning: string | null
}

export function getPlayers(instanceId: number) {
  return api.get<PlayerOverview>(`/instances/${instanceId}/players`)
}

export function getPlayerProfiles(instanceId: number, limit = 200) {
  return api.get<Array<{ name: string; spec: Record<string, any> }>>(
    `/instances/${instanceId}/players/profiles`,
    { limit }
  )
}

/** 玩家动作：全部走控制台命令，名字由后端白名单校验（防命令注入） */
export function kickPlayer(instanceId: number, playerName: string) {
  return api.post<string>(`/instances/${instanceId}/players/kick`, { playerName })
}

export function banPlayer(instanceId: number, playerName: string) {
  return api.post<string>(`/instances/${instanceId}/players/ban`, { playerName })
}

export function unbanPlayer(instanceId: number, playerName: string) {
  return api.post<string>(`/instances/${instanceId}/players/unban`, { playerName })
}

export function tempBanPlayer(instanceId: number, playerName: string, duration: string) {
  return api.post<string>(`/instances/${instanceId}/players/tempban`, { playerName, duration })
}

export function banPlayerIp(instanceId: number, playerName: string) {
  return api.post<string>(`/instances/${instanceId}/players/banip`, { playerName })
}

export function resetPlayerPassword(instanceId: number, playerName: string) {
  return api.post<string>(`/instances/${instanceId}/players/resetpassword`, { playerName })
}

export function broadcast(instanceId: number, message: string) {
  return api.post<string>(`/instances/${instanceId}/players/broadcast`, { message })
}

// ============ 房间 ============

export interface Room {
  id: number | null
  name: string
  mode: string | null
  running: boolean | null
  hasPassword: boolean | null
  format: 'NEW' | 'LEGACY'
}

export interface RoomOverview {
  unknown: boolean
  rooms: Room[]
  roomCount: number | null
  unparsedLines: string[]
  warning: string | null
  note: string
}

export function getRooms(instanceId: number) {
  return api.get<RoomOverview>(`/instances/${instanceId}/rooms`)
}

export function killRoom(instanceId: number, roomId: number) {
  return api.post<string>(`/instances/${instanceId}/rooms/kill`, { roomId })
}

export function broadcastToRoom(instanceId: number, roomId: number, message: string) {
  return api.post<string>(`/instances/${instanceId}/rooms/broadcast`, { roomId, message })
}

// ============ 拓展包 ============

export interface InstalledPackage {
  name: string
  version: string | null
  enabled: boolean | null
  required: boolean
}

export interface PackageOverview {
  packages: InstalledPackage[]
  unknown: boolean
  warning: string | null
  required: RequiredPack[]
  refreshImpact: PackageRefreshImpact
}

export interface PackageActionResult {
  command: string
  output: string
  refreshImpact?: PackageRefreshImpact
}

export function getPackages(instanceId: number) {
  return api.get<PackageOverview>(`/instances/${instanceId}/packages`)
}

/**
 * ⚠ 以下写操作都会触发服务端 refreshMd5，
 * **所有未开始房间的玩家会被立即踢出**。
 * 必须传 confirmKick=true（后端强制校验，不只是前端弹窗）。
 */
const PKG_CONFIRM = true

export function installPackage(instanceId: number, gitUrl: string) {
  return api.post<PackageActionResult>(`/instances/${instanceId}/packages/install`, {
    gitUrl,
    confirmKick: PKG_CONFIRM
  })
}

export function enablePackage(instanceId: number, packName: string) {
  return api.post<PackageActionResult>(`/instances/${instanceId}/packages/enable`, {
    packName,
    confirmKick: PKG_CONFIRM
  })
}

export function disablePackage(instanceId: number, packName: string) {
  return api.post<PackageActionResult>(`/instances/${instanceId}/packages/disable`, {
    packName,
    confirmKick: PKG_CONFIRM
  })
}

export function upgradePackage(instanceId: number, packName: string) {
  return api.post<PackageActionResult>(`/instances/${instanceId}/packages/upgrade`, {
    packName,
    confirmKick: PKG_CONFIRM
  })
}

export function removePackage(instanceId: number, packName: string) {
  return api.post<PackageActionResult>(`/instances/${instanceId}/packages/remove`, {
    packName,
    confirmKick: PKG_CONFIRM
  })
}

export function syncPackages(instanceId: number) {
  return api.post<PackageActionResult>(`/instances/${instanceId}/packages/sync`, {
    confirmKick: PKG_CONFIRM
  })
}

/** reloadconf：只重读配置文件，不重算包清单，**不踢人** */
export function reloadConf(instanceId: number) {
  return api.post<PackageActionResult>(`/instances/${instanceId}/packages/reloadconf`)
}

export function getServerStat(instanceId: number) {
  return api.get<string>(`/instances/${instanceId}/packages/stat`)
}

// ============ 服务器配置 ============

export interface ServerSettings {
  exists: boolean
  config: Record<string, any>
  path?: string
  note?: string
  error?: string
  raw?: string
}

export interface SettingsStatus {
  udp: UdpDetail
  console: ChannelStatus
  versionWarning: string
  portHint: string
}

export function getSettings(instanceId: number) {
  return api.get<ServerSettings>(`/instances/${instanceId}/settings`)
}

export function getSettingsStatus(instanceId: number) {
  return api.get<SettingsStatus>(`/instances/${instanceId}/settings/status`)
}

export function saveSettings(instanceId: number, config: Record<string, any>, reload = true) {
  return api.post<{
    applied: string[]
    path: string
    reloaded?: boolean
    reloadError?: string
    reloadOutput?: string
  }>(`/instances/${instanceId}/settings`, { config, reload })
}

// ============ 日志 ============

export interface LogResult {
  lines: number
  keyword?: string | null
  source: string
  content: string[]
  available: boolean
  error?: string
  hint?: string
  fileSize?: number | null
  rollover?: string
}

export interface LogEvent {
  type: string
  line: string
}

export function getLogs(instanceId: number, lines = 300, keyword?: string) {
  return api.get<LogResult>(`/instances/${instanceId}/logs`, { lines, keyword })
}

export function getContainerLogs(instanceId: number, lines = 300) {
  return api.get<LogResult>(`/instances/${instanceId}/logs/container`, { lines })
}

export function getLogFiles(instanceId: number) {
  return api.get<Array<{ name: string; size: number | null; lastModified: number | null }>>(
    `/instances/${instanceId}/logs/files`
  )
}

export function getLogEvents(instanceId: number, lines = 1000) {
  return api.get<LogEvent[]>(`/instances/${instanceId}/logs/events`, { lines })
}

export default api
