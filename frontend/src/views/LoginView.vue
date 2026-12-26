<template>
  <div class="auth-wrap login-page">
    <div class="login-card">
      <div class="login-brand">
        <span class="login-mark"><AppIcon name="route" :size="22" :stroke-width="2.1" /></span>
        <div>
          <h1>路书工坊</h1>
          <p>和多智能体聊几句，把旅行安排妥当</p>
        </div>
      </div>

      <el-form @submit.prevent="submit" label-position="top" class="login-form">
        <el-form-item label="账号">
          <el-input v-model="username" size="large" placeholder="3~32 位账号" autocomplete="username" />
        </el-form-item>
        <el-form-item label="密码">
          <el-input
            v-model="password"
            size="large"
            type="password"
            show-password
            placeholder="至少 6 位密码"
            autocomplete="current-password"
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-form-item v-if="mode === 'register'" label="昵称（可选）">
          <el-input v-model="nickname" size="large" placeholder="怎么称呼你" />
        </el-form-item>

        <el-button type="primary" size="large" class="login-submit" native-type="submit" :loading="loading">
          {{ mode === 'login' ? '登录' : '注册并进入' }}
        </el-button>
      </el-form>

      <div class="login-switch">
        <button type="button" @click="mode = mode === 'login' ? 'register' : 'login'">
          {{ mode === 'login' ? '没有账号？注册一个' : '已有账号？返回登录' }}
        </button>
      </div>

      <div class="demo-box">
        <div class="demo-label">演示账号一键填入</div>
        <div class="demo-chips">
          <button type="button" class="demo-chip" @click="fillDemo('demo')">旅行者 · demo</button>
          <button type="button" class="demo-chip" @click="fillDemo('admin')">管理员 · admin</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppIcon from '../components/AppIcon.vue'
import { useAuthStore } from '../stores/auth'

const router = useRouter()
const auth = useAuthStore()
const mode = ref<'login' | 'register'>('login')
const username = ref('demo')
const password = ref('demo123')
const nickname = ref('')
const loading = ref(false)

function fillDemo(role: 'demo' | 'admin') {
  username.value = role
  password.value = role === 'admin' ? 'admin123' : 'demo123'
}

async function submit() {
  if (!username.value.trim() || !password.value) {
    ElMessage.warning('请输入账号和密码')
    return
  }
  loading.value = true
  try {
    if (mode.value === 'login') {
      await auth.login(username.value.trim(), password.value)
    } else {
      await auth.register(username.value.trim(), password.value, nickname.value.trim() || undefined)
    }
    router.push(auth.isAdmin ? '/admin' : '/')
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  flex-direction: column;
}
.login-card {
  width: min(400px, 100%);
  background: #fff;
  border: 1px solid rgba(15, 23, 20, 0.08);
  border-radius: 22px;
  padding: 32px 30px 24px;
  box-shadow: 0 20px 50px rgba(15, 23, 20, 0.06), 0 2px 6px rgba(15, 23, 20, 0.03);
  animation: cardIn 320ms cubic-bezier(0.16, 1, 0.3, 1);
}
.login-brand {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: 28px;
}
.login-mark {
  width: 46px;
  height: 46px;
  border-radius: 14px;
  background: var(--accent);
  color: #fff;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 6px 16px rgba(15, 118, 110, 0.22);
}
.login-brand h1 {
  margin: 0;
  font-size: 22px;
  font-weight: 650;
  color: var(--text-primary);
  letter-spacing: 0.01em;
}
.login-brand p {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--text-muted);
}
.login-form :deep(.el-form-item__label) {
  font-size: 13px;
  font-weight: 500;
  color: var(--text-secondary);
  margin-bottom: 6px;
}
.login-submit {
  width: 100%;
  margin-top: 4px;
  border-radius: 10px;
  font-weight: 600;
  letter-spacing: 0.02em;
}
.login-switch {
  margin-top: 16px;
  text-align: center;
}
.login-switch button {
  border: 0;
  background: transparent;
  color: var(--accent);
  font-size: 13px;
  cursor: pointer;
  padding: 4px 8px;
}
.login-switch button:hover { text-decoration: underline; }

.demo-box {
  margin-top: 22px;
  padding-top: 16px;
  border-top: 1px solid var(--border);
}
.demo-label {
  font-size: 11.5px;
  color: var(--text-muted);
  text-align: center;
  margin-bottom: 8px;
}
.demo-chips {
  display: flex;
  justify-content: center;
  gap: 8px;
}
.demo-chip {
  height: 28px;
  padding: 0 10px;
  border-radius: 99px;
  border: 1px solid var(--border);
  background: var(--surface-shell);
  color: var(--text-secondary);
  font-size: 12px;
  cursor: pointer;
  transition: all 150ms ease;
}
.demo-chip:hover {
  background: var(--accent-soft);
  color: var(--accent);
  border-color: rgba(15, 118, 110, 0.25);
}

@keyframes cardIn {
  from { opacity: 0; transform: translateY(12px); }
  to { opacity: 1; transform: translateY(0); }
}
</style>
