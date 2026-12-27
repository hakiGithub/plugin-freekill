import { createRouter, createWebHistory, createWebHashHistory } from 'vue-router'
import type { RouteRecordRaw, Router } from 'vue-router'

/**
 * 路由表必须与后端 FreekillExtension.getMenus() 声明严格对齐（共享契约 §2.2），
 * 否则点击菜单白屏。
 *
 * 后端 UT `FreekillExtensionTest#frontendRoutesMatchMenus` 会直接解析本文件做交叉校验，
 * 改这里而不同步改 Java 会**让后端构建失败**——这是刻意的。
 *
 * | order | path       | title      |
 * |------:|------------|------------|
 * | 1     | /dashboard | 概览       |
 * | 10    | /console   | 控制台     |
 * | 20    | /players   | 玩家管理   |
 * | 30    | /rooms     | 房间       |
 * | 40    | /packages  | 拓展包     |
 * | 50    | /settings  | 服务器配置 |
 * | 60    | /logs      | 日志       |
 */
export const routes: RouteRecordRaw[] = [
  {
    path: '/',
    redirect: '/dashboard'
  },
  {
    path: '/dashboard',
    name: 'Dashboard',
    component: () => import('@/pages/Dashboard.vue'),
    meta: { title: '概览', icon: 'Odometer' }
  },
  {
    path: '/console',
    name: 'Console',
    component: () => import('@/pages/Console.vue'),
    meta: { title: '控制台', icon: 'Monitor' }
  },
  {
    path: '/players',
    name: 'Players',
    component: () => import('@/pages/Players.vue'),
    meta: { title: '玩家管理', icon: 'User' }
  },
  {
    path: '/rooms',
    name: 'Rooms',
    component: () => import('@/pages/Rooms.vue'),
    meta: { title: '房间', icon: 'Grid' }
  },
  {
    path: '/packages',
    name: 'Packages',
    component: () => import('@/pages/Packages.vue'),
    meta: { title: '拓展包', icon: 'Box' }
  },
  {
    path: '/settings',
    name: 'Settings',
    component: () => import('@/pages/Settings.vue'),
    meta: { title: '服务器配置', icon: 'Setting' }
  },
  {
    path: '/logs',
    name: 'Logs',
    component: () => import('@/pages/Logs.vue'),
    meta: { title: '日志', icon: 'Document' }
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'NotFound',
    component: () => import('@/pages/NotFound.vue'),
    meta: { title: '页面不存在' }
  }
]

/**
 * 创建路由实例
 * @param props Wujie 传入的 props；可能包含 route 指定初始路由
 */
export function createPluginRouter(props: Record<string, any> = {}): Router {
  const isWujie = typeof window !== 'undefined' && Boolean(window.__POWERED_BY_WUJIE__)

  const history = isWujie
    ? createWebHashHistory()
    : createWebHistory('/')

  const router = createRouter({ history, routes })

  const initialRoute = props?.route
  if (initialRoute && initialRoute !== '/') {
    router.replace(initialRoute).catch(() => {
      // 忽略重复导航错误
    })
  }

  return router
}

export default createPluginRouter()
