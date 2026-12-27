<template>
  <div class="not-found">
    <el-empty description="页面不存在">
      <el-button type="primary" @click="router.push('/dashboard')">返回概览</el-button>
    </el-empty>
  </div>
</template>

<script setup lang="ts">
import { useRouter } from 'vue-router'
const router = useRouter()
</script>

<style scoped>
.not-found { padding: 60px 0; }
</style>
