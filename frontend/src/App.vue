<script setup>
import { useRoute, useRouter } from 'vue-router'
import { computed } from 'vue'

const route = useRoute()
const router = useRouter()
const active = computed(() => route.path)

function go(path) {
  router.push(path)
}
</script>

<template>
  <el-container class="app">
    <el-header class="header">
      <div class="brand">
        <el-icon><MagicStick /></el-icon>
        <span>RAG Agent 知识库问答</span>
      </div>
      <el-menu :default-active="active" mode="horizontal" :ellipsis="false" class="nav" @select="go">
        <el-menu-item index="/chat">
          <el-icon><ChatDotRound /></el-icon> 问答
        </el-menu-item>
        <el-menu-item index="/documents">
          <el-icon><Files /></el-icon> 文档管理
        </el-menu-item>
      </el-menu>
    </el-header>
    <el-main class="main">
      <router-view />
    </el-main>
  </el-container>
</template>

<style>
html, body, #app {
  height: 100%;
  margin: 0;
}
.app {
  height: 100vh;
}
.header {
  display: flex;
  align-items: center;
  border-bottom: 1px solid var(--el-border-color);
  background: #fff;
}
.brand {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  font-size: 18px;
  margin-right: 40px;
  white-space: nowrap;
}
.nav {
  border-bottom: none;
}
.main {
  padding: 0;
  background: #f5f7fa;
  overflow: hidden;
}
</style>
