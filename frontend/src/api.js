import axios from 'axios'

const http = axios.create({ baseURL: '/api', timeout: 30000 })

// ===== 文档 =====
export function getDocuments() {
  return http.get('/documents').then((r) => r.data)
}

export function uploadDocument(file, onProgress) {
  const form = new FormData()
  form.append('file', file)
  return http.post('/documents/upload', form, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 120000, // 大文件解析+向量化较慢
    onUploadProgress: onProgress,
  }).then((r) => r.data)
}

export function deleteDocument(id) {
  return http.delete(`/documents/${id}`).then((r) => r.data)
}

// ===== 会话 =====
export function getConversations() {
  return http.get('/chat/conversations').then((r) => r.data)
}

export function getMessages(conversationId) {
  return http.get(`/chat/conversations/${conversationId}/messages`).then((r) => r.data)
}

/**
 * 发起流式问答。EventSource 不支持 POST，故用 fetch 读 ReadableStream 手动解析 SSE。
 * handlers: { onMeta, onSources, onToken, onDone, onError }
 * 返回一个可调用的 abort 函数。
 */
export function streamChat({ conversationId, question }, handlers = {}) {
  const controller = new AbortController()

  fetch('/api/chat', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ conversationId, question }),
    signal: controller.signal,
  })
    .then(async (resp) => {
      if (!resp.ok) {
        const text = await resp.text()
        throw new Error(`HTTP ${resp.status}: ${text}`)
      }
      const reader = resp.body.getReader()
      const decoder = new TextDecoder('utf-8')
      let buffer = ''

      while (true) {
        const { value, done } = await reader.read()
        if (done) break
        buffer += decoder.decode(value, { stream: true })

        // SSE 事件以空行分隔
        let idx
        while ((idx = buffer.indexOf('\n\n')) !== -1) {
          const rawEvent = buffer.slice(0, idx)
          buffer = buffer.slice(idx + 2)
          dispatchEvent(rawEvent, handlers)
        }
      }
    })
    .catch((err) => {
      if (err.name !== 'AbortError') {
        handlers.onError && handlers.onError(err.message || String(err))
      }
    })

  return () => controller.abort()
}

function dispatchEvent(rawEvent, handlers) {
  let event = 'message'
  let dataStr = ''
  for (const line of rawEvent.split('\n')) {
    if (line.startsWith('event:')) event = line.slice(6).trim()
    else if (line.startsWith('data:')) dataStr += line.slice(5).trim()
  }
  if (!dataStr) return
  let data
  try {
    data = JSON.parse(dataStr)
  } catch {
    data = dataStr
  }
  switch (event) {
    case 'meta':
      handlers.onMeta && handlers.onMeta(data)
      break
    case 'sources':
      handlers.onSources && handlers.onSources(data)
      break
    case 'token':
      handlers.onToken && handlers.onToken(data.text ?? '')
      break
    case 'done':
      handlers.onDone && handlers.onDone()
      break
    case 'error':
      handlers.onError && handlers.onError(data.message || '生成失败')
      break
  }
}
