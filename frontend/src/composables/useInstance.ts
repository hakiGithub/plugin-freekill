/**
 * 实例上下文与轮询 composable
 */
import { ref, onMounted, onUnmounted, computed, type Ref } from 'vue'
import { useRoute } from 'vue-router'
import { usePluginStore } from '@/stores/plugin'

/**
 * 解析当前实例 ID：Wujie store 优先，dev 模式回退 ?instanceId= 查询参数
 */
export function useInstanceId(): Ref<number | null> {
  const store = usePluginStore()
  const route = useRoute()

  return computed<number | null>(() => {
    if (store.instanceId !== null) {
      return store.instanceId
    }
    const fromQuery = Number(route.query.instanceId)
    return Number.isNaN(fromQuery) || fromQuery <= 0 ? null : fromQuery
  })
}

/**
 * 定时轮询：立即执行一次，组件卸载自动停止
 */
export function usePolling(fn: () => void | Promise<void>, intervalMs = 3000, enabled?: Ref<boolean>) {
  const active = ref(false)
  let timer: ReturnType<typeof setInterval> | null = null

  function start(): void {
    if (timer) return
    active.value = true
    void fn()
    timer = setInterval(() => {
      if (enabled === undefined || enabled.value) {
        void fn()
      }
    }, intervalMs)
  }

  function stop(): void {
    if (timer) {
      clearInterval(timer)
      timer = null
    }
    active.value = false
  }

  onMounted(start)
  onUnmounted(stop)

  return { start, stop, active }
}

/** 时间戳格式化 */
export function formatTime(ts?: number | null): string {
  if (!ts) return '-'
  try {
    return new Date(ts).toLocaleString('zh-CN', { hour12: false })
  } catch {
    return String(ts)
  }
}
