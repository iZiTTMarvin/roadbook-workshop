<template>
  <router-view v-if="route.path === '/login'" />

  <div v-else class="app-shell">
    <AppSidebar />
    <div class="app-main-col">
      <template v-if="route.path === '/'">
        <router-view />
      </template>
      <template v-else>
        <header class="page-topbar">
          <div class="page-topbar-left">
            <button class="icon-btn" type="button" :title="collapsed ? '展开侧边栏' : '收起侧边栏'" @click="toggleCollapsed">
              <AppIcon name="sidebar" :size="17" />
            </button>
            <h1 class="page-topbar-title">{{ pageTitle }}</h1>
            <button
              v-if="anyRunning"
              class="running-pill"
              type="button"
              title="有行程正在后台编排，点击返回查看"
              @click="router.push({ path: '/', query: runningTaskId ? { taskId: runningTaskId } : {} })"
            >
              <span class="running-dot"></span>有行程正在编排
            </button>
          </div>
          <div v-if="collapsed" class="page-topbar-right">
            <AccountControl compact />
          </div>
        </header>
        <main class="page-scroll">
          <router-view />
        </main>
      </template>
    </div>

    <DiffDialog />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppSidebar from './components/AppSidebar.vue'
import AccountControl from './components/AccountControl.vue'
import AppIcon from './components/AppIcon.vue'
import DiffDialog from './components/canvas/DiffDialog.vue'
import { useAuthStore } from './stores/auth'
import { useWorkspaceStore } from './stores/workspace'
import { useSidebar } from './composables/useSidebar'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const store = useWorkspaceStore()
const { collapsed, toggleCollapsed } = useSidebar()

const TITLES: Record<string, string> = {
  '/history': '历史行程（表格视图）',
  '/favorites': '收藏景点',
  '/preference': '出行偏好画像',
  '/admin': '运维后台与实验监控',
}
const pageTitle = computed(() => TITLES[route.path] || '路书工坊')

const anyRunning = computed(() =>
  Object.values(store.sessions).some((s) => s.turns.some((t) => t.status === 'running')),
)
const runningTaskId = computed(() => {
  const entry = Object.entries(store.sessions).find(([, s]) => s.turns.some((t) => t.status === 'running'))
  return entry?.[0] || store.activeTaskId || ''
})

watch(
  () => route.path,
  (p) => {
    if (p !== '/login' && auth.token) store.loadTrips()
  },
  { immediate: true },
)

onMounted(() => {
  if (auth.token && route.path !== '/login') {
    store.loadFavorites()
    store.loadRuntimeMeta()
  }
})
</script>
