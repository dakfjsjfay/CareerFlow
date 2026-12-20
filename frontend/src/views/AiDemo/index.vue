<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { demoChat, getDemoClientToken, type DemoChatMessage } from '@/api/aiDemo'

interface ChatItem extends DemoChatMessage {
  extracted?: Record<string, unknown> | null
}

const messages = ref<ChatItem[]>([
  {
    role: 'assistant',
    content:
      '你好，我是 CareerFlow-AI 的求职助手。这里是免登录体验区：和我聊聊你的经历，我会实时把对话中的关键信息结构化展示在右侧。体验数据不会保存，也不会访问任何真实用户档案。',
  },
])
const input = ref('')
const sending = ref(false)
const listRef = ref<HTMLElement | null>(null)

const clientToken = getDemoClientToken()

function errorMessage(error: unknown, fallback: string): string {
  const err = error as { response?: { data?: { message?: string } } }
  return err.response?.data?.message || fallback
}

async function scrollToBottom(): Promise<void> {
  await nextTick()
  if (listRef.value) {
    listRef.value.scrollTop = listRef.value.scrollHeight
  }
}

async function send(): Promise<void> {
  const text = input.value.trim()
  if (!text) return
  if (text.length > 1000) {
    ElMessage.warning('单条消息不能超过 1000 字')
    return
  }
  messages.value.push({ role: 'user', content: text })
  input.value = ''
  sending.value = true
  void scrollToBottom()
  try {
    const history = messages.value
      .slice(-20)
      .map((m) => ({ role: m.role, content: m.content }))
    const res = await demoChat({ clientToken, message: text, history })
    messages.value.push({
      role: 'assistant',
      content: res.data.reply,
      extracted: res.data.extracted,
    })
  } catch (error) {
    messages.value.pop()
    input.value = text
    ElMessage.error(errorMessage(error, '发送失败，请稍后再试'))
  } finally {
    sending.value = false
    void scrollToBottom()
  }
}

const latestExtracted = (): Record<string, unknown> | null => {
  for (let i = messages.value.length - 1; i >= 0; i--) {
    const item = messages.value[i]
    if (item.extracted && Object.keys(item.extracted).length > 0) {
      return item.extracted
    }
  }
  return null
}

function pretty(value: unknown): string {
  return JSON.stringify(value, null, 2)
}
</script>

<template>
  <div class="demo-page">
    <header class="demo-head">
      <div>
        <p class="brand">CareerFlow-AI</p>
        <h1>AI 对话体验</h1>
        <p class="subtitle">
          免登录演示：AI 多轮对话与结构化信息提取。体验数据不落库，不访问真实用户档案，也不执行真实投递。
        </p>
      </div>
      <el-tag effect="plain" type="warning" size="large">演示环境</el-tag>
    </header>

    <div class="demo-body">
      <section class="chat-panel">
        <div ref="listRef" class="message-list" data-testid="demo-messages">
          <div
            v-for="(item, index) in messages"
            :key="index"
            class="message-row"
            :class="item.role"
          >
            <div class="bubble">
              <p>{{ item.content }}</p>
            </div>
          </div>
          <div v-if="sending" class="message-row assistant">
            <div class="bubble thinking">正在思考…</div>
          </div>
        </div>
        <div class="input-bar">
          <el-input
            v-model="input"
            type="textarea"
            :rows="2"
            maxlength="1000"
            placeholder="介绍一下你的经历，例如：我在校期间做过一个 Spring Boot 的二手交易项目…"
            @keydown.enter.exact.prevent="send"
          />
          <el-button
            type="primary"
            :loading="sending"
            :disabled="!input.trim()"
            data-testid="demo-send"
            @click="send"
          >
            发送
          </el-button>
        </div>
        <p class="limit-hint">限流：单访客 30 次/天 · 单 IP 10 次/分钟 · 单条消息 ≤1000 字</p>
      </section>

      <aside class="extract-panel">
        <h3>结构化提取结果</h3>
        <p class="extract-hint">AI 从对话中识别出的候选信息（仅展示，正式产品需用户确认后才会写入档案）</p>
        <template v-if="latestExtracted()">
          <pre class="extract-json" data-testid="demo-extracted">{{ pretty(latestExtracted()) }}</pre>
        </template>
        <el-empty v-else description="继续对话后这里会展示提取结果" :image-size="80" />
      </aside>
    </div>
  </div>
</template>

<style scoped>
.demo-page {
  min-height: 100vh;
  background: #f7f6f4;
  padding: 32px clamp(20px, 6vw, 80px) 48px;
}

.demo-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  max-width: 1120px;
  margin: 0 auto 24px;
}

.brand {
  font-size: 12px;
  letter-spacing: 2px;
  color: #2f6fed;
  font-weight: 700;
  margin-bottom: 6px;
}

.demo-head h1 {
  font-size: 26px;
  color: #2b2a28;
}

.subtitle {
  margin-top: 8px;
  font-size: 13px;
  color: #6f6c68;
  max-width: 640px;
  line-height: 1.7;
}

.demo-body {
  display: grid;
  grid-template-columns: minmax(0, 3fr) minmax(280px, 2fr);
  gap: 20px;
  max-width: 1120px;
  margin: 0 auto;
}

@media (max-width: 900px) {
  .demo-body {
    grid-template-columns: 1fr;
  }
}

.chat-panel {
  display: flex;
  flex-direction: column;
  background: #fff;
  border: 1px solid #e7e4e0;
  border-radius: 12px;
  padding: 16px;
}

.message-list {
  flex: 1;
  min-height: 380px;
  max-height: 52vh;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-right: 4px;
}

.message-row {
  display: flex;
}

.message-row.user {
  justify-content: flex-end;
}

.bubble {
  max-width: 78%;
  padding: 10px 14px;
  border-radius: 10px;
  font-size: 14px;
  line-height: 1.7;
  white-space: pre-wrap;
}

.message-row.assistant .bubble {
  background: #f2f4f8;
  color: #2b2a28;
  border-top-left-radius: 2px;
}

.message-row.user .bubble {
  background: #2f6fed;
  color: #fff;
  border-top-right-radius: 2px;
}

.bubble.thinking {
  color: #6f6c68;
}

.input-bar {
  display: flex;
  gap: 10px;
  align-items: flex-end;
  margin-top: 14px;
}

.limit-hint {
  margin-top: 8px;
  font-size: 12px;
  color: #9a968f;
}

.extract-panel {
  background: #fff;
  border: 1px solid #e7e4e0;
  border-radius: 12px;
  padding: 16px;
}

.extract-panel h3 {
  font-size: 15px;
  color: #2b2a28;
}

.extract-hint {
  margin: 8px 0 12px;
  font-size: 12px;
  color: #6f6c68;
  line-height: 1.6;
}

.extract-json {
  background: #faf9f7;
  border: 1px solid #e7e4e0;
  border-radius: 8px;
  padding: 12px;
  font-size: 12px;
  line-height: 1.7;
  max-height: 46vh;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
