<template>
  <div class="composer-area">
    <div class="composer-shell" :class="{ focused: isFocused }">
      <div v-if="queue.length" class="queue-bar">
        <div class="queue-head">
          <span class="queue-pulse"></span>
          <span>排队消息（当前轮完成后自动发送）</span>
        </div>
        <div class="queue-items">
          <span v-for="(q, i) in queue" :key="i" class="queue-chip" :title="q">
            <span class="queue-text">{{ q }}</span>
            <button type="button" class="queue-remove" title="移出队列" @click="$emit('remove-queued', i)">
              <AppIcon name="x" :size="12" />
            </button>
          </span>
        </div>
      </div>

      <div v-if="canEditForm && activeChips.length" class="context-chips">
        <span v-for="chip in activeChips" :key="chip.key" class="ctx-chip">
          {{ chip.label }}
          <button type="button" aria-label="移除条件" @click="clearField(chip.key)">
            <AppIcon name="x" :size="11" />
          </button>
        </span>
      </div>

      <textarea
        ref="textareaRef"
        :value="modelValue"
        rows="1"
        :placeholder="placeholderText"
        @input="onInput"
        @focus="isFocused = true"
        @blur="isFocused = false"
        @keydown="onKeydown"
      ></textarea>

      <div class="composer-toolbar">
        <div class="toolbar-left">
          <el-popover
            v-if="canEditForm"
            v-model:visible="formPopoverVisible"
            placement="top-start"
            :width="440"
            trigger="click"
            popper-class="composer-form-popper"
          >
            <template #reference>
              <button class="tool-chip-btn" :class="{ active: activeChips.length > 0 || formPopoverVisible }" type="button" title="填写结构化出行条件">
                <AppIcon name="sliders" :size="14" />
                <span>出行条件</span>
                <span v-if="activeChips.length" class="cond-count">{{ activeChips.length }}</span>
              </button>
            </template>

            <div class="struct-pop">
              <div class="struct-pop-hd">
                <b>补充出行条件</b>
                <span>会与对话内容一起提交，优先级高于画像默认值</span>
              </div>
              <div class="struct-grid">
                <label>
                  <span>目的地</span>
                  <input v-model="localForm.destination" placeholder="如：杭州" maxlength="32" />
                </label>
                <label>
                  <span>天数</span>
                  <input v-model.number="localForm.days" type="number" min="1" max="14" placeholder="3" />
                </label>
                <label>
                  <span>预算上限 (¥)</span>
                  <input v-model.number="localForm.budgetLimit" type="number" min="1" max="999999" placeholder="5000" />
                </label>
                <label>
                  <span>节奏</span>
                  <select v-model="localForm.pace">
                    <option value="">跟随画像</option>
                    <option value="慢节奏">慢节奏（≤2景/日）</option>
                    <option value="适中">适中</option>
                    <option value="紧凑">紧凑</option>
                  </select>
                </label>
                <label>
                  <span>住宿档次</span>
                  <select v-model="localForm.lodgingTier">
                    <option value="">跟随画像</option>
                    <option value="经济型">经济型</option>
                    <option value="舒适型">舒适型</option>
                    <option value="豪华型">豪华型</option>
                  </select>
                </label>
                <label>
                  <span>交通方式</span>
                  <select v-model="localForm.transport">
                    <option value="公共交通">公共交通</option>
                    <option value="自驾/打车">自驾/打车</option>
                    <option value="高铁+市内交通">高铁+市内交通</option>
                  </select>
                </label>
              </div>
              <label class="struct-full">
                <span>必去景点（逗号分隔，可选）</span>
                <input v-model="localForm.mustSeeText" placeholder="如：西湖, 灵隐寺" />
              </label>
              <div class="struct-pop-ft">
                <button type="button" class="text-btn" @click="resetForm">清空条件</button>
                <button type="button" class="done-btn" @click="formPopoverVisible = false">完成</button>
              </div>
            </div>
          </el-popover>

          <el-popover placement="top-start" :width="276" trigger="click" popper-class="mode-menu-popper">
            <template #reference>
              <button class="tool-chip-btn" type="button" :disabled="modeLocked" :title="modeLocked ? '当前行程的编排模式（已有版本微调时由局部修订流程处理）' : '切换多智能体或单智能体基线'">
                <AppIcon :name="planMode === 'MULTI' ? 'layers' : 'sparkles'" :size="14" />
                <span>{{ planMode === 'MULTI' ? '多智能体' : '单智能体基线' }}</span>
                <AppIcon v-if="!modeLocked" name="chevron-down" :size="12" />
              </button>
            </template>
            <div class="mode-menu">
              <button class="mode-option" :class="{ on: planMode === 'MULTI' }" type="button" @click="selectMode('MULTI')">
                <div>
                  <div class="mo-title">多智能体协同</div>
                  <div class="mo-desc">意图、检索、排程、预算与审查五个专职代理协作，支持自反思回流</div>
                </div>
                <AppIcon v-if="planMode === 'MULTI'" name="check" :size="15" class="mo-check" />
              </button>

              <div class="exp-section">
                <button class="exp-toggle" type="button" title="用于实验对比" @click="expOpen = !expOpen">
                  <span>实验对比</span>
                  <span class="exp-hint">用于实验对比</span>
                  <AppIcon name="chevron-down" :size="13" class="exp-caret" :class="{ open: expOpen || planMode === 'SINGLE' }" />
                </button>
                <div v-show="expOpen || planMode === 'SINGLE'" class="exp-body">
                  <button class="mode-option" :class="{ on: planMode === 'SINGLE' }" type="button" @click="selectMode('SINGLE')">
                    <div>
                      <div class="mo-title">单智能体基线</div>
                      <div class="mo-desc">单次生成对照方案，不调高德工具、不做回流</div>
                    </div>
                    <AppIcon v-if="planMode === 'SINGLE'" name="check" :size="15" class="mo-check" />
                  </button>
                </div>
              </div>
              <div v-if="runtimeMeta" class="runtime-foot">
                <span class="rt-dot" :class="{ off: runtimeMeta.mock || !runtimeMeta.llmEnabled }"></span>
                {{ runtimeMeta.mock ? '高德 Mock 数据' : '高德实况 API' }} · {{ runtimeMeta.llmEnabled ? runtimeMeta.llmModel : '规则引擎' }}
              </div>
            </div>
          </el-popover>
        </div>

        <div class="toolbar-right">
          <button
            class="send-btn"
            :class="{ ready: canClickSend, busy: busy && !canClickSend }"
            type="button"
            :disabled="!canClickSend"
            :title="sendTooltip"
            aria-label="发送"
            @click="submit"
          >
            <AppIcon v-if="busy && !canClickSend" name="loader" :size="16" class="spin-icon" />
            <AppIcon v-else name="arrow-up" :size="18" :stroke-width="2.3" />
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, reactive, ref, watch } from 'vue'
import AppIcon from '../AppIcon.vue'
import type { FormFields } from '../../types/chat'
import { createEmptyForm } from '../../types/chat'

