<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { profileApi } from '@/api'
import { useAuthStore } from '@/stores/auth'

const props = defineProps({ modelValue: Boolean })
const emit = defineEmits(['update:modelValue'])

const auth = useAuthStore()
const saving = ref(false)
const uploading = ref(false)
const nameInput = ref('')
const fileInput = ref(null)

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

watch(visible, (v) => {
  if (v) nameInput.value = auth.displayName || ''
})

async function saveName() {
  const name = nameInput.value.trim()
  if (!name) { ElMessage.warning('名字不能为空'); return }
  if (name === auth.displayName) { visible.value = false; return }
  saving.value = true
  try {
    const r = await profileApi.updateDisplayName(name)
    auth.displayName = r.displayName
    ElMessage.success('名字已更新')
    visible.value = false
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

function pickFile() {
  fileInput.value?.click()
}

async function onFile(e) {
  const file = e.target.files?.[0]
  if (!file) return
  if (file.size > 2 * 1024 * 1024) { ElMessage.warning('头像不能超过 2MB'); return }
  uploading.value = true
  try {
    const fd = new FormData()
    fd.append('file', file)
    const r = await profileApi.uploadAvatar(fd)
    auth.avatarPath = r.avatarPath
    ElMessage.success('头像已更新')
  } catch (err) {
    ElMessage.error(err.message)
  } finally {
    uploading.value = false
    e.target.value = ''
  }
}

async function clearAvatar() {
  try {
    await profileApi.removeAvatar()
    auth.avatarPath = null
    ElMessage.success('头像已移除')
  } catch (e) {
    ElMessage.error(e.message)
  }
}
</script>

<template>
  <el-dialog v-model="visible" title="个人设置" width="440px" :close-on-click-modal="false">
    <div class="profile-body">
      <div class="avatar-block">
        <el-avatar :size="72" :src="auth.avatarUrl" class="avatar-img">
          {{ (auth.displayName || auth.username || '?').charAt(0) }}
        </el-avatar>
        <div class="avatar-actions">
          <el-button size="small" :loading="uploading" @click="pickFile">上传照片</el-button>
          <el-button v-if="auth.avatarPath" size="small" text type="danger" @click="clearAvatar">移除</el-button>
          <input ref="fileInput" type="file" accept="image/png,image/jpeg,image/webp,image/gif" hidden @change="onFile" />
        </div>
        <p class="avatar-hint">支持 png / jpg / webp / gif，不超过 2MB</p>
      </div>

      <div class="field">
        <label>显示名</label>
        <el-input v-model="nameInput" maxlength="64" show-word-limit placeholder="你的名字" @keyup.enter="saveName" />
      </div>

      <div class="field readonly">
        <label>用户名</label>
        <span class="mono">{{ auth.username }}</span>
        <span class="hint">不可修改</span>
      </div>

      <div class="field readonly">
        <label>角色</label>
        <span class="role" :class="auth.isAdmin ? 'role-admin' : 'role-member'">
          {{ auth.isAdmin ? '管理员' : '成员' }}
        </span>
      </div>
    </div>

    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="saveName">保存</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.profile-body { display: flex; flex-direction: column; gap: 18px; }

.avatar-block { display: flex; flex-direction: column; align-items: center; gap: 8px; }
.avatar-img { background: var(--ant-primary-bg); color: var(--ant-primary); font-size: 26px; font-weight: 600; }
.avatar-actions { display: flex; gap: 8px; align-items: center; }
.avatar-hint { margin: 0; font-size: 11.5px; color: var(--ant-text-tertiary); }

.field { display: flex; flex-direction: column; gap: 6px; }
.field label { font-size: 12.5px; color: var(--ant-text-secondary); }
.field.readonly { flex-direction: row; align-items: center; gap: 10px; }
.field.readonly label { min-width: 56px; }
.hint { font-size: 11.5px; color: var(--ant-text-tertiary); }

.role {
  font-size: 12px; line-height: 20px; padding: 0 8px;
  border-radius: var(--radius-sm); border: 1px solid transparent; font-weight: 500;
}
.role-admin { color: #8a1c1c; background: #fdecec; border-color: #f5c2c2; }
.role-member { color: var(--ant-text-secondary); background: var(--ant-bg-layout); border-color: var(--ant-border-secondary); }
</style>
