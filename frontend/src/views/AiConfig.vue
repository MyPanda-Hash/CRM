<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiConfigApi } from '@/api'

const PRESETS = [
  {
    key: 'dashscope',
    label: '阿里云百炼',
    baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
    model: 'qwen-plus',
    desc: '通义千问 · OpenAI 兼容模式'
  },
  {
    key: 'opencode-go',
    label: 'OpenCode Go',
    baseUrl: 'https://opencode.ai/inference/go/v1',
    model: 'deepseek-v4.1-flash',
    desc: 'OpenCode Go 网关（自动带 x-opencode-session 头）'
  },
  {
    key: 'deepseek',
    label: 'DeepSeek',
    baseUrl: 'https://api.deepseek.com/v1',
    model: 'deepseek-chat',
    desc: 'DeepSeek 开放平台 · OpenAI 兼容'
  },
  {
    key: 'openai',
    label: 'OpenAI',
    baseUrl: 'https://api.openai.com/v1',
    model: 'gpt-4o-mini',
    desc: 'OpenAI 官方 API'
  },
  {
    key: 'moonshot',
    label: 'Kimi（Moonshot）',
    baseUrl: 'https://api.moonshot.cn/v1',
    model: 'moonshot-v1-8k',
    desc: '月之暗面 Kimi · OpenAI 兼容'
  },
  {
    key: 'zhipu',
    label: '智谱 GLM',
    baseUrl: 'https://open.bigmodel.cn/api/paas/v4',
    model: 'glm-4-flash',
    desc: '智谱开放平台 · OpenAI 兼容'
  }
]

const loading = ref(true)
const state = ref({ items: [], effective: {} })
const items = computed(() => state.value.items || [])
const effective = computed(() => state.value.effective || {})

const editing = ref(false)
const editId = ref(null)
const editKeyHint = ref('')
const tab = ref('provider')
const presetKey = ref('dashscope')
const form = reactive({
  name: '',
  baseUrl: '',
  model: '',
  timeoutSeconds: 120,
  apiKey: ''
})

const remoteModels = ref([])
const saving = ref(false)
const testing = ref(false)
const fetchingModels = ref(false)
const testResult = ref(null)

const currentPreset = computed(() => PRESETS.find((p) => p.key === presetKey.value) || PRESETS[0])
const modelOptions = computed(() => {
  const s = new Set(remoteModels.value)
  if (form.model) s.add(form.model)
  return Array.from(s)
})
const apiKeyPlaceholder = computed(() =>
  editId.value
    ? `已配置（${editKeyHint.value || '••••'}），留空保持不变`
    : '请输入 API Key'
)

function providerLabel(key) {
  const found = PRESETS.find((p) => p.key === key)
  if (found) return found.label
  return key === 'custom' ? '自定义 API' : key || '自定义 API'
}

