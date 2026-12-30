import { createRouter, createWebHashHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const routes = [
  { path: '/login', name: 'login', component: () => import('@/views/LoginView.vue'), meta: { public: true } },
  { path: '/change-password', name: 'change-password', component: () => import('@/views/ChangePassword.vue'), meta: { title: '修改密码' } },
  {
    path: '/',
    component: () => import('@/layout/AppLayout.vue'),
    children: [
      { path: '', redirect: '/clients' },
      { path: 'clients', name: 'clients', component: () => import('@/views/ClientList.vue'), meta: { title: '客户' } },
      { path: 'clients/:id', name: 'client-detail', component: () => import('@/views/ClientDetail.vue'), meta: { title: '客户详情' } },
      { path: 'intake', name: 'intake', component: () => import('@/views/IntakeWorkbench.vue'), meta: { title: '需求收集与方案' } },
      { path: 'projects', name: 'projects', component: () => import('@/views/ProjectList.vue'), meta: { title: '项目' } },
      { path: 'projects/:id', name: 'project-detail', component: () => import('@/views/ProjectDetail.vue'), meta: { title: '项目详情' } },
      { path: 'highlights', name: 'highlights', component: () => import('@/views/HighlightLibrary.vue'), meta: { title: '公共代码库' } },
      { path: 'highlights/:id', name: 'highlight-detail', component: () => import('@/views/HighlightDetail.vue'), meta: { title: '代码亮点' } },
      { path: 'users', name: 'users', component: () => import('@/views/UserList.vue'), meta: { title: '成员', adminOnly: true } },
      { path: 'ai-config', name: 'ai-config', component: () => import('@/views/AiConfig.vue'), meta: { title: '模型配置', adminOnly: true } }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: '/clients' }
]

const router = createRouter({
  history: createWebHashHistory(),
  routes
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()

  if (to.meta.public) {
    return true
  }
  if (!auth.token) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (!auth.loaded) {
    try {
      await auth.loadMe()
    } catch {
      auth.logout()
      return { path: '/login' }
    }
  }
  if (to.meta.adminOnly && !auth.isAdmin) {
    return { path: '/clients' }
  }
  return true
})

export default router