const props = defineProps<{
  modelValue: string
  planMode: string
  formFields: FormFields
  busy: boolean
  modeLocked: boolean
  canEditForm: boolean
  clarifyMode: boolean
  queue: string[]
  runtimeMeta: any
  placeholder?: string
}>()

const emit = defineEmits<{
  'update:modelValue': [v: string]
  'update:planMode': [v: string]
  'update:formFields': [v: FormFields]
  send: [text: string]
  'remove-queued': [index: number]
}>()

const textareaRef = ref<HTMLTextAreaElement | null>(null)
const isFocused = ref(false)
const formPopoverVisible = ref(false)
const expOpen = ref(false)
const localForm = reactive<FormFields>({ ...props.formFields })

watch(
  () => props.formFields,
  (v) => Object.assign(localForm, v),
  { deep: true },
)
watch(localForm, (v) => {
  emit('update:formFields', { ...v })
}, { deep: true })

const activeChips = computed(() => {
  if (!props.canEditForm) return []
  const f = props.formFields
  const chips: { key: keyof FormFields; label: string }[] = []
  if (f.destination.trim()) chips.push({ key: 'destination', label: f.destination.trim() })
  if (f.days) chips.push({ key: 'days', label: `${f.days} 天` })
  if (f.budgetLimit) chips.push({ key: 'budgetLimit', label: `预算 ¥${f.budgetLimit}` })
  if (f.pace) chips.push({ key: 'pace', label: f.pace })
  if (f.lodgingTier) chips.push({ key: 'lodgingTier', label: f.lodgingTier })
  if (f.mustSeeText.trim()) chips.push({ key: 'mustSeeText', label: `必去：${f.mustSeeText.trim()}` })
  return chips
})

const hasSendable = computed(() => {
  if (props.modelValue.trim()) return true
  return props.canEditForm && !!props.formFields.destination.trim()
})
const canClickSend = computed(() => hasSendable.value)

const placeholderText = computed(() => {
  if (props.placeholder) return props.placeholder
  if (props.clarifyMode) return '补充缺少的信息，例如：去杭州，玩 3 天…'
  if (props.busy) return '正在编排中，可继续输入消息加入队列…'
  if (props.modeLocked) return '接着微调行程，例如：第二天换成室内馆 / 预算压到 1500'
  return '告诉我目的地、天数和预算，例如：杭州 3 天，慢节奏，预算 5000…'
})