function fmtTime(val) {
  if (!val) return '—'
  const d = new Date(val)
  if (Number.isNaN(d.getTime())) return String(val)
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

async function loadState() {
  loading.value = true
  try {
    state.value = await aiConfigApi.state()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function resetForm() {
  form.name = ''
  form.baseUrl = ''
  form.model = ''
  form.timeoutSeconds = 120
  form.apiKey = ''
  remoteModels.value = []
  testResult.value = null
  editKeyHint.value = ''
}

function applyPreset() {
  const p = currentPreset.value
  if (!p) return
  form.baseUrl = p.baseUrl
  form.model = p.model
  if (!form.name) form.name = `${p.label} · ${p.model}`
}

function startCreate() {
  editId.value = null
  resetForm()
  tab.value = 'provider'
  presetKey.value = PRESETS[0].key
  applyPreset()
  editing.value = true
}

function startEdit(item) {
  editId.value = item.id
  resetForm()
  editKeyHint.value = item.apiKeyHint || ''
  form.name = item.name || ''
  form.baseUrl = item.baseUrl || ''
  form.model = item.model || ''
  form.timeoutSeconds = item.timeoutSeconds || 120
  const matched = PRESETS.find((p) => p.key === item.provider)
  if (matched) {
    tab.value = 'provider'
    presetKey.value = matched.key
  } else {
    tab.value = 'custom'
  }
  editing.value = true
}

function cancelEdit() {
  editing.value = false
  editId.value = null
  testResult.value = null
}

function onTabChange(name) {
  if (name === 'provider' && !editId.value) {
    applyPreset()
  }
}

function buildSavePayload() {
  return {
    name: form.name.trim(),
    provider: tab.value === 'provider' ? presetKey.value : 'custom',
    baseUrl: form.baseUrl.trim(),
    model: form.model.trim(),
    timeoutSeconds: form.timeoutSeconds || 120,
    apiKey: form.apiKey.trim() || undefined
  }
}

function buildProbePayload() {
  return {
    id: editId.value || undefined,
    baseUrl: form.baseUrl.trim(),
    model: form.model.trim(),
    timeoutSeconds: form.timeoutSeconds || 120,
    apiKey: form.apiKey.trim() || undefined
  }
}

async function save() {
  if (!form.baseUrl || !form.baseUrl.trim()) {
    ElMessage.warning('请填写接口地址')
    return
  }
  if (!form.model || !form.model.trim()) {
    ElMessage.warning('请填写模型名称')
    return
  }
  saving.value = true
  try {
    state.value = editId.value
      ? await aiConfigApi.update(editId.value, buildSavePayload())
      : await aiConfigApi.create(buildSavePayload())
    ElMessage.success(editId.value ? '已保存' : '已添加')
    editing.value = false
    editId.value = null
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

async function testConnection() {
  if (!form.baseUrl || !form.model) {
    ElMessage.warning('请先填写接口地址和模型名称')
    return
  }
  testing.value = true
  try {
    testResult.value = await aiConfigApi.test(buildProbePayload())
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    testing.value = false
  }
}

async function fetchModels() {
  if (!form.baseUrl) {
    ElMessage.warning('请先填写接口地址')
    return
  }
  fetchingModels.value = true
  try {
    const res = await aiConfigApi.models(buildProbePayload())
    if (res.ok) {
      remoteModels.value = res.models || []
      ElMessage.success(res.message || '已获取可用模型')
    } else {
      ElMessage.warning(res.message || '获取可用模型失败')
    }
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    fetchingModels.value = false
  }
}

async function activate(item) {
  try {
    state.value = await aiConfigApi.activate(item.id)
    ElMessage.success(`已切换当前启用：${item.name}`)
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function remove(item) {
  try {
    await ElMessageBox.confirm(
      `确认删除模型配置「${item.name}」？${item.active ? '\n删除后若没有其它启用配置，将回退到环境变量默认值。' : ''}`,
      '删除模型配置',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    state.value = await aiConfigApi.remove(item.id)
    if (editId.value === item.id) cancelEdit()
    ElMessage.success('已删除')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

onMounted(loadState)
</script>

<template>
  <section class="ai-cfg-page">
    <div class="status-bar">
      <div class="chips">
        <span class="chip">当前生效 <b>{{ effective.name || '—' }}</b></span>
        <span class="chip">模型 <b>{{ effective.model || '—' }}</b></span>
        <span class="chip" :class="{ warn: !effective.apiKeyConfigured }">
          API Key <b>{{ effective.apiKeyConfigured ? effective.apiKeyHint : '未配置' }}</b>
        </span>
        <span class="chip">来源 <b>{{ effective.fromDb ? '页面配置' : '环境变量' }}</b></span>
      </div>
      <el-button type="primary" @click="startCreate">
        <el-icon><Plus /></el-icon> 添加模型配置
      </el-button>
    </div>

    <div class="section-head">
      <h3>已配置模型</h3>
      <span class="hint">可保存多套配置，选择一套当前启用；AI 对话、分析、需求收集与方案撰写统一使用它。</span>
    </div>

    <div v-if="items.length" v-loading="loading" class="config-list">
      <article
        v-for="s in items"
        :key="s.id"
        class="config-card"
        :class="{ active: s.active }"
      >
        <div class="card-main">
          <div class="card-title-row">
            <span class="dot" :class="{ on: s.active }" />
            <span class="card-name">{{ s.name }}</span>
            <span class="provider-tag">{{ providerLabel(s.provider) }}</span>
            <span v-if="s.active" class="active-badge">当前启用</span>
          </div>
          <div class="card-meta">
            <span class="k">模型</span>
            <span class="v mono">{{ s.model }}</span>
            <span class="k">接口</span>
            <span class="v mono url">{{ s.baseUrl }}</span>
          </div>
          <div class="card-meta sub">
            <span class="k">API Key</span>
            <span class="v mono">{{ s.apiKeyConfigured ? s.apiKeyHint : '未配置' }}</span>
            <span class="k">超时</span>
            <span class="v">{{ s.timeoutSeconds }} 秒</span>
            <template v-if="s.updatedAt">
              <span class="k">更新</span>
              <span class="v">{{ fmtTime(s.updatedAt) }}<template v-if="s.updatedBy"> · {{ s.updatedBy }}</template></span>
            </template>
          </div>
        </div>
        <div class="card-ops">
          <el-button size="small" @click="startEdit(s)">编辑</el-button>
          <el-button size="small" type="primary" :disabled="s.active" @click="activate(s)">
            {{ s.active ? '已启用' : '设为当前' }}
          </el-button>
          <el-button size="small" type="danger" plain @click="remove(s)">删除</el-button>
        </div>
      </article>
    </div>

    <div v-else class="empty-card">
      <p>还没有保存的模型配置，当前使用 <strong>环境变量默认值</strong>：<span class="mono">{{ effective.model || '—' }}</span></p>
      <p v-if="effective.baseUrl" class="hint">接口 {{ effective.baseUrl }}</p>
      <el-button type="primary" plain @click="startCreate">添加第一套模型配置</el-button>
    </div>

    <div v-if="editing" class="editor">
      <div class="editor-head">
        <h3>{{ editId ? '编辑模型配置' : '添加模型配置' }}</h3>
        <el-button text @click="cancelEdit">取消</el-button>
      </div>

      <el-tabs v-model="tab" class="provider-tabs" @tab-change="onTabChange">
        <el-tab-pane label="第三方模型提供商" name="provider">
          <p class="hint">从内置目录里选择 OpenAI 兼容的提供商，填入 API Key 即可使用。</p>
          <div class="preset-row">
            <span class="field-label">提供商</span>
            <el-select v-model="presetKey" style="width: 280px" @change="applyPreset">
              <el-option v-for="p in PRESETS" :key="p.key" :label="p.label" :value="p.key" />
            </el-select>
            <span class="hint">{{ currentPreset.desc }}</span>
          </div>
        </el-tab-pane>
        <el-tab-pane label="自定义模型 API" name="custom">
          <p class="hint">任意 OpenAI 兼容接口（例如本地模型、代理网关），填写 /v1 根地址即可。</p>
        </el-tab-pane>
      </el-tabs>

      <el-form label-position="top" class="cfg-form" @submit.prevent>
        <el-form-item label="配置名称">
          <el-input v-model="form.name" placeholder="留空自动生成，如 阿里云百炼 · qwen-plus" maxlength="120" />
        </el-form-item>

        <el-form-item label="接口地址 Base URL">
          <el-input v-model="form.baseUrl" placeholder="https://dashscope.aliyuncs.com/compatible-mode/v1" />
          <div class="hint">OpenAI 兼容根地址（通常以 /v1 结尾）；不要带 /chat/completions。</div>
        </el-form-item>

        <div class="form-row two">
          <el-form-item label="模型">
            <div class="model-row">
              <el-select
                v-model="form.model"
                filterable
                allow-create
                default-first-option
                placeholder="模型名称"
                style="flex: 1; min-width: 0"
              >
                <el-option v-for="m in modelOptions" :key="m" :label="m" :value="m" />
              </el-select>
              <el-button :loading="fetchingModels" @click="fetchModels">获取可用模型</el-button>
            </div>
          </el-form-item>

          <el-form-item label="超时（秒）">
            <el-input-number
              v-model="form.timeoutSeconds"
              :min="5"
              :max="600"
              controls-position="right"
              style="width: 150px"
            />
          </el-form-item>
        </div>

        <el-form-item label="API Key">
          <el-input
            v-model="form.apiKey"
            type="password"
            show-password
            :placeholder="apiKeyPlaceholder"
            autocomplete="new-password"
          />
          <div class="hint">Key 加密保存，页面不会回显明文；留空表示沿用已保存的 Key。</div>
        </el-form-item>
      </el-form>

      <div v-if="testResult" class="test-result" :class="testResult.ok ? 'ok' : 'bad'">
        <span class="tr-title">{{ testResult.ok ? '连接成功' : '连接失败' }}</span>
        <span>
          {{ testResult.message }}
          <template v-if="testResult.latencyMs != null"> · {{ testResult.latencyMs }} ms</template>
        </span>
      </div>

      <div class="editor-foot">
        <el-button :loading="testing" @click="testConnection">测试连接</el-button>
        <div class="spacer" />
        <el-button @click="cancelEdit">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.ai-cfg-page { max-width: 980px; margin: 0 auto; display: flex; flex-direction: column; gap: 16px; }
.status-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; background: var(--ant-bg-container); border: 1px solid var(--ant-border-secondary); border-radius: var(--radius); padding: 12px 16px; }
.chips { display: flex; flex-wrap: wrap; gap: 8px; }
.chip { font-size: 12.5px; color: var(--ant-text-secondary); background: var(--ant-bg-layout); border: 1px solid var(--ant-border-secondary); border-radius: 6px; padding: 4px 10px; }
.chip b { color: var(--ant-text); font-weight: 600; margin-left: 4px; }
.chip.warn { border-color: #ffd591; background: #fffbe6; color: #ad6800; }
.chip.warn b { color: #ad6800; }
.section-head { display: flex; align-items: baseline; gap: 12px; flex-wrap: wrap; }
.section-head h3 { margin: 0; font-size: 15px; font-weight: 600; color: var(--ant-text); }
.hint { font-size: 12.5px; color: var(--ant-text-tertiary); margin: 4px 0 0; }
.config-list { display: flex; flex-direction: column; gap: 10px; }
.config-card { display: flex; align-items: center; justify-content: space-between; gap: 14px; background: var(--ant-bg-container); border: 1px solid var(--ant-border-secondary); border-radius: var(--radius); padding: 14px 16px; transition: border-color 0.15s ease; }
.config-card.active { border-color: var(--ant-primary); box-shadow: 0 0 0 1px rgba(22, 119, 255, 0.12); }
.card-main { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 6px; }
.card-title-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.dot { width: 8px; height: 8px; border-radius: 50%; background: #d9d9d9; flex: none; }
.dot.on { background: #52c41a; box-shadow: 0 0 0 3px rgba(82, 196, 26, 0.18); }
.card-name { font-size: 14.5px; font-weight: 600; color: var(--ant-text); }
.provider-tag { font-size: 11.5px; color: var(--ant-text-secondary); background: var(--ant-bg-layout); border-radius: 4px; padding: 1px 7px; }
.active-badge { font-size: 11.5px; color: #0958d9; background: #e6f4ff; border: 1px solid #91caff; border-radius: 4px; padding: 1px 7px; font-weight: 500; }
.card-meta { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; font-size: 12.5px; color: var(--ant-text-secondary); }
.card-meta.sub { font-size: 12px; color: var(--ant-text-tertiary); }
.card-meta .k { color: var(--ant-text-tertiary); }
.card-meta .v { color: var(--ant-text); margin-right: 6px; }
.card-meta .url { word-break: break-all; }
.card-ops { display: flex; align-items: center; gap: 6px; flex: none; flex-wrap: wrap; }
.empty-card { background: var(--ant-bg-container); border: 1px dashed var(--ant-border); border-radius: var(--radius); padding: 28px 20px; text-align: center; }
.empty-card p { margin: 0 0 10px; font-size: 13.5px; color: var(--ant-text-secondary); }
.editor { background: var(--ant-bg-container); border: 1px solid var(--ant-border-secondary); border-radius: var(--radius); padding: 18px 20px; }
.editor-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px; }
.editor-head h3 { margin: 0; font-size: 15px; font-weight: 600; }
.preset-row { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin: 10px 0 6px; }
.field-label { font-size: 13px; color: var(--ant-text-secondary); }
.cfg-form { margin-top: 12px; }
.form-row.two { display: grid; grid-template-columns: minmax(0, 1fr) 170px; gap: 14px; }
.model-row { display: flex; gap: 8px; width: 100%; }
.test-result { display: flex; align-items: center; gap: 10px; padding: 10px 12px; border-radius: 6px; font-size: 13px; margin-bottom: 12px; }
.test-result.ok { background: #f6ffed; border: 1px solid #b7eb8f; color: #237804; }
.test-result.bad { background: #fff2f0; border: 1px solid #ffccc7; color: #a8071a; }
.tr-title { font-weight: 600; flex: none; }
.editor-foot { display: flex; align-items: center; gap: 8px; padding-top: 10px; border-top: 1px solid var(--ant-border-secondary); }
.spacer { flex: 1; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
@media (max-width: 768px) {
  .config-card { flex-direction: column; align-items: stretch; }
  .form-row.two { grid-template-columns: 1fr; }
}
</style>
