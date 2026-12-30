<script setup>
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { ElMessage, ElMessageBox } from 'element-plus'
import PandaLogo from '@/components/PandaLogo.vue'
import ProfileDialog from '@/components/ProfileDialog.vue'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const profileOpen = ref(false)

const menuGroups = computed(() => {
  const groups = [
    {
      title: '客户需求管理',
      items: [
        { path: '/clients', label: '客户管理', icon: 'OfficeBuilding' }
      ]
    },
    {
      title: '代码管理',
      items: [
        { path: '/highlights', label: '公共代码库', icon: 'Collection' },
        { path: '/code-repos', label: '客户代码仓库', icon: 'Files' }
      ]
    }
  ]
  if (auth.isAdmin) {
    groups.push({
      title: '系统设置',
      items: [
        { path: '/users', label: '成员管理', icon: 'User' },
        { path: '/ai-config', label: '模型配置', icon: 'MagicStick' }
      ]
    })
  }
  return groups
})

const activePath = computed(() => {
  if (route.path.startsWith('/clients')) return '/clients'
  if (route.path.startsWith('/highlights')) return '/highlights'
  if (route.path.startsWith('/code-repos')) return '/code-repos'
  return route.path
})

async function onAccountCommand(cmd) {
  if (cmd === 'profile') {
    profileOpen.value = true
    return
  }
  if (cmd === 'password') {
    router.push('/change-password')
    return
  }
  if (cmd === 'switch') {
    auth.logout()
    router.replace({ path: '/login', query: { switch: '1' } })
    ElMessage.info('已退出，请登录其他账号')
    return
  }
  if (cmd === 'logout') {
    try {
      await ElMessageBox.confirm('确认退出登录？', '退出', {
        confirmButtonText: '退出',
        cancelButtonText: '取消',
        type: 'warning'
      })
      auth.logout()
      router.replace('/login')
    } catch {
      /* 用户取消 */
    }
  }
}
</script>

<template>
  <div class="shell">
    <aside class="sidebar">
      <div class="brand">
        <PandaLogo :size="30" tone="light" />
        <div class="brand-text">
          <span class="brand-name">Panda Crm</span>
          <span class="brand-sub">客户与代码交付中枢</span>
        </div>
      </div>

      <nav class="nav" aria-label="主导航">
        <div v-for="group in menuGroups" :key="group.title" class="nav-group">
          <div class="nav-group-label">{{ group.title }}</div>
          <router-link
            v-for="m in group.items"
            :key="m.path"
            :to="m.path"
            class="nav-item"
            :class="{ active: activePath === m.path }"
            :aria-current="activePath === m.path ? 'page' : undefined"
          >
            <el-icon><component :is="m.icon" /></el-icon>
            <span>{{ m.label }}</span>
          </router-link>
        </div>
      </nav>

      <el-dropdown
        trigger="click"
        placement="top-start"
        popper-class="account-menu"
        @command="onAccountCommand"
      >
        <div class="account-trigger">
          <el-avatar :size="30" :src="auth.avatarUrl" class="account-avatar">
            {{ (auth.displayName || auth.username || '?').charAt(0) }}
          </el-avatar>
          <div class="account-info">
            <span class="account-name">{{ auth.displayName || auth.username }}</span>
            <span class="account-role">{{ auth.isAdmin ? '管理员' : '成员' }}</span>
          </div>
          <el-icon class="account-caret"><ArrowUp /></el-icon>
        </div>

        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="profile">
              <el-icon><Setting /></el-icon> 个人设置
            </el-dropdown-item>
            <el-dropdown-item command="password">
              <el-icon><Lock /></el-icon> 修改密码
            </el-dropdown-item>
            <el-dropdown-item command="switch">
              <el-icon><Switch /></el-icon> 切换账号
            </el-dropdown-item>
            <el-dropdown-item command="logout" divided>
              <el-icon><SwitchButton /></el-icon> 退出登录
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </aside>

    <div class="main">
      <header class="topbar">
        <h1 class="page-title">{{ route.meta.title || '' }}</h1>
        <div class="topbar-right">
          <span class="env-tag">内部系统</span>
        </div>
      </header>

      <main class="content">
        <router-view />
      </main>
    </div>

    <ProfileDialog v-model="profileOpen" />
  </div>
