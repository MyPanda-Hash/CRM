<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import PandaLogo from '@/components/PandaLogo.vue'
import { useDynamicWallpaper } from '@/composables/useDynamicWallpaper'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()

/** idle：只显示头像等用户点；username：填账号；password：填密码 */
const step = ref('idle')
const form = ref({ username: '', password: '' })
const loading = ref(false)
const passwordRef = ref(null)
const usernameRef = ref(null)

const switchHint = computed(() => route.query.switch === '1')
const LAST_USER_KEY = 'crm_last_username'

const avatarLetter = computed(() => {
  const u = (form.value.username || '').trim()
  return u ? u.charAt(0).toUpperCase() : ''
})

const {
  currentLqip: wpLqip,
  currentFull: wpFull,
  previousFull: wpPrev,
  transitioning: wpTransitioning
} = useDynamicWallpaper()

const now = ref(new Date())
let timer = null

const timeText = computed(() => {
  const d = now.value
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
})

const dateText = computed(() => {
  const d = now.value
  const week = ['星期日', '星期一', '星期二', '星期三', '星期四', '星期五', '星期六'][d.getDay()]
  return `${d.getMonth() + 1}月${d.getDate()}日 ${week}`
})

onMounted(() => {
  timer = setInterval(() => { now.value = new Date() }, 20000)
  const last = localStorage.getItem(LAST_USER_KEY)
  if (last) {
    form.value.username = last
    step.value = 'password'
    nextTick(() => passwordRef.value?.focus())
  }
})

onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
})

function activate() {
  if (step.value !== 'idle') return
  step.value = 'username'
  nextTick(() => usernameRef.value?.focus())
}

function confirmUsername() {
  const u = form.value.username.trim()
  if (!u) {
    ElMessage.warning('请输入用户名')
    usernameRef.value?.focus()
    return
  }
  form.value.username = u
  step.value = 'password'
  nextTick(() => passwordRef.value?.focus())
}

function backToUsername() {
  step.value = 'username'
  form.value.password = ''
  nextTick(() => usernameRef.value?.focus())
}

