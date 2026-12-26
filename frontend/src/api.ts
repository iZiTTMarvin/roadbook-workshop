import axios from 'axios'
import { ElMessage } from 'element-plus'
import router from './router'
import { useAuthStore } from './stores/auth'

const http = axios.create({ baseURL: '/api', timeout: 30000 })

http.interceptors.request.use((config) => {
  const token = localStorage.getItem('token')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(
  async (res) => {
    if (res.config.responseType === 'blob') {
      const blob = res.data as Blob
      if (blob && blob.type && blob.type.includes('application/json')) {
        const text = await blob.text()
        let msg = '导出失败'
        try {
          msg = JSON.parse(text)?.message || msg
        } catch {
          /* ignore */
        }
        ElMessage.error(msg)
        return Promise.reject(new Error(msg))
      }
      return blob
    }
    const body = res.data
    if (body && typeof body.code === 'number' && body.code !== 0) {
      ElMessage.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message))
    }
    return body.data
  },
  async (err) => {
    let message = err.response?.data?.message || err.message || '网络错误'
    if (err.response?.data instanceof Blob && err.response.data.type?.includes('application/json')) {
      try {
        const parsed = JSON.parse(await err.response.data.text())
        if (parsed?.message) message = parsed.message
      } catch {
        /* ignore */
      }
    }
    const status = err.response?.status
    if (status === 401 || (status === 403 && String(message).includes('停用'))) {
      const auth = useAuthStore()
      auth.clearAuth()
      if (router.currentRoute.value.path !== '/login') {
        router.replace('/login')
      }
    }
    ElMessage.error(message)
    return Promise.reject(err)
  },
)

export const api = {
  login: (payload: { username: string; password: string }) => http.post('/auth/login', payload),
  register: (payload: { username: string; password: string; nickname?: string }) => http.post('/auth/register', payload),
  logout: () => http.post('/auth/logout'),
  me: () => http.get('/me'),
  savePreference: (payload: unknown) => http.put('/me/preference', payload),
  favorites: () => http.get('/me/favorites'),
  addFavorite: (payload: unknown) => http.post('/me/favorites', payload),
  removeFavorite: (id: number) => http.delete(`/me/favorites/${id}`),
  createTrip: (payload: unknown) => http.post('/trips', payload),
  myTrips: () => http.get('/trips'),
  tripDetail: (taskId: string) => http.get(`/trips/${taskId}`),
  deleteTrip: (taskId: string) => http.delete(`/trips/${taskId}`),
  versions: (taskId: string) => http.get(`/trips/${taskId}/versions`),
  items: (taskId: string, version: number) => http.get(`/trips/${taskId}/items`, { params: { version } }),
  turns: (taskId: string) => http.get(`/trips/${taskId}/turns`),
  patchTrip: (taskId: string, content: string) => http.post(`/trips/${taskId}/messages`, { content }),
  exportMd: (taskId: string, version?: number) =>
    http.get(`/trips/${taskId}/export.md`, { params: version ? { version } : {}, responseType: 'blob' }),
  exportHtml: (taskId: string, version?: number) =>
    http.get(`/trips/${taskId}/export.html`, { params: version ? { version } : {}, responseType: 'blob' }),
  metaAmap: () => http.get('/meta/amap'),
  adminUsers: () => http.get('/admin/users'),
  adminTasks: () => http.get('/admin/tasks'),
  adminGuides: (city?: string) => http.get('/admin/guides', { params: city ? { city } : {} }),
  saveGuide: (payload: unknown) => http.post('/admin/guides', payload),
  deleteGuide: (id: number) => http.delete(`/admin/guides/${id}`),
  refreshCache: () => http.post('/admin/guides/cache/refresh'),
  traces: (params?: { taskId?: string; agentName?: string; status?: string }) =>
    http.get('/admin/traces', { params: params || {} }),
  quota: () => http.get('/admin/quota'),
  adminMetrics: () => http.get('/admin/metrics'),
  toggleUser: (id: number, status: number) => http.put(`/admin/users/${id}/status`, { status }),
}

export default http