</template>

<style scoped>
.shell { display: flex; height: 100%; background: var(--ant-bg-layout); }

.sidebar {
  width: var(--sidebar-w);
  flex: 0 0 var(--sidebar-w);
  background: var(--sidebar-bg);
  color: var(--sidebar-text);
  display: flex;
  flex-direction: column;
  padding: 14px 10px 10px;
}

.brand { display: flex; align-items: center; gap: 10px; padding: 4px 6px 16px; }
.brand-text { display: flex; flex-direction: column; min-width: 0; line-height: 1.25; }
.brand-name { font-size: 14px; font-weight: 650; color: #eef3fb; letter-spacing: 0.2px; }
.brand-sub { font-size: 11px; color: rgba(255, 255, 255, 0.45); letter-spacing: 0.4px; }

.nav { display: flex; flex-direction: column; gap: 14px; flex: 1; overflow-y: auto; }
.nav-group { display: flex; flex-direction: column; gap: 3px; }
.nav-group-label {
  padding: 4px 10px 3px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: rgba(255, 255, 255, 0.38);
  user-select: none;
}

.nav-item {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 9px 10px;
  border-radius: var(--radius-sm);
  font-size: 13.5px;
  color: var(--sidebar-text);
  min-height: 40px;
  transition: background-color 0.12s ease, color 0.12s ease;
}

.nav-item:hover { background: rgba(255, 255, 255, 0.08); color: #eef3fb; }
.nav-item.active { background: var(--ant-primary); color: #fff; font-weight: 600; }

.account-trigger {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 8px 8px;
  border-radius: var(--radius);
  cursor: pointer;
  transition: background-color 0.12s ease;
  outline: none;
}

.account-trigger:hover { background: rgba(255, 255, 255, 0.08); }

.account-avatar { flex: 0 0 30px; background: var(--ant-primary); color: #fff; font-size: 13px; font-weight: 600; }

.account-info { display: flex; flex-direction: column; min-width: 0; flex: 1; line-height: 1.3; }

.account-name {
  font-size: 13px; color: #eef3fb; font-weight: 500;
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}

.account-role { font-size: 11px; color: rgba(255, 255, 255, 0.45); }
.account-caret { font-size: 12px; color: rgba(255, 255, 255, 0.45); flex: 0 0 auto; }

.main { flex: 1; min-width: 0; display: flex; flex-direction: column; }

.topbar {
  height: var(--header-h);
  flex: 0 0 var(--header-h);
  background: var(--ant-bg-container);
  border-bottom: 1px solid var(--ant-border-secondary);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 20px;
}

.page-title { margin: 0; font-size: 15px; font-weight: 600; color: var(--ant-text); }

.env-tag {
  font-size: 11.5px; color: var(--ant-text-tertiary);
  border: 1px solid var(--ant-border-secondary);
  border-radius: 20px; padding: 2px 9px;
}

.content { flex: 1; overflow: auto; padding: 18px 20px 28px; }

@media (max-width: 768px) {
  .sidebar { width: 64px; flex-basis: 64px; padding: 12px 8px 8px; }
  .brand-text, .nav-group-label, .nav-item span, .account-info, .account-caret { display: none; }
  .brand { justify-content: center; padding-bottom: 14px; }
  .nav-item { justify-content: center; }
  .account-trigger { justify-content: center; }
  .content { padding: 12px; }
}
</style>

<style>
.account-menu .el-dropdown-menu__item { font-size: 13px; min-height: 36px; }
</style>