async function submit() {
  if (!form.value.username.trim()) {
    step.value = 'username'
    return
  }
  if (!form.value.password) {
    ElMessage.warning('请输入密码')
    passwordRef.value?.focus()
    return
  }
  loading.value = true
  try {
    await auth.login(form.value.username.trim(), form.value.password)
    localStorage.setItem(LAST_USER_KEY, form.value.username.trim())
    router.replace(route.query.redirect || '/clients')
  } catch (e) {
    ElMessage.error(e.message)
    form.value.password = ''
    passwordRef.value?.focus()
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="mac-login" @click.self="activate">
    <div class="wallpaper wallpaper-lqip" :style="{ backgroundImage: `url(${wpLqip})` }" />
    <div v-if="wpPrev" class="wallpaper wallpaper-prev" :style="{ backgroundImage: `url(${wpPrev})` }" />
    <div
      v-if="wpFull"
      class="wallpaper"
      :class="{ 'wallpaper-fade': wpTransitioning }"
      :style="{ backgroundImage: `url(${wpFull})` }"
    />
    <div class="scrim" />

    <header class="clock">
      <div class="clock-time">{{ timeText }}</div>
      <div class="clock-date">{{ dateText }}</div>
    </header>

    <main class="center">
      <button
        type="button"
        class="avatar-ring"
        :class="{ 'avatar-clickable': step === 'idle' }"
        :aria-label="step === 'idle' ? '点击开始登录' : '当前用户'"
        @click="activate"
      >
        <el-avatar :size="92" class="avatar">
          <PandaLogo v-if="!avatarLetter" :size="92" tone="dark" class="avatar-logo" />
          <span v-else class="avatar-letter">{{ avatarLetter }}</span>
        </el-avatar>
      </button>

      <h1 class="who" :class="{ 'who-clickable': step === 'idle' }" @click="activate">
        <template v-if="step === 'idle' || !form.username.trim()">Panda Crm</template>
        <template v-else>{{ form.username }}</template>
      </h1>

      <p class="hint">
        <template v-if="step === 'idle' && switchHint">已退出 · 点击头像登录其他账号</template>
        <template v-else-if="step === 'idle'">点击头像开始登录</template>
        <template v-else-if="step === 'username' && switchHint">已退出，请登录其他账号</template>
        <template v-else-if="step === 'username'">&nbsp;</template>
        <template v-else>输入密码以解锁</template>
      </p>

      <div v-if="step === 'username'" class="field-block">
        <label class="field-label">账号</label>
        <div class="field-row">
          <input
            ref="usernameRef"
            v-model="form.username"
            class="mac-input"
            type="text"
            placeholder="输入用户名"
            autocomplete="username"
            spellcheck="false"
            @keyup.enter="confirmUsername"
          />
          <button class="mac-go" :disabled="!form.username.trim()" aria-label="下一步" @click="confirmUsername">
            <el-icon><ArrowRight /></el-icon>
          </button>
        </div>
      </div>

      <div v-else-if="step === 'password'" class="field-block">
        <label class="field-label">密码</label>
        <div class="field-row">
          <input
            ref="passwordRef"
            v-model="form.password"
            class="mac-input"
            type="password"
            placeholder="输入密码"
            autocomplete="current-password"
            @keyup.enter="submit"
          />
          <button class="mac-go" :disabled="loading || !form.password" aria-label="登录" @click="submit">
            <el-icon v-if="!loading"><ArrowRight /></el-icon>
            <el-icon v-else class="spin"><Loading /></el-icon>
          </button>
        </div>
        <div class="sub-actions">
          <button type="button" class="link" @click="backToUsername">切换账号</button>
          <span class="separator">·</span>
          <span class="muted">忘记密码请联系管理员</span>
        </div>
      </div>
    </main>

    <footer class="foot">
      <PandaLogo :size="22" tone="light" />
      <span>Panda Crm</span>
    </footer>
  </div>
</template>

<style scoped>
.mac-login {
  position: relative;
  height: 100%;
  overflow: hidden;
  color: #fff;
  font-family: -apple-system, BlinkMacSystemFont, "SF Pro Text", "PingFang SC",
    "Helvetica Neue", Arial, sans-serif;
}

.wallpaper {
  position: absolute;
  inset: 0;
  background-size: cover;
  background-position: center 42%;
  transform: scale(1.04);
  will-change: opacity;
}

/* LQIP：32px 图放大铺满，模糊掩盖低分辨率，几 KB 就位 */
.wallpaper-lqip {
  z-index: 0;
  filter: blur(28px) saturate(1.1);
  transform: scale(1.12);
}

.wallpaper-prev {
  z-index: 1;
}

.wallpaper:not(.wallpaper-prev):not(.wallpaper-lqip) {
  z-index: 2;
}

/* 切帧时新图淡入；旧图留在下面不闪白 */
.wallpaper-fade {
  animation: wpFadeIn 1.2s ease-in-out;
}

@keyframes wpFadeIn {
  from { opacity: 0; }
  to { opacity: 1; }
}

.scrim {
  position: absolute;
  inset: 0;
  z-index: 3;
  background:
    radial-gradient(ellipse 60% 50% at 50% 42%, rgba(8, 12, 28, 0.10) 0%, rgba(8, 12, 28, 0.45) 100%),
    linear-gradient(to bottom, rgba(8, 12, 28, 0.38) 0%, rgba(8, 12, 28, 0.12) 35%, rgba(8, 12, 28, 0.55) 100%);
  backdrop-filter: blur(2px) saturate(1.05);
  -webkit-backdrop-filter: blur(2px) saturate(1.05);
}

.clock {
  position: relative;
  z-index: 3;
  padding-top: clamp(32px, 6vh, 64px);
  text-align: center;
  text-shadow: 0 2px 18px rgba(0, 0, 0, 0.45);
}

.clock-time {
  font-size: clamp(44px, 6.2vw, 72px);
  font-weight: 200;
  letter-spacing: -2px;
  line-height: 1.05;
  font-variant-numeric: tabular-nums;
}

.clock-date {
  margin-top: 4px;
  font-size: clamp(13px, 1.3vw, 16px);
  font-weight: 400;
  opacity: 0.88;
  letter-spacing: 0.2px;
}

.center {
  position: relative;
  z-index: 4;
  height: calc(100% - 180px);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding-bottom: 6vh;
}

.avatar-ring {
  padding: 3px;
  border: none;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.35);
  box-shadow: 0 10px 40px rgba(0, 0, 0, 0.42), 0 0 0 1px rgba(255, 255, 255, 0.18);
  cursor: default;
  transition: transform 0.16s ease, box-shadow 0.16s ease, background-color 0.16s ease;
}

/* 可点击时：明显的手型 + 悬浮放大 + 呼吸光晕，暗示"点我" */
.avatar-clickable {
  cursor: pointer;
  animation: avatarPulse 2.6s ease-in-out infinite;
}

.avatar-clickable:hover {
  background: rgba(255, 255, 255, 0.5);
  transform: scale(1.05);
  box-shadow: 0 12px 48px rgba(0, 0, 0, 0.5), 0 0 0 2px rgba(255, 255, 255, 0.35);
}

.avatar-clickable:active {
  transform: scale(0.98);
}

@keyframes avatarPulse {
  0%, 100% { box-shadow: 0 10px 40px rgba(0, 0, 0, 0.42), 0 0 0 1px rgba(255, 255, 255, 0.18), 0 0 0 0 rgba(255, 255, 255, 0.35); }
  50% { box-shadow: 0 10px 40px rgba(0, 0, 0, 0.42), 0 0 0 1px rgba(255, 255, 255, 0.18), 0 0 0 10px rgba(255, 255, 255, 0); }
}

.avatar {
  display: block;
  background: rgba(255, 255, 255, 0.92);
  overflow: hidden;
}

.avatar :deep(img) { object-fit: cover; }
.avatar-logo { width: 88px; height: 88px; }

.avatar-letter {
  font-size: 38px;
  font-weight: 300;
  color: #0b1b33;
  letter-spacing: 1px;
}

.who {
  margin: 18px 0 0;
  font-size: 17px;
  font-weight: 500;
  letter-spacing: 0.3px;
  text-shadow: 0 2px 14px rgba(0, 0, 0, 0.45);
  max-width: 320px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.who-clickable {
  cursor: pointer;
  transition: opacity 0.14s ease;
}

.who-clickable:hover {
  opacity: 0.78;
}

.hint {
  margin: 5px 0 14px;
  min-height: 18px;
  font-size: 12.5px;
  opacity: 0.72;
  text-shadow: 0 1px 8px rgba(0, 0, 0, 0.4);
}

.field-block {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 7px;
  animation: rise 0.22s ease-out;
}

.field-label {
  font-size: 11.5px;
  letter-spacing: 1.2px;
  color: rgba(255, 255, 255, 0.72);
  text-transform: uppercase;
  text-shadow: 0 1px 6px rgba(0, 0, 0, 0.4);
}

.field-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: min(360px, 78vw);
}

@keyframes rise {
  from { opacity: 0; transform: translateY(6px); }
  to { opacity: 1; transform: translateY(0); }
}

.mac-input {
  flex: 1;
  min-width: 0;
  height: 40px;
  padding: 0 18px;
  border-radius: 999px;
  border: 1px solid rgba(255, 255, 255, 0.42);
  background: rgba(20, 28, 48, 0.42);
  backdrop-filter: blur(18px) saturate(1.4);
  -webkit-backdrop-filter: blur(18px) saturate(1.4);
  color: #fff;
  font-size: 14.5px;
  outline: none;
  transition: background-color 0.16s ease, border-color 0.16s ease, box-shadow 0.16s ease;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.14), 0 2px 12px rgba(0, 0, 0, 0.18);
}

