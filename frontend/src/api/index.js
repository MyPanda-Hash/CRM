import http from './http'

export const authApi = {
  login: (payload) => http.post('/auth/login', payload),
  me: () => http.get('/auth/me'),
  changePassword: (oldPassword, newPassword) =>
    http.post('/auth/change-password', { oldPassword, newPassword })
}

export const clientApi = {
  list: (keyword) => http.get('/clients', { params: keyword ? { keyword } : {} }),
  get: (id) => http.get(`/clients/${id}`),
  create: (payload) => http.post('/clients', payload),
  update: (id, payload) => http.put(`/clients/${id}`, payload),
  remove: (id) => http.delete(`/clients/${id}`),
  restore: (id) => http.post(`/clients/${id}/restore`),
  // 永久删除：需回填客户名称或编号，服务端二次校验
  hardRemove: (id, confirm) => http.delete(`/clients/${id}/hard`, { params: { confirm } })
}

export const projectApi = {
  list: (clientId) => http.get('/projects', { params: clientId ? { clientId } : {} }),
  get: (id) => http.get(`/projects/${id}`),
  create: (payload) => http.post('/projects', payload),
  update: (id, payload) => http.put(`/projects/${id}`, payload),
  remove: (id) => http.delete(`/projects/${id}`),
  progress: (id, progress) => http.patch(`/projects/${id}/progress`, { progress }),
  stats: (id) => http.get(`/projects/${id}/stats`),
  statsByClient: (clientId) => http.get('/projects/stats', { params: { clientId } }),
  globalList: () => http.get('/projects/global')
}

export const userApi = {
  list: () => http.get('/users'),
  create: (payload) => http.post('/users', payload),
  regrant: (id, clientIds) => http.put(`/users/${id}/grants`, clientIds),
  changeRole: (id, role) => http.patch(`/users/${id}/role`, { role }),
  changeEnabled: (id, enabled) => http.patch(`/users/${id}/enabled`, { enabled }),
  resetPassword: (id, newPassword) => http.post(`/users/${id}/reset-password`, { newPassword }),
  unlock: (id) => http.post(`/users/${id}/unlock`),
  remove: (id) => http.delete(`/users/${id}`),
  audit: (limit = 100, username) => http.get('/users/audit', { params: { limit, ...(username ? { username } : {}) } }),
  auditSummary: () => http.get('/users/audit/summary')
}

export const requirementApi = {
  list: (clientId, params = {}) => http.get('/requirements', { params: { clientId, ...params } }),
  get: (id) => http.get(`/requirements/${id}`),
  board: (clientId) => http.get('/requirements/board', { params: { clientId } }),
  create: (payload) => http.post('/requirements', payload),
  update: (id, payload) => http.put(`/requirements/${id}`, payload),
  remove: (id) => http.delete(`/requirements/${id}`),
  aiQuestions: (id, focusNote) =>
    http.post(`/requirements/${id}/ai-questions`, focusNote ? { focusNote } : {}, { timeout: 120000 }),
  aiRefine: (id, payload) =>
    http.post(`/requirements/${id}/ai-refine`, payload, { timeout: 120000 }),
  applyRefine: (id, payload) =>
    http.post(`/requirements/${id}/apply-refine`, payload)
}

export const contractApi = {
  list: (clientId) => http.get('/contracts', { params: { clientId } }),
  create: (payload) => http.post('/contracts', payload),
  update: (id, payload) => http.put(`/contracts/${id}`, payload),
  remove: (id) => http.delete(`/contracts/${id}`)
}

export const repoApi = {
  list: (clientId) => http.get('/repos', { params: { clientId } }),
  get: (id) => http.get(`/repos/${id}`),
  create: (payload) => http.post('/repos', payload),
  update: (id, payload) => http.put(`/repos/${id}`, payload),
  remove: (id) => http.delete(`/repos/${id}`),
  // 拉取可能几十秒到几分钟，必须关掉 axios 的 20s 超时
  pull: (id) => http.post(`/repos/${id}/pull`, null, { timeout: 0 }),
  pullLogs: (id) => http.get(`/repos/${id}/pull-logs`),
  pullConfig: (id, payload) => http.post(`/repos/${id}/pull-config`, payload),
  credential: (id, authType, secret) =>
    http.post(`/repos/${id}/credential`, { authType, ...(secret ? { secret } : {}) }),
  clearCredential: (id) => http.delete(`/repos/${id}/credential`),
  sshKey: (id) => http.post(`/repos/${id}/ssh-key`)
}

