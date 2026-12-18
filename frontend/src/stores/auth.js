import { defineStore } from 'pinia'
import { authApi } from '@/api'
import { TOKEN_KEY } from '@/api/http'

/** 把 CRM 的 JWT 同步给同源的 chat-demo（DeepSeek 官方前端）。
    放的是 JWT，不是上游模型 key——key 只在服务端。 */
function syncChatToken(token) {
  if (!token) return
  try {
    localStorage.setItem('chat-demo:api-key', token)
    localStorage.setItem('mes_token', token)
  } catch {
    // 存储不可用时忽略
  }
}

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: localStorage.getItem(TOKEN_KEY) || '',
    userId: null,
    username: '',
    displayName: '',
    role: '',
    clientIds: [],
    mustChangePassword: false,
    avatarPath: null,
    loaded: false
  }),

  getters: {
    isLoggedIn: (s) => Boolean(s.token),
    isAdmin: (s) => s.role === 'ADMIN',
    /** 头像直链；没有头像返回空串，组件走首字母兜底 */
    avatarUrl: (s) => (s.avatarPath ? `/api/profile/avatar/${s.avatarPath}` : '')
  },

  actions: {
    async login(username, password) {
      const data = await authApi.login({ username, password })
      this.token = data.token
      this.username = data.username
      this.displayName = data.displayName
      this.role = data.role
      this.clientIds = data.clientIds || []
      this.mustChangePassword = data.mustChangePassword === true
      this.avatarPath = data.avatarPath || null
      this.loaded = true
      localStorage.setItem(TOKEN_KEY, data.token)
      syncChatToken(data.token)
    },

    /** DeepSeek chat-demo 从 localStorage['chat-demo:api-key'] 取凭证。
        在登录/恢复会话时同步写入，避免 iframe 打开时还没准备好。 */
    syncChatTokenNow() {
      syncChatToken(this.token)
    },

    async loadMe() {
      if (!this.token) return
      const data = await authApi.me()
      this.username = data.username
      this.displayName = data.displayName
      this.role = data.role
      this.clientIds = data.clientIds || []
      // 刷新后必须恢复「强制改密」标志，否则守卫会把新账号直接放进系统
      this.mustChangePassword = data.mustChangePassword === true
      this.avatarPath = data.avatarPath || null
      this.loaded = true
      syncChatToken(this.token)
    },

    logout() {
      this.token = ''
      this.username = ''
      this.displayName = ''
      this.role = ''
      this.clientIds = []
      this.loaded = false
      localStorage.removeItem(TOKEN_KEY)
    }
  }
})