import axios from 'axios'

const http = axios.create({
  baseURL: '/api',
  timeout: 20000
})

// 登录态存在 localStorage，刷新不丢
export const TOKEN_KEY = 'crm_token'

http.interceptors.request.use((config) => {
  const token = localStorage.getItem(TOKEN_KEY)
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(
  (res) => {
    // 二进制下载（Agent 资料 zip/md/json 导出）不套 { success, data } 协议，
    // 原样返回给调用方，才能取到 blob 与 Content-Disposition 里的文件名
    if (res.config?.responseType === 'blob') return res
    const body = res.data
    // 后端统一 { success, data, message }
    if (body && body.success === false) {
      return Promise.reject(new Error(body.message || '请求失败'))
    }
    return body?.data
  },
  async (err) => {
    const status = err.response?.status
    if (status === 401 || status === 403) {
      // 403 可能是未登录也可能是无权；只有带 token 才判定为会话失效
      const token = localStorage.getItem(TOKEN_KEY)
      if (token && status === 401) {
        localStorage.removeItem(TOKEN_KEY)
        window.location.hash = '#/login'
      }
    }
    // 下载失败时后端仍回 JSON，但 responseType=blob 会把错误体包成 Blob，解开才有可用提示
    let data = err.response?.data
    if (data instanceof Blob) {
      try {
        data = JSON.parse(await data.text())
      } catch {
        data = null
      }
    }
    const msg = data?.message || err.message || '网络错误'
    return Promise.reject(new Error(msg))
  }
)

export default http