const sendTooltip = computed(() => {
  if (!canClickSend.value) return props.busy ? '正在执行中' : '输入内容后发送'
  if (props.busy) return '加入队列，当前轮完成后自动发送（Enter）'
  return '发送 · Enter（Shift+Enter 换行）'
})

function onInput(e: Event) {
  const el = e.target as HTMLTextAreaElement
  emit('update:modelValue', el.value)
  nextTick(autoResize)
}

function autoResize() {
  const el = textareaRef.value
  if (!el) return
  el.style.height = 'auto'
  el.style.height = Math.min(el.scrollHeight, 200) + 'px'
}

watch(() => props.modelValue, () => nextTick(autoResize))

function isImeEvent(e: KeyboardEvent) {
  return e.isComposing || e.key === 'Process' || e.keyCode === 229
}

function onKeydown(e: KeyboardEvent) {
  if (isImeEvent(e)) return
  if (e.key === 'Enter' && !e.shiftKey && !e.ctrlKey && !e.metaKey) {
    e.preventDefault()
    submit()
  }
}

function submit() {
  if (!canClickSend.value) return
  const text = props.modelValue.trim() || (props.canEditForm ? '' : '')
  emit('send', text)
  nextTick(autoResize)
}

function clearField(key: keyof FormFields) {
  const next = { ...props.formFields }
  if (key === 'days') next.days = undefined
  else if (key === 'budgetLimit') next.budgetLimit = undefined
  else if (key === 'transport') next.transport = '公共交通'
  else (next as any)[key] = ''
  emit('update:formFields', next)
  Object.assign(localForm, next)
}

function resetForm() {
  const clean = createEmptyForm()
  Object.assign(localForm, clean)
  emit('update:formFields', { ...clean })
}

function selectMode(m: string) {
  if (props.modeLocked) return
  emit('update:planMode', m)
}

function focus() {
  nextTick(() => {
    textareaRef.value?.focus()
    autoResize()
  })
}

defineExpose({ focus, autoResize })
</script>

<style scoped>
.composer-area {
  width: 100%;
  max-width: 768px;
  margin: 0 auto;
}
.composer-shell {
  background: #fff;
  border: 1px solid rgba(15, 23, 20, 0.12);
  border-radius: 22px;
  padding: 12px 16px 10px;
  box-shadow: 0 4px 20px rgba(15, 23, 20, 0.05), 0 1px 2px rgba(15, 23, 20, 0.04);
  transition: border-color 180ms ease, box-shadow 200ms ease;
}
.composer-shell.focused {
  border-color: rgba(15, 118, 110, 0.45);
  box-shadow: 0 6px 24px rgba(15, 23, 20, 0.06), 0 0 0 3px rgba(15, 118, 110, 0.07);
}
.composer-shell textarea {
  width: 100%;
  display: block;
  border: 0;
  outline: none;
  resize: none;
  background: transparent;
  color: var(--text-primary);
  font-family: inherit;
  font-size: 15px;
  line-height: 1.6;
  max-height: 200px;
  min-height: 25px;
  overflow-y: auto;
  padding: 2px 0 6px;
}
.composer-shell textarea::placeholder {
  color: var(--text-muted);
}

.queue-bar {
  margin: -2px -4px 8px;
  padding: 6px 8px 8px;
  border-radius: 12px;
  background: var(--surface-shell);
  border: 1px solid var(--border);
}
.queue-head {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 11.5px;
  color: var(--text-muted);
  margin-bottom: 6px;
}
.queue-pulse {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--accent);
}
.queue-items {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.queue-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  background: #fff;
  border: 1px solid var(--border-strong);
  border-radius: 8px;
  padding: 3px 6px 3px 9px;
  font-size: 12px;
  color: var(--text-primary);
}
.queue-text {
  max-width: 360px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.queue-remove {
  border: 0;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  padding: 2px;
  border-radius: 4px;
  display: inline-flex;
}
.queue-remove:hover {
  color: #dc2626;
  background: rgba(220, 38, 38, 0.06);
}

.context-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 6px;
}
.ctx-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--text-secondary);
  background: var(--surface-shell);
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 2px 6px 2px 9px;
}
.ctx-chip button {
  border: 0;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  display: inline-flex;
  padding: 2px;
  border-radius: 4px;
}
.ctx-chip button:hover {
  color: #dc2626;
  background: rgba(0, 0, 0, 0.04);
}

