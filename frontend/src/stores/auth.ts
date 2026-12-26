import { defineStore } from 'pinia'
import { api } from '../api'

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: localStorage.getItem('token') || '',
    profile: null as any,
  }),
  getters: {
    isAdmin: (s) => s.profile?.role === 'ADMIN',
    loggedIn: (s) => !!s.token,
  },
  actions: {
    clearAuth() {
      this.token = ''
      this.profile = null
      localStorage.removeItem('token')
    },
    async login(username: string, password: string) {
      const data: any = await api.login({ username, password })
      this.token = data.token
      localStorage.setItem('token', data.token)
      await this.fetchMe()
    },
    async register(username: string, password: string, nickname?: string) {
      const data: any = await api.register({ username, password, nickname })
      this.token = data.token
      localStorage.setItem('token', data.token)
      await this.fetchMe()
    },
    async fetchMe() {
      this.profile = await api.me()
    },
    async logout() {
      try {
        await api.logout()
      } catch {
        /* ignore */
      }
      this.clearAuth()
    },
  },
})
