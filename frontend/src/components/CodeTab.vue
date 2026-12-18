<script setup>
import { ref, reactive, computed, onMounted, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { repoApi, codeApi } from '../api'
import { TOKEN_KEY } from '../api/http'

const props = defineProps({
  clientId: { type: Number, required: true },
  repos: { type: Array, default: () => [] }
})
const emit = defineEmits(['add', 'edit', 'changed'])

// ===== 分区一：仓库拉取的镜像登记 =====
const pulledSources = ref([])
// ===== 分区二：本地上传 =====
const uploaded = ref([])
const loadingUploaded = ref(false)
const uploading = ref(false)
const uploadProgress = ref(0)
const uploadName = ref('')
const pulling = reactive({})

const sourcedByRepo = computed(() => {
  const map = {}
  for (const s of pulledSources.value) {
    if (s.repoId) map[s.repoId] = s
  }
  return map
})

async function loadSources() {
  loadingUploaded.value = true
  try {
    const [pulled, up] = await Promise.all([
      codeApi.sources(props.clientId, 'PULLED'),
      codeApi.sources(props.clientId, 'UPLOADED')
    ])
    pulledSources.value = pulled || []
    uploaded.value = up || []
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loadingUploaded.value = false
  }
}

onMounted(loadSources)
watch(() => props.repos, loadSources, { deep: false })

// ===== 拉取 =====
function authLabel(r) {
  if (r.authType === 'PAT') return r.credentialHint ? `PAT ${r.credentialHint}` : 'PAT 未填'
  if (r.authType === 'SSH') return 'SSH Deploy Key'
  return '公开仓库'
}

function statusTone(r) {
  if (r.lastPullStatus === 'OK') return 'ok'
  if (r.lastPullStatus === 'FAIL') return 'bad'
  if (r.lastPullStatus === 'RUNNING') return 'run'
  return 'idle'
}

function statusText(r) {
  if (r.lastPullStatus === 'RUNNING') return '拉取中…'
  if (r.lastPullStatus === 'OK') return '上次同步成功'
  if (r.lastPullStatus === 'FAIL') return '上次同步失败'
  return '尚未拉取'
}

/**
 * 拉取是异步的：接口立即返回，之后轮询仓库状态。
 * 大仓库首次 clone 可能几分钟，不能用同步请求（Cloudflare 100 秒就会切断）。
 */
async function pull(repo) {
  if (pulling[repo.id]) return
  pulling[repo.id] = true
  try {
    await repoApi.pull(repo.id)
    ElMessage.info('已开始拉取，完成后会自动刷新')
    let finished = false
    for (let i = 0; i < 300 && !finished; i++) {
      await new Promise((r) => setTimeout(r, 2000))
      let fresh
      try {
        fresh = await repoApi.get(repo.id)
      } catch {
        continue
      }
      if (fresh && fresh.lastPullStatus && fresh.lastPullStatus !== 'RUNNING') {
        finished = true
        if (fresh.lastPullStatus === 'OK') {
          const sha = fresh.lastCommit ? ` @ ${fresh.lastCommit.slice(0, 8)}` : ''
          ElMessage.success(`${fresh.lastPullMessage || '拉取完成'}${sha}`)
        } else {
          ElMessage({ type: 'error', message: fresh.lastPullMessage || '拉取失败', duration: 8000 })
        }
      }
    }
    if (!finished) {
      ElMessage.warning('拉取仍在后台进行，稍后回到本页即可看到结果')
    }
    emit('changed')
    await loadSources()
  } catch (e) {
    ElMessage({ type: 'error', message: e.message, duration: 6000 })
  } finally {
    pulling[repo.id] = false
  }
}

async function toggleSchedule(repo) {
  try {
    await repoApi.pullConfig(repo.id, { pullEnabled: !repo.pullEnabled })
    ElMessage.success(repo.pullEnabled ? '已关闭定时拉取' : '已开启定时拉取')
    emit('changed')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function changeInterval(repo, hours) {
  try {
    await repoApi.pullConfig(repo.id, { pullIntervalHours: hours })
    emit('changed')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ===== 凭据 =====
const cred = reactive({
  open: false, repo: null, authType: 'NONE', secret: '', publicKey: '', busy: false
})

function openCred(repo) {
  cred.repo = repo
  cred.authType = repo.authType || 'NONE'
  cred.secret = ''
  cred.publicKey = repo.sshPublicKey || ''
  cred.open = true
}

async function generateKey() {
  cred.busy = true
  try {
    const r = await repoApi.sshKey(cred.repo.id)
    cred.publicKey = r.sshPublicKey || ''
    cred.authType = 'SSH'
    ElMessage.success('已生成 SSH 密钥，请把公钥贴到仓库的 Deploy keys')
    emit('changed')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    cred.busy = false
  }
}

async function copyPublicKey() {
  try {
    await navigator.clipboard.writeText(cred.publicKey)
    ElMessage.success('公钥已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选中复制')
  }
}

async function saveCred() {
  if (cred.authType === 'PAT' && !cred.secret && !cred.repo.credentialHint) {
    ElMessage.warning('请填写访问令牌')
    return
  }
  cred.busy = true
  try {
    await repoApi.credential(cred.repo.id, cred.authType, cred.secret)
    ElMessage.success('认证配置已保存')
    cred.open = false
    emit('changed')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    cred.busy = false
  }
}

async function clearCred() {
  try {
    await ElMessageBox.confirm('清除后该仓库需要重新配置凭据才能拉取私密仓库。', '清除凭据', {
      type: 'warning', confirmButtonText: '清除', cancelButtonText: '取消'
    })
  } catch { return }
  try {
    await repoApi.clearCredential(cred.repo.id)
    cred.authType = 'NONE'
    cred.secret = ''
    cred.publicKey = ''
    ElMessage.success('凭据已清除')
    emit('changed')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ===== 上传 =====
const zipInput = ref(null)
const folderInput = ref(null)

function pickZip() { zipInput.value?.click() }
function pickFolder() { folderInput.value?.click() }

function onProgress(evt) {
  if (evt.total) uploadProgress.value = Math.round((evt.loaded / evt.total) * 100)
}

async function onZipChange(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file) return
  const fd = new FormData()
  fd.append('clientId', props.clientId)
  if (uploadName.value.trim()) fd.append('name', uploadName.value.trim())
  fd.append('file', file)
  uploading.value = true
  uploadProgress.value = 0
  try {
    const src = await codeApi.uploadZip(fd, onProgress)
    ElMessage.success(`上传完成：${src.name}（${src.fileCount} 个文件）`)
    uploadName.value = ''
    await loadSources()
  } catch (err) {
    ElMessage({ type: 'error', message: err.message, duration: 6000 })
  } finally {
    uploading.value = false
    uploadProgress.value = 0
  }
}

async function onFolderChange(e) {
  const files = Array.from(e.target.files || [])
  e.target.value = ''
  if (!files.length) return
  if (files.length > 20000) {
    ElMessage.error('文件过多（上限 20000），请改用 zip 上传')
    return
  }
  const fd = new FormData()
  fd.append('clientId', props.clientId)
  if (uploadName.value.trim()) fd.append('name', uploadName.value.trim())
  for (const f of files) {
    fd.append('files', f)
    fd.append('paths', f.webkitRelativePath || f.name)
  }
  uploading.value = true
  uploadProgress.value = 0
  try {
    const src = await codeApi.uploadFiles(fd, onProgress)
    ElMessage.success(`上传完成：${src.name}（${src.fileCount} 个文件）`)
    uploadName.value = ''
    await loadSources()
  } catch (err) {
    ElMessage({ type: 'error', message: err.message, duration: 6000 })
  } finally {
    uploading.value = false
    uploadProgress.value = 0
  }
}

async function removeUpload(src) {
  try {
    await ElMessageBox.confirm(`删除「${src.name}」及其 ${src.fileCount ?? 0} 个文件？`, '删除本地上传', {
      type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消'
    })
  } catch { return }
  try {
    await codeApi.remove(src.id)
    ElMessage.success('已删除')
    await loadSources()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ===== 代码浏览 =====
const browser = reactive({
  open: false, source: null, path: '', nodes: [], loading: false, file: null, fileLoading: false
})

function openBrowser(src) {
  browser.source = src
  browser.path = ''
  browser.nodes = []
  browser.file = null
  browser.open = true
  loadTree('')
}

async function loadTree(path) {
  browser.loading = true
  browser.path = path || ''
  browser.file = null
  try {
    browser.nodes = await codeApi.tree(browser.source.id, browser.path)
  } catch (e) {
    ElMessage.error(e.message)
    browser.nodes = []
  } finally {
    browser.loading = false
  }
}

function enterDir(node) {
  if (!node.dir) return
  loadTree(node.path)
}

function goUp() {
  const parts = browser.path.split('/').filter(Boolean)
  parts.pop()
  loadTree(parts.join('/'))
}

async function openFile(node) {
  if (node.dir) { enterDir(node); return }
  browser.fileLoading = true
  try {
    browser.file = await codeApi.file(browser.source.id, node.path)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    browser.fileLoading = false
  }
}

async function downloadFile(node) {
  try {
    const resp = await fetch(codeApi.downloadUrl(browser.source.id, node.path), {
      headers: { Authorization: `Bearer ${localStorage.getItem(TOKEN_KEY)}` }
    })
    if (!resp.ok) throw new Error(`下载失败（${resp.status}）`)
    const blob = await resp.blob()
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = node.name
    document.body.appendChild(a)
    a.click()
    document.body.removeChild(a)
    setTimeout(() => URL.revokeObjectURL(url), 2000)
  } catch (e) {
    ElMessage.error(e.message)
  }
}

const breadcrumb = computed(() => {
  const parts = browser.path.split('/').filter(Boolean)
  return parts.map((p, i) => ({ name: p, path: parts.slice(0, i + 1).join('/') }))
})

function fmtSize(b) {
  if (b == null) return '—'
  if (b < 1024) return b + ' B'
  if (b < 1024 * 1024) return (b / 1024).toFixed(1) + ' KB'
  return (b / 1024 / 1024).toFixed(1) + ' MB'
}

function fmtTime(v) {
  if (!v) return '—'
  const d = new Date(v)
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function fileIcon(node) {
  if (node.dir) return 'Folder'
  return 'Document'
}
</script>

<template>
  <div class="code-tab">
    <!-- ================= 分区一：仓库拉取 ================= -->
    <section class="zone">
      <header class="zone-head">
        <div class="zone-title">
          <span class="zone-dot pulled" />
          <h3>仓库拉取</h3>
          <span class="zone-sub">定时同步到本地 <code>pulled</code> 分区</span>
        </div>
        <el-button type="primary" @click="emit('add')">
          <el-icon><Plus /></el-icon> 添加仓库
        </el-button>
      </header>

      <div v-if="repos.length" class="repo-list">
        <article v-for="r in repos" :key="r.id" class="repo-card" :class="statusTone(r)">
          <div class="repo-top">
            <el-icon class="repo-icon"><Link /></el-icon>
            <span class="repo-name">{{ r.name }}</span>
            <el-tag size="small" :type="r.lastPullStatus === 'FAIL' ? 'danger' : (r.lastPullStatus === 'OK' ? 'success' : 'info')">
              {{ statusText(r) }}
            </el-tag>
            <span class="spacer" />
            <el-button text size="small" @click="emit('edit', r)">编辑</el-button>
            <el-button text size="small" @click="openCred(r)">
              <el-icon><Key /></el-icon> 认证
            </el-button>
          </div>

          <dl class="kv">
            <dt>分支</dt><dd class="mono">{{ r.defaultBranch || 'main' }}</dd>
            <dt>拉取</dt>
            <dd>
              {{ r.shallowClone ? '浅克隆（仅最新快照）' : '完整历史镜像' }}
            </dd>
            <dt>技术栈</dt><dd>{{ r.techStack || '—' }}</dd>
            <dt>认证</dt><dd>{{ authLabel(r) }}</dd>
            <dt>地址</dt>
            <dd class="ellipsis">
              <a v-if="r.repoUrl" :href="r.repoUrl" target="_blank" rel="noopener">{{ r.repoUrl }}</a>
              <span v-else>—</span>
            </dd>
            <dt>上次同步</dt><dd>{{ fmtTime(r.lastPullAt) }}</dd>
          </dl>

          <p v-if="r.lastPullMessage" class="repo-msg" :class="statusTone(r)">{{ r.lastPullMessage }}</p>

          <div class="repo-actions">
            <el-button
              type="primary"
              size="small"
              :loading="pulling[r.id]"
              :disabled="!r.repoUrl"
              @click="pull(r)"
            >
              <el-icon><Refresh /></el-icon> {{ pulling[r.id] ? '拉取中…' : '立即拉取' }}
            </el-button>

            <span class="sched">
              <el-switch
                :model-value="!!r.pullEnabled"
                size="small"
                @change="toggleSchedule(r)"
              />
              <span class="muted small">{{ r.pullEnabled ? '定时拉取' : '仅手动' }}</span>
            </span>
            <el-select
              v-if="r.pullEnabled"
              :model-value="r.pullIntervalHours || 24"
              size="small"
              style="width: 108px"
              @change="(v) => changeInterval(r, v)"
            >
              <el-option :value="6" label="每 6 小时" />
              <el-option :value="12" label="每 12 小时" />
              <el-option :value="24" label="每天" />
              <el-option :value="168" label="每周" />
            </el-select>

            <span class="spacer" />
            <el-button
              v-if="sourcedByRepo[r.id]"
              size="small"
              @click="openBrowser(sourcedByRepo[r.id])"
            >
              <el-icon><View /></el-icon> 浏览代码
              <span class="muted">（{{ sourcedByRepo[r.id].fileCount ?? 0 }} 个文件）</span>
            </el-button>
            <span v-else class="muted small">拉取后可在此浏览</span>
          </div>
        </article>
      </div>

      <el-empty v-else description="还没有关联代码仓库" :image-size="70">
        <el-button type="primary" @click="emit('add')">添加仓库</el-button>
      </el-empty>
    </section>

    <!-- ================= 分区二：本地上传 ================= -->
    <section class="zone">
      <header class="zone-head">
        <div class="zone-title">
          <span class="zone-dot uploaded" />
          <h3>本地上传</h3>
          <span class="zone-sub">存到本地 <code>uploaded</code> 分区，与拉取内容互不覆盖</span>
        </div>
      </header>

      <div class="upload-bar">
        <el-input
          v-model="uploadName"
          placeholder="给这批代码起个名字（可留空，默认用压缩包名）"
          clearable
          style="max-width: 360px"
        />
        <el-button type="primary" :loading="uploading" @click="pickZip">
          <el-icon><Upload /></el-icon> 上传 zip
        </el-button>
        <el-button :loading="uploading" @click="pickFolder">
          <el-icon><FolderOpened /></el-icon> 上传文件夹
        </el-button>
        <input ref="zipInput" type="file" accept=".zip" hidden @change="onZipChange" />
        <input ref="folderInput" type="file" webkitdirectory directory multiple hidden @change="onFolderChange" />
      </div>

      <el-progress
        v-if="uploading && uploadProgress > 0"
        :percentage="uploadProgress"
        :stroke-width="6"
        style="margin-bottom: 12px"
      />

      <div v-if="uploaded.length" class="upload-list">
        <article v-for="s in uploaded" :key="s.id" class="upload-item">
          <el-icon class="repo-icon"><FolderOpened /></el-icon>
          <div class="upload-meta">
            <span class="strong">{{ s.name }}</span>
            <span class="muted small">
              {{ s.fileCount ?? 0 }} 个文件 · {{ fmtSize(s.totalBytes) }} · {{ fmtTime(s.createdAt) }}
            </span>
          </div>
          <span class="spacer" />
          <el-button size="small" @click="openBrowser(s)"><el-icon><View /></el-icon> 浏览</el-button>
          <el-button size="small" type="danger" plain @click="removeUpload(s)">
            <el-icon><Delete /></el-icon>
          </el-button>
        </article>
      </div>
      <el-empty
        v-else-if="!loadingUploaded"
        description="还没有上传过本地代码，zip 或整个文件夹都可以"
        :image-size="70"
      />
    </section>

    <!-- ================= 代码浏览抽屉 ================= -->
    <el-drawer v-model="browser.open" size="72%" :destroy-on-close="false">
      <template #header>
        <div class="drawer-head">
          <el-icon><FolderOpened /></el-icon>
          <span class="strong">{{ browser.source?.name }}</span>
          <el-tag size="small" type="info">
            {{ browser.source?.kind === 'PULLED' ? '仓库镜像' : '本地上传' }}
          </el-tag>
          <span v-if="browser.source?.commitSha" class="muted small mono">
            {{ browser.source.commitSha.slice(0, 8) }}
          </span>
        </div>
      </template>

      <div class="browser">
        <div class="crumb-bar">
          <el-button size="small" text :disabled="!browser.path" @click="goUp">
            <el-icon><Back /></el-icon> 上一级
          </el-button>
          <el-breadcrumb separator="/">
            <el-breadcrumb-item>
              <a @click.prevent="loadTree('')">{{ browser.source?.name }}</a>
            </el-breadcrumb-item>
            <el-breadcrumb-item v-for="c in breadcrumb" :key="c.path">
              <a @click.prevent="loadTree(c.path)">{{ c.name }}</a>
            </el-breadcrumb-item>
          </el-breadcrumb>
        </div>

        <div class="browser-body">
          <div class="file-list" v-loading="browser.loading">
            <div
              v-for="n in browser.nodes"
              :key="n.path"
              class="file-row"
              :class="{ active: browser.file?.path === n.path }"
              @click="openFile(n)"
            >
              <el-icon class="file-icon" :class="{ dir: n.dir }"><component :is="fileIcon(n)" /></el-icon>
              <span class="file-name">{{ n.name }}</span>
              <span class="spacer" />
              <span class="muted small mono">{{ n.dir ? '' : fmtSize(n.size) }}</span>
            </div>
            <el-empty v-if="!browser.nodes.length && !browser.loading" description="空目录" :image-size="50" />
          </div>

          <div class="file-view" v-loading="browser.fileLoading">
            <template v-if="browser.file">
              <div class="file-view-head">
                <span class="mono strong">{{ browser.file.name }}</span>
                <span class="muted small">{{ fmtSize(browser.file.size) }}</span>
                <el-tag v-if="browser.file.truncated" size="small" type="warning">已截断显示</el-tag>
                <span class="spacer" />
                <el-button size="small" @click="downloadFile(browser.file)">
                  <el-icon><Download /></el-icon> 下载
                </el-button>
              </div>
              <div v-if="browser.file.binary" class="binary-hint">
                <el-icon><Warning /></el-icon> 二进制文件不支持在线预览，请下载后查看
              </div>
              <pre v-else class="code">{{ browser.file.content }}</pre>
            </template>
            <div v-else class="pane-hint">
              <el-icon><Document /></el-icon>
              <p>从左侧选择文件查看内容</p>
            </div>
          </div>
        </div>
      </div>
    </el-drawer>

    <!-- ================= 凭据对话框 ================= -->
    <el-dialog v-model="cred.open" title="仓库认证" width="560px">
      <el-form label-width="96px">
        <el-form-item label="仓库">
          <span class="strong">{{ cred.repo?.name }}</span>
          <span class="muted small" style="margin-left: 8px">{{ cred.repo?.repoUrl }}</span>
        </el-form-item>

        <el-form-item label="认证方式">
          <el-radio-group v-model="cred.authType">
            <el-radio-button label="NONE">公开仓库</el-radio-button>
            <el-radio-button label="PAT">访问令牌</el-radio-button>
            <el-radio-button label="SSH">SSH 密钥</el-radio-button>
          </el-radio-group>
        </el-form-item>

        <template v-if="cred.authType === 'PAT'">
          <el-form-item label="令牌">
            <el-input
              v-model="cred.secret"
              type="password"
              show-password
              :placeholder="cred.repo?.credentialHint ? `已配置 ${cred.repo.credentialHint}，留空表示不改` : '粘贴 Fine-grained PAT'"
            />
            <div class="tip">
              GitHub → Settings → Developer settings → Fine-grained tokens：
              只勾选目标仓库，权限选 <b>Contents: Read-only</b>，建议 90 天过期。
              令牌加密后入库，接口不会再回显明文。
            </div>
          </el-form-item>
        </template>

        <template v-else-if="cred.authType === 'SSH'">
          <el-form-item label="公钥">
            <el-input
              :model-value="cred.publicKey"
              type="textarea"
              :rows="3"
              readonly
              placeholder="还没有密钥，点下面的「生成密钥」"
            />
          </el-form-item>
          <el-form-item label=" ">
            <el-button :loading="cred.busy" @click="generateKey">
              <el-icon><Key /></el-icon> {{ cred.publicKey ? '重新读取公钥' : '生成密钥' }}
            </el-button>
            <el-button :disabled="!cred.publicKey" @click="copyPublicKey">复制公钥</el-button>
          </el-form-item>
          <div class="tip" style="margin-left: 96px">
            把公钥贴到仓库的 Settings → Deploy keys，<b>不要勾 Allow write access</b>。
            私钥只留在本机（600 权限），并加密存一份到数据库。
          </div>
        </template>

        <el-form-item v-else label=" ">
          <span class="muted small">公开仓库不需要凭据，直接拉取即可。</span>
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button v-if="cred.repo?.authType && cred.repo.authType !== 'NONE'" type="danger" plain @click="clearCred">
          清除凭据
        </el-button>
        <el-button @click="cred.open = false">取消</el-button>
        <el-button type="primary" :loading="cred.busy" @click="saveCred">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.code-tab { display: flex; flex-direction: column; gap: 20px; }

.zone {
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  background: var(--el-bg-color);
  padding: 16px 16px 20px;
}

.zone-head {
  display: flex; align-items: center; justify-content: space-between;
  gap: 12px; margin-bottom: 16px;
}

.zone-title { display: flex; align-items: center; gap: 8px; }
.zone-title h3 { margin: 0; font-size: 15px; font-weight: 600; }
.zone-sub { font-size: 12px; color: var(--el-text-color-secondary); }
.zone-sub code {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  background: var(--el-fill-color-light); padding: 1px 5px; border-radius: 4px;
}

.zone-dot { width: 8px; height: 8px; border-radius: 50%; flex: none; }
.zone-dot.pulled { background: #1677ff; }
.zone-dot.uploaded { background: #52c41a; }

.repo-list { display: flex; flex-direction: column; gap: 12px; }

.repo-card {
  border: 1px solid var(--el-border-color-light);
  border-left: 3px solid var(--el-border-color);
  border-radius: 6px;
  padding: 12px 14px;
  transition: border-color 0.15s;
}
.repo-card.ok { border-left-color: #52c41a; }
.repo-card.bad { border-left-color: #ff4d4f; }
.repo-card.run { border-left-color: #faad14; }

.repo-top { display: flex; align-items: center; gap: 8px; margin-bottom: 8px; }
.repo-icon { color: var(--el-text-color-secondary); }
.repo-name { font-weight: 600; font-size: 14px; }
.spacer { flex: 1; }

.kv {
  display: grid;
  grid-template-columns: 72px 1fr;
  gap: 4px 10px;
  margin: 0 0 8px;
  font-size: 13px;
}
.kv dt { color: var(--el-text-color-secondary); }
.kv dd { margin: 0; min-width: 0; }
.kv dd.ellipsis { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.repo-msg {
  margin: 0 0 8px;
  font-size: 12px;
  padding: 6px 8px;
  border-radius: 4px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-regular);
  word-break: break-all;
}
.repo-msg.bad { background: #fff2f0; color: #cf1322; }
.repo-msg.ok { background: #f6ffed; color: #389e0d; }

.repo-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.sched { display: inline-flex; align-items: center; gap: 6px; }

.upload-bar { display: flex; align-items: center; gap: 8px; margin-bottom: 12px; flex-wrap: wrap; }

.upload-list { display: flex; flex-direction: column; gap: 8px; }
.upload-item {
  display: flex; align-items: center; gap: 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px; padding: 10px 12px;
}
.upload-meta { display: flex; flex-direction: column; gap: 2px; min-width: 0; }

.muted { color: var(--el-text-color-secondary); }
.small { font-size: 12px; }
.strong { font-weight: 600; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }

.drawer-head { display: flex; align-items: center; gap: 8px; }

.browser { display: flex; flex-direction: column; height: 100%; min-height: 0; }

.crumb-bar {
  display: flex; align-items: center; gap: 10px;
  padding-bottom: 10px; border-bottom: 1px solid var(--el-border-color-lighter);
  flex-wrap: wrap;
}
.crumb-bar a { cursor: pointer; color: var(--el-color-primary); }

.browser-body {
  display: grid; grid-template-columns: 300px 1fr; gap: 16px;
  flex: 1; min-height: 0; padding-top: 12px;
}

.file-list {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px; overflow: auto; min-height: 200px;
}

.file-row {
  display: flex; align-items: center; gap: 8px;
  padding: 7px 10px; cursor: pointer; font-size: 13px;
  border-bottom: 1px solid var(--el-fill-color-lighter);
}
.file-row:hover { background: var(--el-fill-color-light); }
.file-row.active { background: var(--el-color-primary-light-9); }
.file-icon { color: var(--el-text-color-secondary); }
.file-icon.dir { color: #faad14; }
.file-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.file-view {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px; overflow: auto; display: flex; flex-direction: column; min-height: 200px;
}
.file-view-head {
  display: flex; align-items: center; gap: 8px;
  padding: 8px 12px; border-bottom: 1px solid var(--el-border-color-lighter);
  position: sticky; top: 0; background: var(--el-bg-color); z-index: 1;
}
pre.code {
  margin: 0; padding: 12px 14px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12.5px; line-height: 1.6;
  white-space: pre; overflow: auto; flex: 1;
}
.binary-hint, .pane-hint {
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  gap: 8px; color: var(--el-text-color-secondary); font-size: 13px;
  padding: 40px 20px; flex: 1;
}
.binary-hint { flex-direction: row; }
.tip { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.7; margin-top: 6px; }
.tip b { color: var(--el-text-color-regular); }

@media (max-width: 1100px) {
  .browser-body { grid-template-columns: 1fr; }
  .file-list { max-height: 260px; }
}
</style>
