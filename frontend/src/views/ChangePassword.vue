<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authApi } from '@/api'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()

const form = ref({ oldPassword: '', newPassword: '', confirmPassword: '' })
const saving = ref(false)

/**
 * 校验直接写在 submit 里。
 * 之前这里用 el-form + formRef.validate()，但模板里既没有 el-form 也没有 ref="formRef"，
 * null.validate() 抛的 TypeError 又被 catch 吞掉 —— 点「确认修改」就一点反应都没有。
 * 现在每条不通过都有可见提示，任何异常都会走到 ElMessage。
 */
function validate() {
  const { oldPassword, newPassword, confirmPassword } = form.value
  if (!oldPassword) return '请输入当前密码'
  if (!newPassword) return '请输入新密码'
  if (newPassword.length < 8) return '新密码至少 8 位'
  if (newPassword !== confirmPassword) return '两次输入的密码不一致'
  return null
}

async function submit() {
  if (saving.value) return
  const invalid = validate()
  if (invalid) {
    ElMessage.warning(invalid)
    return
  }
  saving.value = true
  try {
    await authApi.changePassword(form.value.oldPassword, form.value.newPassword)
    ElMessage.success('密码已修改')
    router.replace('/clients')
  } catch (e) {
    ElMessage.error(e.message || '修改失败，请重试')
  } finally {
    saving.value = false
  }
}

function logout() {
  auth.logout()
  router.replace('/login')
}
</script>

<template>
  <div class="pw-page">
    <form class="pw-card" @submit.prevent="submit">
      <div class="mark">C</div>
      <h1>修改密码</h1>
      <p class="sub">修改后立即生效，其他设备需要重新登录。</p>

      <label class="field">
        <span>当前密码</span>
        <el-input
          v-model="form.oldPassword"
          type="password"
          show-password
          size="large"
          autocomplete="current-password"
          placeholder="请输入当前密码"
        />
      </label>

      <label class="field">
        <span>新密码</span>
        <el-input
          v-model="form.newPassword"
          type="password"
          show-password
          size="large"
          autocomplete="new-password"
          placeholder="至少 8 位"
        />
      </label>

      <label class="field">
        <span>确认新密码</span>
        <el-input
          v-model="form.confirmPassword"
          type="password"
          show-password
          size="large"
          autocomplete="new-password"
          placeholder="再次输入"
          @keyup.enter="submit"
        />
      </label>

      <p v-if="form.confirmPassword && form.newPassword !== form.confirmPassword" class="err">
        两次输入的密码不一致
      </p>

      <el-button type="primary" size="large" class="submit" :loading="saving" :disabled="saving" @click="submit">
        确认修改
      </el-button>

      <p class="hint">
        <el-button text size="small" @click="logout">退出登录</el-button>
      </p>
    </form>
  </div>
</template>

<style scoped>
.pw-page {
  height: 100%;
  display: grid;
  place-items: center;
  background: #0e1c30;
  padding: 20px;
}

.pw-card {
  width: 100%;
  max-width: 380px;
  background: var(--ant-bg-container);
  border-radius: 12px;
  padding: 30px 26px 24px;
  box-shadow: 0 10px 34px rgba(0, 0, 0, 0.28);
}

.mark {
  width: 36px; height: 36px; border-radius: 9px;
  background: var(--ant-primary); color: #fff;
  font-weight: 700; font-size: 18px;
  display: grid; place-items: center; margin-bottom: 14px;
}

h1 { margin: 0 0 5px; font-size: 19px; font-weight: 650; }

.sub { margin: 0 0 20px; font-size: 12.5px; color: var(--ant-text-tertiary); line-height: 19px; }

.field { display: block; margin-bottom: 14px; }
.field span { display: block; font-size: 12.5px; color: var(--ant-text-secondary); margin-bottom: 6px; }

.err { margin: -6px 0 10px; font-size: 12px; color: var(--ant-error); }

.submit { width: 100%; margin-top: 6px; }

.hint { margin: 14px 0 0; text-align: center; }
</style>
