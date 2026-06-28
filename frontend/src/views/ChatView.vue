<script setup>
import { ref, onMounted, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import { getConversations, getMessages, streamChat } from '../api'

const conversations = ref([])
const currentConvId = ref(null)
const messages = ref([]) // { role, content, sources: [] }
const input = ref('')
const streaming = ref(false)
const scrollRef = ref(null)
let abortFn = null

async function loadConversations() {
  try {
    conversations.value = await getConversations()
  } catch (e) {
    ElMessage.error('加载会话失败: ' + (e.message || e))
  }
}

function normalizeSources(raw) {
  if (!raw) return []
  if (Array.isArray(raw)) return raw
  try {
    return JSON.parse(raw)
  } catch {
    return []
  }
}

async function openConversation(id) {
  if (streaming.value) return
  currentConvId.value = id
  try {
    const list = await getMessages(id)
    messages.value = list.map((m) => ({
      role: m.role,
      content: m.content,
      sources: m.role === 'ASSISTANT' ? normalizeSources(m.sources) : [],
    }))
    scrollToBottom()
  } catch (e) {
    ElMessage.error('加载消息失败: ' + (e.message || e))
  }
}

function newConversation() {
  if (streaming.value) return
  currentConvId.value = null
  messages.value = []
}

function scrollToBottom() {
  nextTick(() => {
    const el = scrollRef.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

function send() {
  const q = input.value.trim()
  if (!q || streaming.value) return
  input.value = ''

  messages.value.push({ role: 'USER', content: q, sources: [] })
  const assistant = { role: 'ASSISTANT', content: '', sources: [], pending: true }
  messages.value.push(assistant)
  scrollToBottom()
  streaming.value = true

  abortFn = streamChat(
    { conversationId: currentConvId.value, question: q },
    {
      onMeta: (data) => {
        // 新会话：记录 id 并刷新左侧列表
        if (currentConvId.value == null && data.conversationId) {
          currentConvId.value = data.conversationId
          loadConversations()
        }
      },
      onSources: (list) => {
        assistant.sources = list || []
      },
      onToken: (text) => {
        assistant.pending = false
        assistant.content += text
        scrollToBottom()
      },
      onDone: () => {
        assistant.pending = false
        streaming.value = false
        loadConversations() // 刷新标题/排序
      },
      onError: (msg) => {
        assistant.pending = false
        assistant.content += `\n\n[出错] ${msg}`
        streaming.value = false
        ElMessage.error(msg)
      },
    }
  )
}

function stop() {
  if (abortFn) abortFn()
  streaming.value = false
}

function onKeydown(e) {
  if (e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    send()
  }
}

onMounted(loadConversations)
</script>

<template>
  <div class="chat">
    <!-- 左侧会话列表 -->
    <aside class="sidebar">
      <el-button type="primary" :icon="'Plus'" class="new-btn" @click="newConversation">
        新建会话
      </el-button>
      <div class="conv-list">
        <div
          v-for="c in conversations"
          :key="c.id"
          class="conv-item"
          :class="{ active: c.id === currentConvId }"
          @click="openConversation(c.id)"
        >
          <el-icon><ChatLineRound /></el-icon>
          <span class="conv-title">{{ c.title || '未命名会话' }}</span>
        </div>
        <el-empty v-if="conversations.length === 0" description="暂无会话" :image-size="60" />
      </div>
    </aside>

    <!-- 主对话区 -->
    <section class="conversation">
      <div ref="scrollRef" class="messages">
        <el-empty
          v-if="messages.length === 0"
          description="向知识库提问，例如「员工的年假有多少天？」"
          :image-size="100"
        />
        <div v-for="(m, i) in messages" :key="i" class="msg-row" :class="m.role.toLowerCase()">
          <div class="avatar">
            <el-icon v-if="m.role === 'USER'"><User /></el-icon>
            <el-icon v-else><MagicStick /></el-icon>
          </div>
          <div class="bubble">
            <span v-if="m.pending" class="typing">思考中…</span>
            <div v-else class="content">{{ m.content }}</div>
            <!-- 引用来源 -->
            <el-collapse v-if="m.sources && m.sources.length" class="sources">
              <el-collapse-item :title="`引用来源 (${m.sources.length})`">
                <div v-for="(s, si) in m.sources" :key="si" class="source-item">
                  <div class="source-head">
                    <el-tag size="small" type="info">{{ s.fileName || '未知文件' }}</el-tag>
                    <span class="score">相关度 {{ (s.score ?? 0).toFixed(3) }}</span>
                  </div>
                  <div class="snippet">{{ s.snippet }}</div>
                </div>
              </el-collapse-item>
            </el-collapse>
          </div>
        </div>
      </div>

      <!-- 输入区 -->
      <div class="composer">
        <el-input
          v-model="input"
          type="textarea"
          :rows="2"
          resize="none"
          placeholder="输入问题，Enter 发送，Shift+Enter 换行"
          @keydown="onKeydown"
        />
        <el-button v-if="!streaming" type="primary" :icon="'Promotion'" @click="send">发送</el-button>
        <el-button v-else type="danger" @click="stop">停止</el-button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.chat {
  display: flex;
  height: 100%;
}
.sidebar {
  width: 240px;
  border-right: 1px solid var(--el-border-color);
  background: #fff;
  display: flex;
  flex-direction: column;
  padding: 12px;
  box-sizing: border-box;
}
.new-btn {
  width: 100%;
  margin-bottom: 12px;
}
.conv-list {
  flex: 1;
  overflow-y: auto;
}
.conv-item {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  border-radius: 6px;
  cursor: pointer;
  margin-bottom: 4px;
  color: var(--el-text-color-regular);
}
.conv-item:hover {
  background: var(--el-fill-color-light);
}
.conv-item.active {
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
}
.conv-title {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.conversation {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.messages {
  flex: 1;
  overflow-y: auto;
  padding: 24px;
}
.msg-row {
  display: flex;
  gap: 12px;
  margin-bottom: 20px;
  max-width: 820px;
}
.msg-row.user {
  flex-direction: row-reverse;
  margin-left: auto;
}
.avatar {
  width: 36px;
  height: 36px;
  border-radius: 8px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  flex-shrink: 0;
}
.msg-row.user .avatar {
  background: var(--el-color-primary);
}
.msg-row.assistant .avatar {
  background: #7c3aed;
}
.bubble {
  background: #fff;
  border-radius: 10px;
  padding: 12px 14px;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.08);
  min-width: 0;
}
.msg-row.user .bubble {
  background: var(--el-color-primary-light-9);
}
.content {
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.6;
}
.typing {
  color: var(--el-text-color-secondary);
}
.sources {
  margin-top: 8px;
}
.source-item {
  padding: 6px 0;
  border-bottom: 1px dashed var(--el-border-color-lighter);
}
.source-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}
.score {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.snippet {
  font-size: 13px;
  color: var(--el-text-color-regular);
  white-space: pre-wrap;
  line-height: 1.5;
}
.composer {
  display: flex;
  gap: 8px;
  padding: 12px 24px;
  border-top: 1px solid var(--el-border-color);
  background: #fff;
  align-items: flex-end;
}
.composer .el-button {
  height: 54px;
}
</style>
