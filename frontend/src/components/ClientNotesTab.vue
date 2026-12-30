<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, Delete, Plus, Search, Star, StarFilled } from '@element-plus/icons-vue'
import { clientNoteApi } from '@/api'

const props = defineProps({
  clientId: { type: Number, required: true }
})

const notes = ref([])
const loading = ref(false)
const keyword = ref('')
const activeId = ref(null)
const mobileEditing = ref(false)
const deleting = ref(false)
const saveState = ref('saved') // saved | dirty | saving | error
const saveError = ref('')
const titleInput = ref(null)
const shellRef = ref(null)

const draft = reactive({
  id: null,
  title: '',
  content: '',
  pinned: false,
  updatedAt: null
})

let savedSnapshot = null
let debounceTimer = null
let inflightSave = null

const sortedNotes = computed(() =>
  [...notes.value].sort((a, b) => {
    const pinDiff = (b.pinned ? 1 : 0) - (a.pinned ? 1 : 0)
    if (pinDiff !== 0) return pinDiff
    const ta = new Date(a.updatedAt || 0).getTime()
    const tb = new Date(b.updatedAt || 0).getTime()
    if (tb !== ta) return tb - ta
    return (b.id || 0) - (a.id || 0)
  })
)

const filteredNotes = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return sortedNotes.value
  return sortedNotes.value.filter(
    (n) =>
      (n.title || '').toLowerCase().includes(kw) ||
      (n.content || '').toLowerCase().includes(kw)
  )
})

const saveStateText = computed(() => {
  if (saveState.value === 'saving') return '正在保存…'
  if (saveState.value === 'dirty') return '有未保存修改'
  if (saveState.value === 'error') return '保存失败'
  return '已自动保存'
})

function displayTitle(note) {
  const t = (note?.title || '').trim()
  if (t) return t
  const firstLine = (note?.content || '').split('\n').map((s) => s.trim()).find(Boolean)
  return firstLine ? firstLine.slice(0, 30) : '未命名备忘录'
}

function previewText(note) {
  const body = (note?.content || '').replace(/\s+/g, ' ').trim()
  return body ? body.slice(0, 60) : '暂无内容'
}