export const codeApi = {
  sources: (clientId, kind) =>
    http.get('/code/sources', { params: { clientId, ...(kind ? { kind } : {}) } }),
  remove: (id) => http.delete(`/code/sources/${id}`),
  tree: (id, path) => http.get(`/code/sources/${id}/tree`, { params: path ? { path } : {} }),
  file: (id, path) => http.get(`/code/sources/${id}/file`, { params: { path } }),
  downloadUrl: (id, path) =>
    `/api/code/sources/${id}/download?path=${encodeURIComponent(path)}`,
  uploadZip: (formData, onProgress) =>
    http.post('/code/upload', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 0,
      onUploadProgress: onProgress
    }),
  uploadFiles: (formData, onProgress) =>
    http.post('/code/upload-files', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 0,
      onUploadProgress: onProgress
    })
}

export const documentApi = {
  list: (clientId, category) =>
    http.get('/documents', { params: { clientId, ...(category ? { category } : {}) } }),
  byProject: (projectId) => http.get('/documents/by-project', { params: { projectId } }),
  remove: (id) => http.delete(`/documents/${id}`),
  downloadUrl: (id) => `/api/documents/${id}/download`,
  upload: (formData, onProgress) =>
    http.post('/documents/upload', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
      onUploadProgress: onProgress
    })
}

export const profileApi = {
  me: () => http.get('/profile'),
  updateDisplayName: (displayName) => http.patch('/profile/display-name', { displayName }),
  uploadAvatar: (formData) =>
    http.post('/profile/avatar', formData, {
      headers: { 'Content-Type': 'multipart/form-data' }
    }),
  removeAvatar: () => http.delete('/profile/avatar'),
  avatarUrl: (filename) => `/api/profile/avatar/${filename}`
}

export const aiApi = {
  status: () => http.get('/ai/status'),
  analyzeClient: (clientId) => http.post(`/ai/analyze-client/${clientId}`),
  summarizeDocument: (documentId) => http.post(`/ai/summarize-document/${documentId}`),
  extractRequirements: (documentId) => http.post(`/ai/extract-requirements/${documentId}`),
  chat: (clientId, question) => http.post(`/ai/chat/${clientId}`, { question }),
  // 客户画像草稿：结构化 JSON，不落库
  profileDraft: (clientId) => http.post(`/ai/profile-draft/${clientId}`, null, { timeout: 180000 }),
  // 需求候选：从资料正文抽取，不落库
  suggestRequirements: (payload) => http.post('/ai/suggest-requirements', payload, { timeout: 180000 })
}

export const aiConfigApi = {
  state: () => http.get('/ai-config'),
  create: (payload) => http.post('/ai-config', payload),
  update: (id, payload) => http.put(`/ai-config/${id}`, payload),
  activate: (id) => http.post(`/ai-config/${id}/activate`),
  remove: (id) => http.delete(`/ai-config/${id}`),
  test: (payload) => http.post('/ai-config/test', payload, { timeout: 35000 }),
  models: (payload) => http.post('/ai-config/models', payload, { timeout: 30000 })
}

export const clientProfileApi = {
  current: (clientId) => http.get(`/clients/${clientId}/profile`),
  versions: (clientId) => http.get(`/clients/${clientId}/profile/versions`),
  save: (clientId, payload) => http.put(`/clients/${clientId}/profile`, payload)
}

export const clientNoteApi = {
  list: (clientId) => http.get(`/clients/${clientId}/notes`),
  create: (clientId, payload) => http.post(`/clients/${clientId}/notes`, payload),
  update: (clientId, noteId, payload) => http.put(`/clients/${clientId}/notes/${noteId}`, payload),
  remove: (clientId, noteId) => http.delete(`/clients/${clientId}/notes/${noteId}`)
}

export const requirementBatchApi = {
  create: (payload) => http.post('/requirements/batch', payload)
}

