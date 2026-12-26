<template>
  <article class="chat-turn" :class="['turn-' + turn.status, { 'is-latest': isLatestTurn }]">
    <div class="user-row">
      <div class="user-bubble-wrap">
        <div class="user-bubble">{{ turn.userText }}</div>
        <button class="bubble-action" type="button" title="复制" @click="copy(turn.userText, 'user')">
          <AppIcon :name="copiedKey === 'user' ? 'check' : 'copy'" :size="13" />
        </button>
      </div>
    </div>

    <div class="assistant-block">
      <RunActivity :turn="turn" />

      <template v-if="turn.status === 'running' && !turn.events.length">
        <div class="assistant-pending">
          <span class="pending-dots"><i></i><i></i><i></i></span>
        </div>
      </template>

      <template v-else-if="turn.status === 'clarify'">
        <div class="md-body" v-html="assistantHtml"></div>
        <div v-if="turn.clarifyQuestions.length" class="clarify-box">
          <button
            v-for="(q, i) in turn.clarifyQuestions"
            :key="i"
            type="button"
            class="clarify-q"
            title="点击后在下方输入框补充"
            @click="$emit('focus-composer')"
          >
            <span class="q-num">{{ i + 1 }}</span>
            <span class="q-text">{{ q }}</span>
            <AppIcon name="chevron-right" :size="14" class="q-arrow" />
          </button>
        </div>
      </template>

      <template v-else-if="turn.status === 'ready' || turn.status === 'warn'">
        <div class="md-body" v-html="assistantHtml"></div>

        <PlanArtifactCard
          v-if="versionObj"
          :version-obj="versionObj"
          :task-id="taskId"
          :is-current="isCurrentVersion"
          :versions-count="versions.length"
          :fallback-city="city"
        />

        <div class="turn-actions">
          <button class="turn-act-icon" type="button" title="复制" @click="copy(plainSummary, 'agent')">
            <AppIcon :name="copiedKey === 'agent' ? 'check' : 'copy'" :size="14" />
          </button>
          <button
            v-if="versionObj"
            class="turn-act-icon"
            type="button"
            title="在侧栏查看"
            @click="store.openCanvas(taskId, turn.versionNo, 'plan')"
          >
            <AppIcon name="panel-right" :size="14" />
          </button>
          <button
            v-if="versions.length > 1"
            class="turn-act-icon"
            type="button"
            title="版本对比"
            @click="store.openDiff(taskId)"
          >
            <AppIcon name="git-compare" :size="14" />
          </button>
        </div>
      </template>

      <template v-else-if="turn.status === 'failed'">
        <div class="failed-box">
          <AppIcon name="alert-circle" :size="16" />
          <div class="failed-text">{{ turn.errorMessage || '这次没有规划成功，请调整描述后重试' }}</div>
          <button class="retry-icon-btn" type="button" title="填入输入框重试" @click="$emit('fill-composer', turn.userText)">
            <AppIcon name="arrow-right" :size="14" />
          </button>
        </div>
      </template>
    </div>
  </article>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import AppIcon from '../AppIcon.vue'
import RunActivity from './RunActivity.vue'
import PlanArtifactCard from './PlanArtifactCard.vue'
import { useWorkspaceStore } from '../../stores/workspace'
import type { ConversationTurn } from '../../types/chat'
import { buildAssistantMarkdown } from '../../utils/turnView'
import { renderMarkdown } from '../../utils/markdown'

const props = defineProps<{
  turn: ConversationTurn
  taskId: string
  versions: any[]
  isLatestTurn: boolean
  anyBusy?: boolean
  city?: string
}>()

defineEmits<{
  'fill-composer': [text: string]
  'focus-composer': []
}>()

const store = useWorkspaceStore()
const copiedKey = ref('')

const versionObj = computed(() => props.versions.find((v) => v.versionNo === props.turn.versionNo))
const latestVersionNo = computed(() => props.versions.length ? props.versions[props.versions.length - 1].versionNo : 0)
const isCurrentVersion = computed(() => props.turn.versionNo != null && Number(props.turn.versionNo) === Number(latestVersionNo.value))

const rawMarkdown = computed(() => buildAssistantMarkdown(props.turn, props.versions))
const assistantHtml = computed(() => renderMarkdown(rawMarkdown.value))
const plainSummary = computed(() => rawMarkdown.value.replace(/\*\*/g, ''))

async function copy(text: string, key: string) {
  try {
    await navigator.clipboard.writeText(text)
  } catch {
    const ta = document.createElement('textarea')
    ta.value = text
    document.body.appendChild(ta)
    ta.select()
    document.execCommand('copy')
    ta.remove()
  }
  copiedKey.value = key
  window.setTimeout(() => {
    if (copiedKey.value === key) copiedKey.value = ''
  }, 1600)
}
</script>