function fmtShortDate(val) {
  if (!val) return ''
  const d = new Date(val)
  if (Number.isNaN(d.getTime())) return ''
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

function fmtFullDate(val) {
  if (!val) return '刚刚'
  const d = new Date(val)
  if (Number.isNaN(d.getTime())) return '刚刚'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function clearTimer() {
  if (debounceTimer) {
    clearTimeout(debounceTimer)
    debounceTimer = null
  }
}

function isDirty() {
  if (!draft.id || !savedSnapshot || savedSnapshot.id !== draft.id) return false
  return (
    draft.title !== savedSnapshot.title ||
    draft.content !== savedSnapshot.content ||
    Boolean(draft.pinned) !== Boolean(savedSnapshot.pinned)
  )
}

function bindDraft(note) {
  clearTimer()
  if (!note) {
    activeId.value = null
    draft.id = null
    draft.title = ''
    draft.content = ''
    draft.pinned = false
    draft.updatedAt = null
    savedSnapshot = null
    saveState.value = 'saved'
    saveError.value = ''
    return
  }
  activeId.value = note.id
  draft.id = note.id
  draft.title = note.title || ''
  draft.content = note.content || ''
  draft.pinned = Boolean(note.pinned)
  draft.updatedAt = note.updatedAt || null
  savedSnapshot = {
    id: draft.id,
    title: draft.title,
    content: draft.content,
    pinned: draft.pinned
  }
  saveState.value = 'saved'
  saveError.value = ''
}

function scheduleSave() {
  clearTimer()
  debounceTimer = setTimeout(() => {
    debounceTimer = null
    saveNow()
  }, 600)
}

watch(
  [() => draft.title, () => draft.content, () => draft.pinned],
  () => {
    if (!draft.id) return
    if (!isDirty()) {
      if (saveState.value === 'dirty') saveState.value = 'saved'
      clearTimer()
      return
    }
    if (saveState.value !== 'saving') {
      saveState.value = 'dirty'
      saveError.value = ''
    }
    scheduleSave()
  }
)

async function saveNow() {
  clearTimer()
  if (!draft.id) return true
  if (inflightSave) {
    await inflightSave
    return isDirty() ? saveNow() : saveState.value !== 'error'
  }
  if (!isDirty()) {
    if (saveState.value !== 'saved') saveState.value = 'saved'
    return true
  }
  const snap = {
    id: draft.id,
    title: draft.title,
    content: draft.content,
    pinned: Boolean(draft.pinned)
  }
  saveState.value = 'saving'
  saveError.value = ''

  const task = (async () => {
    try {
      const updated = await clientNoteApi.update(props.clientId, snap.id, {
        title: snap.title,
        content: snap.content,
        pinned: snap.pinned
      })
      const idx = notes.value.findIndex((n) => n.id === snap.id)
      if (idx >= 0) notes.value[idx] = { ...notes.value[idx], ...updated }
      if (draft.id === snap.id) {
        if (draft.title === snap.title) draft.title = updated.title ?? snap.title
        if (draft.content === snap.content) draft.content = updated.content ?? snap.content
        savedSnapshot = {
          id: snap.id,
          title: updated.title ?? snap.title,
          content: updated.content ?? snap.content,
          pinned: Boolean(updated.pinned)
        }
        draft.updatedAt = updated.updatedAt || draft.updatedAt
        if (isDirty()) {
          saveState.value = 'dirty'
          scheduleSave()
        } else {
          saveState.value = 'saved'
        }
      }
      return true
    } catch (e) {
      saveState.value = 'error'
      saveError.value = e?.message || '保存失败'
      return false
    } finally {
      inflightSave = null
    }
  })()

  inflightSave = task
  return task
}

async function flushBeforeLeave() {
  if (!draft.id) return true
  if (saveState.value === 'error') {
    ElMessage.error('当前备忘录保存失败，请先重试或复制内容')
    return false
  }
  const ok = await saveNow()
  if (!ok) ElMessage.error('当前备忘录保存失败，操作已取消')
  return ok
}

async function selectNote(note) {
  if (note.id === draft.id) {
    mobileEditing.value = true
    return
  }
  if (await flushBeforeLeave()) {
    bindDraft(note)
    mobileEditing.value = true
  }
}

async function createNote() {
  if (!(await flushBeforeLeave())) return
  try {
    const created = await clientNoteApi.create(props.clientId, {
      title: '',
      content: '',
      pinned: false
    })
    notes.value.push(created)
    keyword.value = ''
    bindDraft(created)
    mobileEditing.value = true
    await nextTick()
    if (window.innerWidth > 820) {
      titleInput.value?.focus()
    }
  } catch (e) {
    ElMessage.error(e.message || '新建失败')
  }
}

async function togglePin() {
  if (!draft.id) return
  draft.pinned = !draft.pinned
  await nextTick()
  clearTimer()
  await saveNow()
}

async function deleteCurrent() {
  if (!draft.id || deleting.value) return
  const id = draft.id
  try {
    await ElMessageBox.confirm(`确定删除「${displayTitle(draft)}」吗？删除后无法恢复。`, '删除备忘录', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  deleting.value = true
  clearTimer()
  try {
    if (inflightSave) await inflightSave
    await clientNoteApi.remove(props.clientId, id)
    notes.value = notes.value.filter((n) => n.id !== id)
    if (activeId.value === id) {
      const next = sortedNotes.value[0]
      if (next) {
        bindDraft(next)
        mobileEditing.value = true
      } else {
        bindDraft(null)
        mobileEditing.value = false
      }
    }
    ElMessage.success('已删除备忘录')
  } catch (e) {
    ElMessage.error(e.message || '删除失败')
  } finally {
    deleting.value = false
  }
}

async function load() {
  loading.value = true
  try {
    const list = await clientNoteApi.list(props.clientId)
    notes.value = Array.isArray(list) ? list : []
    if (notes.value.length) bindDraft(sortedNotes.value[0])
    else bindDraft(null)
    mobileEditing.value = false
  } catch (e) {
    ElMessage.error(e.message || '加载备忘录失败')
  } finally {
    loading.value = false
  }
}

watch(() => props.clientId, load)
onMounted(load)
onBeforeUnmount(() => {
  clearTimer()
  if (draft.id && isDirty()) saveNow()
})
</script>

<template>
  <div v-loading="loading" class="notes-tab">
    <div class="panel-bar">
      <div class="chips">
        <span class="chip">客户备忘录 <b class="num">{{ notes.length }}</b> 条</span>
        <span class="chip hint">自动保存 · AI 生成画像与客户分析时会参考这里的内容</span>
      </div>
    </div>

    <section ref="shellRef" class="notes-shell" :class="{ 'is-editing': mobileEditing }">
      <aside class="notes-sidebar">
        <div class="sidebar-head">
          <div>
            <h3 class="sidebar-title">备忘录</h3>
            <p class="sidebar-sub">{{ notes.length }} 条笔记</p>
          </div>
          <el-button type="primary" :icon="Plus" @click="createNote">新建</el-button>
        </div>

        <el-input v-model="keyword" class="search" placeholder="搜索备忘录" clearable>
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>

        <div v-if="filteredNotes.length" class="note-list">
          <button
            v-for="n in filteredNotes"
            :key="n.id"
            type="button"
            class="note-item"
            :class="{ active: n.id === activeId }"
            :aria-current="n.id === activeId ? 'true' : undefined"
            :title="displayTitle(n)"
            @click="selectNote(n)"
          >
            <span class="note-item-top">
              <span class="note-item-title">{{ displayTitle(n) }}</span>
              <el-icon v-if="n.pinned" class="pin-mark"><StarFilled /></el-icon>
            </span>
            <span class="note-item-preview">{{ previewText(n) }}</span>
            <span class="note-item-date">{{ fmtShortDate(n.updatedAt) }}</span>
          </button>
        </div>
        <div v-else-if="keyword.trim()" class="empty-list">
          <p>没有匹配的备忘录</p>
          <span>换个关键词试试</span>
        </div>
        <div v-else class="empty-list">
          <p>还没有备忘录</p>
          <span>记下关键人、沟通要点和下一步跟进</span>
        </div>
      </aside>

      <section class="note-editor">
        <template v-if="draft.id">
          <header class="editor-bar">
            <el-button class="back-btn" text :icon="ArrowLeft" @click="mobileEditing = false">列表</el-button>
            <div class="save-state" :class="'state-' + saveState" :title="saveState === 'error' ? saveError : ''">
              <span class="save-dot" />
              <span>{{ saveStateText }}</span>
              <span v-if="saveState === 'error' && saveError" class="err-msg">{{ saveError }}</span>
              <button v-if="saveState === 'error'" type="button" class="retry-link" @click="saveNow">重试</button>
            </div>
            <div class="editor-ops">
              <el-button :type="draft.pinned ? 'warning' : 'default'" plain @click="togglePin">
                <el-icon><StarFilled v-if="draft.pinned" /><Star v-else /></el-icon>
                {{ draft.pinned ? '已置顶' : '置顶' }}
              </el-button>
              <el-button type="danger" plain :icon="Delete" :loading="deleting" @click="deleteCurrent">删除</el-button>
            </div>
          </header>

          <div class="editor-body">
            <input
              ref="titleInput"
              v-model="draft.title"
              class="note-title-input"
              maxlength="200"
              placeholder="标题"
              aria-label="备忘录标题"
            />
            <p class="note-time">编辑于 {{ fmtFullDate(draft.updatedAt) }} · 自动保存</p>
            <textarea
              v-model="draft.content"
              class="note-body"
              maxlength="100000"
              placeholder="写下关键人、需求、风险或下一步动作…"
              aria-label="备忘录正文"
            />
          </div>
        </template>

        <div v-else class="editor-empty">
          <el-empty
            :description="notes.length ? '从左侧选择一条备忘录' : '新建一条备忘录，记录这个客户的重要信息'"
            :image-size="74"
          />
          <el-button v-if="!notes.length" type="primary" :icon="Plus" @click="createNote">新建备忘录</el-button>
        </div>
      </section>
    </section>
  </div>
</template>

<style scoped>
.notes-tab { display: flex; flex-direction: column; gap: 12px; }
.panel-bar { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
.chips { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.chip { font-size: 12.5px; color: var(--ant-text-secondary); background: var(--ant-bg-container); border: 1px solid var(--ant-border-secondary); border-radius: 6px; padding: 4px 10px; }
.chip.hint { color: var(--ant-text-tertiary); background: transparent; border-style: dashed; }
.notes-shell { display: grid; grid-template-columns: 280px minmax(0, 1fr); min-height: 540px; background: var(--ant-bg-container); border: 1px solid var(--ant-border-secondary); border-radius: var(--radius); overflow: hidden; }
.notes-sidebar { border-right: 1px solid var(--ant-border-secondary); display: flex; flex-direction: column; padding: 14px 12px; gap: 10px; background: #fafbfc; min-height: 0; }
.sidebar-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.sidebar-title { margin: 0; font-size: 15px; font-weight: 600; color: var(--ant-text); }
.sidebar-sub { margin: 2px 0 0; font-size: 12px; color: var(--ant-text-tertiary); }
.note-list { display: flex; flex-direction: column; gap: 6px; overflow-y: auto; flex: 1; min-height: 0; }
.note-item { text-align: left; border: 1px solid transparent; border-radius: 8px; padding: 10px 11px; background: transparent; cursor: pointer; display: flex; flex-direction: column; gap: 4px; transition: background-color 0.12s ease, border-color 0.12s ease; }
.note-item:hover { background: #f0f5ff; }
.note-item.active { background: #e6f4ff; border-color: #91caff; }
.note-item-top { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.note-item-title { font-size: 13.5px; font-weight: 600; color: var(--ant-text); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.pin-mark { color: #faad14; font-size: 14px; flex: none; }
.note-item-preview { font-size: 12px; color: var(--ant-text-secondary); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.note-item-date { font-size: 11px; color: var(--ant-text-tertiary); }
.empty-list { padding: 36px 12px; text-align: center; color: var(--ant-text-tertiary); font-size: 12.5px; }
.empty-list p { margin: 0 0 4px; color: var(--ant-text-secondary); font-weight: 500; }
.note-editor { display: flex; flex-direction: column; min-width: 0; }
.editor-bar { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 10px 16px; border-bottom: 1px solid var(--ant-border-secondary); flex-wrap: wrap; }
.back-btn { display: none; }
.save-state { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: var(--ant-text-tertiary); }
.save-dot { width: 7px; height: 7px; border-radius: 50%; background: #52c41a; }
.save-state.state-dirty .save-dot, .save-state.state-saving .save-dot { background: #faad14; }
.save-state.state-error .save-dot { background: #ff4d4f; }
.save-state.state-error { color: #a8071a; }
.err-msg { max-width: 240px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.retry-link { border: 0; background: transparent; color: var(--ant-primary); cursor: pointer; text-decoration: underline; padding: 0; font-size: 12px; }
.editor-ops { display: flex; align-items: center; gap: 8px; }
.editor-body { display: flex; flex-direction: column; flex: 1; padding: 18px 22px; gap: 8px; }
.note-title-input { border: 0; outline: none; font-size: 20px; font-weight: 650; color: var(--ant-text); background: transparent; width: 100%; }
.note-time { margin: 0 0 8px; font-size: 12px; color: var(--ant-text-tertiary); }
.note-body { flex: 1; min-height: 360px; border: 0; outline: none; resize: none; font-family: inherit; font-size: 14px; line-height: 1.7; color: var(--ant-text); background: transparent; }
.editor-empty { flex: 1; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10px; padding: 24px; }
@media (max-width: 820px) {
  .notes-shell { grid-template-columns: 1fr; }
  .notes-shell:not(.is-editing) .note-editor { display: none; }
  .notes-shell.is-editing .notes-sidebar { display: none; }
  .back-btn { display: inline-flex; }
}
</style>
