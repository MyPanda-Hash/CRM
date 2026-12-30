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
      { path: 'clients', name: 'clients', component: () => import('@/views/ClientList.vue'), meta: { title: '客户管理' } },
      { path: 'clients/:id', name: 'client-detail', component: () => import('@/views/ClientDetail.vue'), meta: { title: '客户详情' } },
      {
        path: 'intake',
        redirect: (to) => {
          const cid = Number(to.query.clientId)
          if (cid) {
            return { path: `/clients/${cid}`, query: { tab: 'intake', ...(to.query.step ? { step: to.query.step } : {}) } }
          }
          return '/clients'
        }
      },
      { path: 'projects', redirect: '/clients' },
      { path: 'projects/:id', redirect: '/clients' },
      { path: 'highlights', name: 'highlights', component: () => import('@/views/HighlightLibrary.vue'), meta: { title: '公共代码库' } },
      { path: 'highlights/:id', name: 'highlight-detail', component: () => import('@/views/HighlightDetail.vue'), meta: { title: '代码亮点' } },
      { path: 'code-repos', name: 'code-repos', component: () => import('@/views/CodeRepoHub.vue'), meta: { title: '客户代码仓库' } },
      { path: 'users', name: 'users', component: () => import('@/views/UserList.vue'), meta: { title: '成员管理', adminOnly: true } },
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
