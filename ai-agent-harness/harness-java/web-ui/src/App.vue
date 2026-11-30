<script setup lang="ts">
import { RouterView, useRoute } from 'vue-router'
import { ChatDotRound, SetUp, FolderOpened } from '@element-plus/icons-vue'

const route = useRoute()
const menus = [
  { index: '/chat', title: '对话', icon: ChatDotRound },
  { index: '/tools', title: '工具', icon: SetUp },
  { index: '/sessions', title: '会话', icon: FolderOpened }
]
</script>

<template>
  <el-container class="app-shell">
    <el-aside width="200px" class="app-aside">
      <div class="brand">
        <span class="brand-mark">OC</span>
        <span class="brand-text">Harness<br />控制台</span>
      </div>
      <el-menu
        :default-active="route.path"
        router
        class="app-menu"
      >
        <el-menu-item v-for="m in menus" :key="m.index" :index="m.index">
          <el-icon><component :is="m.icon" /></el-icon>
          <span>{{ m.title }}</span>
        </el-menu-item>
      </el-menu>
    </el-aside>
    <el-container>
      <el-header class="app-header">
        OpenClaw Agent Harness · Agent 控制台
      </el-header>
      <el-main class="app-main">
        <RouterView />
      </el-main>
    </el-container>
  </el-container>
</template>

<style>
html,
body,
#app {
  height: 100%;
  margin: 0;
}
.app-shell {
  height: 100%;
}
.app-aside {
  background: #1f2d3d;
  color: #c0ccda;
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 18px 16px;
  font-weight: 600;
}
.brand-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: 8px;
  background: #409eff;
  color: #fff;
  font-size: 14px;
}
.brand-text {
  font-size: 13px;
  line-height: 1.3;
}
.app-menu {
  border-right: none;
  background: transparent;
}
.app-menu .el-menu-item {
  color: #c0ccda;
}
.app-menu .el-menu-item.is-active {
  background: #263445;
  color: #fff;
}
.app-header {
  display: flex;
  align-items: center;
  border-bottom: 1px solid #e4e7ed;
  background: #fff;
  color: #5e6d82;
  font-size: 14px;
}
.app-main {
  padding: 16px;
  background: #f5f7fa;
}
</style>
