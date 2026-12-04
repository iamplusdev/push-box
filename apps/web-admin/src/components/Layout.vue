<template>
  <el-container class="layout-container">
    <el-aside :width="collapsed ? '92px' : '200px'" class="layout-aside" :class="{ collapsed }">
      <div class="logo">
        <h3>{{ collapsed ? 'PB' : 'PushBox' }}</h3>
        <span v-if="!collapsed" class="subtitle">管理台</span>
      </div>
      <el-menu
        :default-active="activeMenu"
        router
        class="side-menu"
      >
        <el-menu-item index="/dashboard">
          <el-icon><Odometer /></el-icon>
          <span>概览</span>
        </el-menu-item>
        <el-menu-item index="/channels">
          <el-icon><Message /></el-icon>
          <span>频道管理</span>
        </el-menu-item>
        <el-menu-item index="/devices">
          <el-icon><Cellphone /></el-icon>
          <span>设备管理</span>
        </el-menu-item>
        <el-menu-item index="/messages">
          <el-icon><Calendar /></el-icon>
          <span>消息记录</span>
        </el-menu-item>
        <el-menu-item index="/scheduled-tasks">
          <el-icon><Timer /></el-icon>
          <span>定时推送</span>
        </el-menu-item>
      </el-menu>
      <div class="aside-footer">
        <el-button text class="logout-btn" @click="handleLogout">
          <el-icon class="logout-icon"><SwitchButton /></el-icon>
          <span>退出登录</span>
        </el-button>
      </div>
    </el-aside>
    <el-main class="layout-main">
      <router-view />
    </el-main>
  </el-container>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Odometer, Message, Cellphone, Calendar, SwitchButton, Timer } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

// 断点与 PC 端窄屏一致取 768px：侧栏收成 92px 的图标 + 文字列。
// 不再压成纯图标列——手机上没有 hover 提示，只剩图标就认不出是哪一页。
const NARROW = '(max-width: 767px)'
const query = window.matchMedia(NARROW)
const collapsed = ref(query.matches)
function syncCollapsed() {
  collapsed.value = query.matches
}
onMounted(() => query.addEventListener('change', syncCollapsed))
onUnmounted(() => query.removeEventListener('change', syncCollapsed))

const activeMenu = computed(() => {
  if (route.path.startsWith('/channels')) return '/channels'
  return route.path
})

function handleLogout() {
  authStore.logout()
  router.push('/login')
}
</script>

<style scoped>
.layout-container {
  height: 100vh;
}

.layout-aside {
  background: #1d1e1f;
  color: #fff;
  display: flex;
  flex-direction: column;
}

.logo {
  padding: 20px 16px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
}

.logo h3 {
  margin: 0;
  font-size: var(--pb-font-h2);
  line-height: var(--pb-line-h2);
  color: #fff;
}

.logo .subtitle {
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
  color: rgba(255, 255, 255, 0.5);
}

.side-menu {
  border-right: none;
  background: #1d1e1f;
  flex: 1;
}

:deep(.side-menu .el-menu-item) {
  color: rgba(255, 255, 255, 0.7);
}

:deep(.side-menu .el-menu-item:hover),
:deep(.side-menu .el-menu-item.is-active) {
  color: #fff;
  background: rgba(255, 255, 255, 0.06);
}

.aside-footer {
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  padding: 8px 8px;
}

.logout-btn {
  width: 100%;
  justify-content: flex-start;
  color: rgba(255, 255, 255, 0.7);
  height: 40px;
}

.logout-btn:hover {
  color: #fff;
  background: rgba(255, 255, 255, 0.06);
}

.logout-icon {
  margin-right: 8px;
}

.layout-aside.collapsed .side-menu :deep(.el-menu-item) {
  flex-direction: column;
  justify-content: center;
  gap: 2px;
  height: auto;
  min-height: 60px;
  padding: 8px 4px;
  line-height: var(--pb-line-label);
  text-align: center;
}

.layout-aside.collapsed .side-menu :deep(.el-menu-item .el-icon) {
  margin-right: 0;
}

.layout-aside.collapsed .side-menu :deep(.el-menu-item span) {
  font-size: var(--pb-font-label);
  line-height: var(--pb-line-label);
}

.layout-aside.collapsed .logout-btn {
  flex-direction: column;
  justify-content: center;
  gap: 2px;
  height: auto;
  padding: 8px 4px;
}

.layout-aside.collapsed .logout-icon {
  margin-right: 0;
}

/* flex 子项的 min-width 默认是 auto：内容（图表、长表格）的固有宽度会把
   main 撑出视口，右侧整列被裁掉。给 0 让它老老实实收缩，宽内容自己在内部滚动。 */
.layout-main {
  background: #f5f7fa;
  padding: 20px;
  min-width: 0;
}

@media (max-width: 767px) {
  .layout-main {
    padding: 12px;
  }

  .logo {
    padding: 16px 8px;
    text-align: center;
  }

  .logo h3 {
    font-size: var(--pb-font-body);
  }
}
</style>
