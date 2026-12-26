<template>
  <div class="account-control" :class="{ compact }">
    <span class="ac-avatar" :title="displayName">{{ avatarText }}</span>
    <span v-if="!compact" class="ac-name">{{ displayName }}</span>
    <button class="icon-btn sm ac-logout" type="button" title="退出登录" aria-label="退出登录" @click="logout">
      <AppIcon name="logout" :size="15" />
    </button>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import AppIcon from './AppIcon.vue'
import { useAuthStore } from '../stores/auth'
import { useWorkspaceStore } from '../stores/workspace'

withDefaults(defineProps<{ compact?: boolean }>(), { compact: false })

const router = useRouter()
const auth = useAuthStore()
const store = useWorkspaceStore()

const displayName = computed(() => auth.profile?.nickname || auth.profile?.username || '旅行者')
const avatarText = computed(() => String(displayName.value).slice(0, 1).toUpperCase())

async function logout() {
  store.newChat()
  await auth.logout()
  router.push('/login')
}
</script>

<style scoped>
.account-control {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 4px;
  padding: 6px 8px 0;
}
.account-control.compact {
  margin-top: 0;
  padding: 0;
  gap: 4px;
}
.ac-avatar {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  background: rgba(15, 118, 110, 0.12);
  color: var(--accent);
  font-size: 13px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.compact .ac-avatar {
  width: 28px;
  height: 28px;
  font-size: 12px;
}
.ac-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-weight: 500;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ac-logout {
  flex-shrink: 0;
}
</style>