<style scoped>
.chat-turn {
  margin-bottom: 26px;
  animation: turnIn 260ms cubic-bezier(0.16, 1, 0.3, 1);
}
.user-row {
  display: flex;
  justify-content: flex-end;
  margin-bottom: 12px;
}
.user-bubble-wrap {
  position: relative;
  max-width: min(78%, 600px);
}
.user-bubble {
  background: #f2f4f3;
  color: var(--text-primary);
  font-size: 14.5px;
  line-height: 1.6;
  padding: 9px 14px;
  border-radius: 18px 18px 5px 18px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.bubble-action {
  position: absolute;
  left: -32px;
  bottom: 6px;
  width: 26px;
  height: 26px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: var(--text-muted);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  opacity: 0;
  transition: opacity 150ms ease, background-color 150ms ease, color 150ms ease;
}
.user-bubble-wrap:hover .bubble-action,
.bubble-action:focus-visible {
  opacity: 1;
}
.bubble-action:hover {
  background: var(--surface-hover);
  color: var(--text-primary);
}

.assistant-block {
  position: relative;
  padding-left: 2px;
}
.assistant-pending {
  padding: 2px 0 4px;
}
.pending-dots {
  display: inline-flex;
  gap: 5px;
  align-items: center;
}
.pending-dots i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--accent);
  opacity: 0.35;
  animation: bounceDot 1.2s ease-in-out infinite;
}
.pending-dots i:nth-child(2) { animation-delay: 0.15s; }
.pending-dots i:nth-child(3) { animation-delay: 0.3s; }

.clarify-box {
  margin-top: 8px;
  max-width: 520px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: #fff;
  overflow: hidden;
}
.clarify-q {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 0;
  background: transparent;
  text-align: left;
  font-family: inherit;
  font-size: 13.5px;
  color: var(--text-primary);
  cursor: pointer;
  transition: background-color 140ms ease;
}
.clarify-q + .clarify-q {
  border-top: 1px solid var(--border);
}
.clarify-q:hover {
  background: var(--surface-shell);
}
.q-num {
  width: 19px;
  height: 19px;
  border-radius: 50%;
  background: var(--accent-soft);
  color: var(--accent);
  font-size: 11px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.q-text {
  flex: 1;
  min-width: 0;
  line-height: 1.55;
}
.q-arrow {
  color: var(--text-muted);
  opacity: 0;
  transform: translateX(-4px);
  transition: opacity 150ms ease, transform 150ms ease;
  flex-shrink: 0;
}
.clarify-q:hover .q-arrow {
  opacity: 1;
  transform: translateX(0);
}

.turn-actions {
  position: absolute;
  right: 0;
  bottom: -10px;
  display: flex;
  align-items: center;
  gap: 2px;
  padding: 2px 3px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.94);
  border: 1px solid var(--border);
  box-shadow: 0 2px 8px rgba(15, 23, 20, 0.05);
  opacity: 0;
  transform: translateY(4px);
  pointer-events: none;
  transition: opacity 160ms ease, transform 160ms ease;
}
.chat-turn:hover .turn-actions,
.chat-turn:focus-within .turn-actions {
  opacity: 1;
  transform: translateY(0);
  pointer-events: auto;
}
.turn-act-icon {
  width: 26px;
  height: 26px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--text-muted);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background-color 130ms ease, color 130ms ease;
}
.turn-act-icon:hover {
  background: var(--surface-hover);
  color: var(--text-primary);
}

.failed-box {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 10px 12px;
  border-radius: 11px;
  background: rgba(220, 38, 38, 0.04);
  color: #b91c1c;
  font-size: 13px;
}
.failed-text { flex: 1; line-height: 1.5; }
.retry-icon-btn {
  width: 28px;
  height: 28px;
  border: 0;
  border-radius: 7px;
  background: #fff;
  color: #b91c1c;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}

@keyframes turnIn {
  from { opacity: 0; transform: translateY(8px); }
  to { opacity: 1; transform: translateY(0); }
}
@keyframes bounceDot {
  0%, 80%, 100% { opacity: 0.3; transform: translateY(0); }
  40% { opacity: 1; transform: translateY(-3px); }
}

@media (hover: none) {
  .turn-actions {
    position: static;
    opacity: 0.85;
    transform: none;
    pointer-events: auto;
    width: fit-content;
    margin-top: 6px;
    box-shadow: none;
  }
  .bubble-action { display: none; }
}
</style>
