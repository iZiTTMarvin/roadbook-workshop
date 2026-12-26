<template>
  <div class="page" style="max-width:620px">
    <h2 style="font-family:var(--font-serif);margin-top:0">出行偏好画像</h2>
    <p style="color:var(--ink-soft);font-size:13px;margin-bottom:20px">
      以下长期偏好会在提交规划时自动注入主智能体（IntentRouter），表单或自然语言显式指定时会优先覆盖。
    </p>
    <el-form label-position="top" class="panel" style="padding:20px">
      <el-form-item label="同行结构">
        <el-select v-model="form.companions" style="width:100%">
          <el-option v-for="o in companionOptions" :key="o" :label="o" :value="o" />
        </el-select>
      </el-form-item>
      <el-form-item label="出行节奏">
        <el-radio-group v-model="form.pace">
          <el-radio-button value="慢节奏">慢节奏（≤2景/日）</el-radio-button>
          <el-radio-button value="适中">适中</el-radio-button>
          <el-radio-button value="紧凑">紧凑</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item label="住宿档次">
        <el-radio-group v-model="form.lodgingTier">
          <el-radio-button value="经济型">经济型</el-radio-button>
          <el-radio-button value="舒适型">舒适型</el-radio-button>
          <el-radio-button value="豪华型">豪华型</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item label="饮食偏好 / 忌口">
        <el-input v-model="form.diet" placeholder="如：无忌口、不吃辣、清真、素食" maxlength="64" />
      </el-form-item>
      <el-form-item label="兴趣标签">
        <el-checkbox-group v-model="form.interests">
          <el-checkbox v-for="tag in interestOptions" :key="tag" :value="tag">{{ tag }}</el-checkbox>
        </el-checkbox-group>
      </el-form-item>
      <el-button type="primary" :loading="saving" @click="save">保存画像</el-button>
    </el-form>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '../stores/auth'
import { api } from '../api'

const companionOptions = ['独行', '情侣', '朋友结伴', '亲子', '带老人']
const interestOptions = ['自然风景', '历史人文', '博物馆展馆', '地道美食', '城市漫步', '摄影打卡', '休闲度假']

const auth = useAuthStore()
const saving = ref(false)
const form = ref({
  companions: '情侣',
  pace: '适中',
  lodgingTier: '舒适型',
  diet: '无忌口',
  interests: ['自然风景', '地道美食'] as string[],
})

onMounted(() => {
  if (auth.profile?.preference) {
    const p = auth.profile.preference
    form.value = {
      companions: p.companions || '情侣',
      pace: p.pace || '适中',
      lodgingTier: p.lodgingTier || '舒适型',
      diet: p.diet || '无忌口',
      interests: Array.isArray(p.interests) ? [...p.interests] : ['自然风景', '地道美食'],
    }
  }
})

async function save() {
  saving.value = true
  try {
    await api.savePreference(form.value)
    await auth.fetchMe()
    ElMessage.success('出行画像已更新')
  } finally {
    saving.value = false
  }
}
</script>
