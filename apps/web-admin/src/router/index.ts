import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { safeInternalPath } from '@/utils/redirect'
import Layout from '@/components/Layout.vue'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'Login',
      component: () => import('@/views/Login.vue')
    },
    {
      path: '/',
      component: Layout,
      redirect: '/dashboard',
      meta: { requiresAuth: true },
      children: [
        {
          path: 'dashboard',
          name: 'Dashboard',
          component: () => import('@/views/Dashboard.vue')
        },
        {
          path: 'channels',
          name: 'Channels',
          component: () => import('@/views/Channels.vue')
        },
        {
          path: 'channels/:channelNo',
          name: 'ChannelDetail',
          component: () => import('@/views/ChannelDetail.vue')
        },
        {
          path: 'devices',
          name: 'Devices',
          component: () => import('@/views/Devices.vue')
        },
        {
          path: 'scheduled-tasks',
          name: 'ScheduledTasks',
          component: () => import('@/views/ScheduledTasks.vue')
        },
        {
          path: 'messages',
          name: 'Messages',
          component: () => import('@/views/MessageSearch.vue')
        }
      ]
    },
    // 地址打错/旧链接：原来会停在空白页，收回到概览（未登录的话守卫会接着送去登录）
    {
      path: '/:pathMatch(.*)*',
      redirect: '/dashboard'
    }
  ]
})

router.beforeEach((to) => {
  const authStore = useAuthStore()
  if (to.meta.requiresAuth && !authStore.isLoggedIn) {
    // 带上原地址：登录后回到被拦下的那一页，而不是一律回概览
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (to.path === '/login' && authStore.isLoggedIn) {
    return safeInternalPath(to.query.redirect)
  }
})

export default router