export const highlightApi = {
  list: (params) => http.get('/highlights', { params }),
  get: (id) => http.get(`/highlights/${id}`),
  create: (payload) => http.post('/highlights', payload),
  update: (id, payload) => http.put(`/highlights/${id}`, payload),
  remove: (id) => http.delete(`/highlights/${id}`),
  // 扫描任务：异步，前端轮询
  scanStart: (payload) => http.post('/code-scans', payload),
  scanGet: (id) => http.get(`/code-scans/${id}`),
  scans: (clientId) => http.get('/code-scans', { params: { clientId } }),
  assets: (id) => http.get(`/highlights/${id}/assets`),
  uploadAsset: (id, formData) =>
    http.post(`/highlights/${id}/assets`, formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 0
    }),
  removeAsset: (id, assetId) => http.delete(`/highlights/${id}/assets/${assetId}`),
  // 自动截图：后端调无头浏览器渲染页面，40 秒上限
  capture: (id, payload) => http.post(`/highlights/${id}/capture`, payload, { timeout: 120000 })
}

// Agent 开发资料：把库里条目转成 skills/<name>/SKILL.md 结构
export const agentDocApi = {
  // 单条：返回 markdown 全文，前端负责预览/复制/下载
  one: (id) => http.get('/highlights/' + id + '/agent-doc'),
  // 批量/整库导出：ids 为空即整库；format=zip|md|json
  kit: (params) => http.get('/highlights/agent-kit', { params, responseType: 'blob', timeout: 60000 }),
  // 一键落盘到本机技能目录（仅管理员）
  install: (ids) => http.post('/highlights/agent-kit/install', { ids }, { timeout: 60000 })
}

export const agentApi = {
  status: () => http.get('/agent/status'),
  chat: (clientId, question, history) =>
    http.post(`/agent/chat/${clientId}`, { question, history })
}

// 客户问题与需求收集工作台（文本 / 文档 / 语音补充 + AI 拆解归类）
export const intakeApi = {
  capabilities: () => http.get('/intake/capabilities'),
  list: (clientId) => http.get('/intake', { params: { clientId } }),
  get: (id) => http.get(`/intake/${id}`),
  create: (payload) => http.post('/intake', payload),
  update: (id, payload) => http.put(`/intake/${id}`, payload),
  remove: (id) => http.delete(`/intake/${id}`),
  uploadFile: (clientId, file) => {
    const fd = new FormData()
    fd.append('clientId', String(clientId))
    fd.append('file', file)
    return http.post('/intake/upload-file', fd, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 0
    })
  },
  transcribe: (clientId, file) => {
    const fd = new FormData()
    fd.append('clientId', String(clientId))
    fd.append('file', file)
    return http.post('/intake/transcribe', fd, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 180000
    })
  },
  analyze: (id) => http.post(`/intake/${id}/analyze`, null, { timeout: 180000 }),
  commit: (id, payload) => http.post(`/intake/${id}/commit`, payload)
}

// 方案模板管理（PMP 六大模块章节配置、客户交流版/内部交流版口径与默认报价条款）
export const proposalTemplateApi = {
  list: () => http.get('/proposal-templates'),
  get: (id) => http.get(`/proposal-templates/${id}`),
  create: (payload) => http.post('/proposal-templates', payload),
  update: (id, payload) => http.put(`/proposal-templates/${id}`, payload),
  clone: (id, name) => http.post(`/proposal-templates/${id}/clone`, name ? { name } : {}),
  remove: (id) => http.delete(`/proposal-templates/${id}`)
}

// AI 方案撰写、软硬件分列报价调整、双版本输出、PPT 同步、多版本管理与一键转合同草稿
export const proposalApi = {
  list: (clientId) => http.get('/proposals', { params: { clientId } }),
  get: (id) => http.get(`/proposals/${id}`),
  createManual: (clientId, payload = {}) => http.post('/proposals', payload, { params: { clientId } }),
  generate: (payload) => http.post('/proposals/generate', payload, { timeout: 240000 }),
  generateInternalSpec: (id) => http.post(`/proposals/${id}/generate-internal-spec`, null, { timeout: 180000 }),
  generatePpt: (id) => http.post(`/proposals/${id}/generate-ppt`, null, { timeout: 180000 }),
  generateMindmap: (id) => http.post(`/proposals/${id}/generate-mindmap`, null, { timeout: 180000 }),
  save: (id, payload) => http.put(`/proposals/${id}`, payload),
  cloneVersion: (id, title) => http.post(`/proposals/${id}/clone`, title ? { title } : {}),
  remove: (id) => http.delete(`/proposals/${id}`),
  createContract: (id, payload = {}) => http.post(`/proposals/${id}/create-contract`, payload),
  exportFile: (id, format = 'md', audience = 'client') =>
    http.get(`/proposals/${id}/export`, { params: { format, audience }, responseType: 'blob', timeout: 60000 })
}