.composer-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 4px;
}
.toolbar-left {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.tool-chip-btn {
  height: 30px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: 99px;
  background: #fff;
  color: var(--text-secondary);
  font-size: 12.5px;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  transition: all 150ms ease;
}
.tool-chip-btn:hover:not(:disabled) {
  background: var(--surface-shell);
  color: var(--text-primary);
  border-color: var(--border-strong);
}
.tool-chip-btn.active {
  background: var(--accent-soft);
  color: var(--accent);
  border-color: rgba(15, 118, 110, 0.2);
}
.tool-chip-btn:disabled {
  cursor: default;
  opacity: 0.8;
}
.cond-count {
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 99px;
  background: var(--accent);
  color: #fff;
  font-size: 10.5px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.toolbar-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.send-btn {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  border: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: #e8eceb;
  color: #9aa3a1;
  cursor: not-allowed;
  transition: background-color 180ms ease, color 180ms ease, transform 140ms ease, box-shadow 180ms ease;
}
.send-btn.ready {
  background: var(--accent);
  color: #fff;
  cursor: pointer;
  box-shadow: 0 2px 8px rgba(15, 118, 110, 0.25);
}
.send-btn.ready:hover {
  background: var(--accent-hover);
  transform: translateY(-1px);
}
.send-btn.ready:active {
  transform: scale(0.94);
}
.send-btn.busy {
  background: var(--accent-soft);
  color: var(--accent);
}
.struct-pop {
  color: var(--text-primary);
}
.struct-pop-hd {
  display: flex;
  flex-direction: column;
  gap: 3px;
  margin-bottom: 12px;
}
.struct-pop-hd b {
  font-size: 13.5px;
}
.struct-pop-hd span {
  font-size: 11.5px;
  color: var(--text-muted);
}
.struct-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.struct-grid label,
.struct-full {
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 12px;
  color: var(--text-secondary);
}
.struct-full {
  margin-top: 10px;
}
.struct-pop input,
.struct-pop select {
  height: 32px;
  border: 1px solid var(--border-strong);
  border-radius: 8px;
  background: #fff;
  color: var(--text-primary);
  padding: 0 9px;
  font: inherit;
  font-size: 12.5px;
  outline: none;
  width: 100%;
  box-sizing: border-box;
  transition: border-color 150ms ease, box-shadow 150ms ease;
}
.struct-pop input:focus,
.struct-pop select:focus {
  border-color: var(--accent);
  box-shadow: 0 0 0 2px rgba(15, 118, 110, 0.1);
}
.struct-pop-ft {
  margin-top: 14px;
  padding-top: 10px;
  border-top: 1px solid var(--border);
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.text-btn {
  border: 0;
  background: transparent;
  color: var(--text-muted);
  font-size: 12px;
  cursor: pointer;
  padding: 4px 6px;
}
.text-btn:hover { color: #dc2626; }
.done-btn {
  height: 30px;
  padding: 0 14px;
  border: 0;
  border-radius: 8px;
  background: var(--accent);
  color: #fff;
  font-size: 12.5px;
  font-family: inherit;
  cursor: pointer;
}
.done-btn:hover { background: var(--accent-hover); }

.mode-menu {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.mode-option {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  text-align: left;
  border: 0;
  background: transparent;
  border-radius: 10px;
  padding: 9px 10px;
  cursor: pointer;
  font-family: inherit;
  color: var(--text-primary);
  transition: background-color 140ms ease;
}
.exp-toggle {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 6px;
  border: 0;
  background: transparent;
  border-radius: 8px;
  padding: 7px 10px;
  font-size: 12px;
  font-weight: 500;
  color: var(--text-secondary);
  font-family: inherit;
  cursor: pointer;
  transition: background-color 140ms ease;
}
.exp-toggle:hover { background: var(--surface-shell); color: var(--text-primary); }
.exp-hint {
  margin-left: auto;
  font-size: 11px;
  font-weight: 400;
  color: var(--text-muted);
}
.exp-caret {
  color: var(--text-muted);
  transition: transform 160ms ease;
}
.exp-caret.open { transform: rotate(180deg); }
.exp-body {
  margin-top: 2px;
  padding-left: 8px;
  border-left: 2px solid var(--border);
  margin-left: 10px;
}
.mode-option:hover { background: var(--surface-shell); }
.mode-option.on { background: var(--accent-soft); }
.mo-title {
  font-size: 13px;
  font-weight: 550;
}
.mo-desc {
  margin-top: 3px;
  font-size: 11.5px;
  color: var(--text-secondary);
  line-height: 1.5;
}
.mo-check {
  color: var(--accent);
  flex-shrink: 0;
  margin-top: 2px;
}
.runtime-foot {
  margin-top: 6px;
  padding: 8px 10px 2px;
  border-top: 1px solid var(--border);
  font-size: 11px;
  color: var(--text-muted);
  display: flex;
  align-items: center;
  gap: 6px;
}
.rt-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--accent);
}
.rt-dot.off {
  background: #d97706;
}

.spin-icon {
  animation: spin 1.1s linear infinite;
}
@keyframes spin {
  to { transform: rotate(360deg); }
}

@media (max-width: 640px) {
  .struct-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
