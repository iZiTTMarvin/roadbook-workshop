import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from './stores/auth'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', component: () => import('./views/LoginView.vue') },
    { path: '/', component: () => import('./views/WorkspaceView.vue'), meta: { auth: true } },
    { path: '/history', component: () => import('./views/HistoryView.vue'), meta: { auth: true } },
    { path: '/favorites', component: () => import('./views/FavoritesView.vue'), meta: { auth: true } },
    { path: '/preference', component: () => import('./views/PreferenceView.vue'), meta: { auth: true } },
    { path: '/admin', component: () => import('./views/AdminView.vue'), meta: { auth: true, admin: true } },
  ],
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  if (to.path === '/login') {
    return true
  }
  if (to.meta.auth && !auth.token) {
    return '/login'
  }
  if (auth.token && !auth.profile) {
    try {
      await auth.fetchMe()
    } catch {
      auth.clearAuth()
      return '/login'
    }
  }
  if (to.meta.admin && auth.profile?.role !== 'ADMIN') {
    return '/'
  }
  return true
})

export default router
