<template>
  <el-alert type="error" :closable="false" show-icon :title="title">
    <div class="load-error-body">
      <span class="load-error-msg">{{ message }}</span>
      <el-button link type="primary" :loading="loading" @click="$emit('retry')">重试</el-button>
    </div>
  </el-alert>
</template>

<script setup lang="ts">
withDefaults(
  defineProps<{
    message: string
    title?: string
    loading?: boolean
  }>(),
  { title: '数据加载失败', loading: false }
)

defineEmits<{ retry: [] }>()
</script>

<style scoped>
.load-error-body {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.load-error-msg {
  font-size: var(--pb-font-small);
  line-height: var(--pb-line-small);
}
</style>