.mac-input::placeholder { color: rgba(255, 255, 255, 0.55); }

.mac-input:focus {
  background: rgba(20, 28, 48, 0.58);
  border-color: rgba(120, 190, 255, 0.95);
  box-shadow: 0 0 0 3px rgba(120, 190, 255, 0.28), 0 2px 12px rgba(0, 0, 0, 0.22);
}

.mac-go {
  flex: 0 0 40px;
  width: 40px;
  height: 40px;
  border-radius: 50%;
  border: 1px solid rgba(255, 255, 255, 0.24);
  background: rgba(255, 255, 255, 0.9);
  color: #0b1b33;
  font-size: 16px;
  display: grid;
  place-items: center;
  cursor: pointer;
  transition: background-color 0.16s ease, transform 0.12s ease, opacity 0.16s ease;
}

.mac-go:hover:not(:disabled) { background: #fff; transform: scale(1.04); }
.mac-go:active:not(:disabled) { transform: scale(0.97); }
.mac-go:disabled { opacity: 0.35; cursor: not-allowed; }

.spin { animation: spin 0.9s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }

.sub-actions {
  margin-top: 14px;
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  opacity: 0.78;
}

.link {
  border: none;
  background: none;
  color: #fff;
  font-size: 12px;
  padding: 2px 0;
  cursor: pointer;
  border-bottom: 1px solid rgba(255, 255, 255, 0.4);
  transition: opacity 0.14s ease;
}

.link:hover { opacity: 0.72; }
.separator { opacity: 0.4; }
.muted { opacity: 0.72; }

.foot {
  position: absolute;
  z-index: 4;
  left: 0;
  right: 0;
  bottom: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  font-size: 12px;
  opacity: 0.6;
  letter-spacing: 0.3px;
}

@media (max-width: 640px) {
  .clock { padding-top: 28px; }
  .center { height: calc(100% - 150px); padding-bottom: 4vh; }
  .field-row { width: min(340px, 84vw); }
}

@media (max-height: 560px) {
  .clock { padding-top: 12px; }
  .clock-time { font-size: 34px; }
  .center { height: calc(100% - 110px); padding-bottom: 2vh; }
  .avatar-ring { display: none; }
  .who { margin-top: 8px; }
}

@media (prefers-reduced-motion: reduce) {
  .field-row { animation: none; }
  .mac-go { transition: none; }
  .wallpaper-fade { animation: none; }
}
</style>