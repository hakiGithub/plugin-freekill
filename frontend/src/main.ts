import { createApp, type App as VueApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import 'element-plus/dist/index.css'
import 'element-plus/theme-chalk/dark/css-vars.css'

import App from './App.vue'
import { createPluginRouter } from './router'
import { usePluginStore } from './stores/plugin'
import { detectMode } from './utils/runtime'
import './styles/index.scss'

// 暗色单主题（ADR-0007）：与宿主主应用保持一致，无明暗切换
document.documentElement.classList.add('dark')

let app: VueApp<Element> | null = null
let pluginStore: ReturnType<typeof usePluginStore> | null = null

function render(props: Record<string, any> = {}): void {
  if (app) {
    destroyApp()
  }

  app = createApp(App)
  for (const [key, component] of Object.entries(ElementPlusIconsVue)) {
    app.component(key, component)
  }

  const pinia = createPinia()
  app.use(pinia)
  pluginStore = usePluginStore()

  const mode = detectMode(props)
  if (mode === 'wujie') {
    pluginStore.initSDK()
    pluginStore.syncFromWujieProps()
  }

  app.use(createPluginRouter(props))
  app.use(ElementPlus)

  const container = props.container
    ? (typeof props.container === 'string'
        ? document.querySelector(props.container)
        : props.container)
    : document.getElementById('app')

  if (!container) {
    throw new Error('[FreeKill Plugin] 找不到挂载容器')
  }
  app.mount(container)
}

function destroyApp(): void {
  pluginStore?.destroySDK()
  pluginStore = null
  app?.unmount()
  app = null
}

const bootstrap = async (): Promise<void> => {
  console.log('[FreeKill Plugin] Wujie bootstrap')
}

const mount = async (props: Record<string, any> = {}): Promise<void> => {
  render(props)
}

const unmount = async (): Promise<void> => {
  destroyApp()
}

export { bootstrap, mount, unmount }

if (window.__POWERED_BY_WUJIE__) {
  window.__WUJIE_MOUNT = () => mount(window.$wujie?.props || {})
  window.__WUJIE_UNMOUNT = () => unmount()
} else {
  render()
}
