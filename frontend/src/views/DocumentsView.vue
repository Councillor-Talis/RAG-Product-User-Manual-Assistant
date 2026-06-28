<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getDocuments, uploadDocument, deleteDocument } from '../api'

const docs = ref([])
const loading = ref(false)
const uploading = ref(false)
const deletingId = ref(null)

async function refresh() {
  loading.value = true
  try {
    docs.value = await getDocuments()
  } catch (e) {
    ElMessage.error('加载文档列表失败: ' + (e.message || e))
  } finally {
    loading.value = false
  }
}

// 自定义上传（覆盖 el-upload 默认行为）
async function doUpload(option) {
  uploading.value = true
  try {
    await uploadDocument(option.file)
    ElMessage.success(`《${option.file.name}》上传并入库成功`)
    refresh()
  } catch (e) {
    const msg = e.response?.data?.message || e.message || '上传失败'
    ElMessage.error('上传失败: ' + msg)
  } finally {
    uploading.value = false
  }
}

async function doDelete(row) {
  try {
    await ElMessageBox.confirm(
      `确定删除《${row.fileName}》吗？将同时从知识库中移除其向量数据，且无法恢复。`,
      '删除确认',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消', confirmButtonClass: 'el-button--danger' }
    )
  } catch {
    return // 用户取消
  }
  deletingId.value = row.id
  try {
    await deleteDocument(row.id)
    ElMessage.success(`《${row.fileName}》已删除`)
    refresh()
  } catch (e) {
    const msg = e.response?.data?.message || e.message || '删除失败'
    ElMessage.error('删除失败: ' + msg)
  } finally {
    deletingId.value = null
  }
}

const statusType = (s) => ({ COMPLETED: 'success', PROCESSING: 'warning', FAILED: 'danger' }[s] || 'info')
const statusText = (s) => ({ COMPLETED: '已完成', PROCESSING: '处理中', FAILED: '失败' }[s] || s)

function fmtSize(bytes) {
  if (bytes == null) return '-'
  if (bytes < 1024) return bytes + ' B'
  if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB'
  return (bytes / 1024 / 1024).toFixed(1) + ' MB'
}

onMounted(refresh)
</script>

<template>
  <div class="docs">
    <div class="toolbar">
      <h3>文档管理</h3>
      <div>
        <el-upload
          :show-file-list="false"
          :http-request="doUpload"
          accept=".pdf,.doc,.docx,.txt,.md,.ppt,.pptx"
          :disabled="uploading"
        >
          <el-button type="primary" :loading="uploading" :icon="uploading ? null : 'Upload'">
            {{ uploading ? '入库中...' : '上传文档' }}
          </el-button>
        </el-upload>
        <el-button :icon="'Refresh'" @click="refresh" style="margin-left: 8px">刷新</el-button>
      </div>
    </div>

    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="支持 PDF / Word / PPT / TXT / Markdown。上传后系统会自动解析、切块、向量化并存入知识库，完成后即可在「问答」页提问。"
      style="margin-bottom: 12px"
    />

    <el-table :data="docs" v-loading="loading" border stripe style="width: 100%">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="fileName" label="文件名" min-width="200" show-overflow-tooltip />
      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <el-tag :type="statusType(row.status)" effect="light">{{ statusText(row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="chunkCount" label="切块数" width="90" />
      <el-table-column label="大小" width="100">
        <template #default="{ row }">{{ fmtSize(row.fileSize) }}</template>
      </el-table-column>
      <el-table-column prop="createdAt" label="上传时间" width="180" />
      <el-table-column label="错误信息" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">
          <span style="color: var(--el-color-danger)">{{ row.errorMessage || '' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="90" fixed="right">
        <template #default="{ row }">
          <el-button
            type="danger"
            size="small"
            link
            :loading="deletingId === row.id"
            @click="doDelete(row)"
          >删除</el-button>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.docs {
  height: 100%;
  padding: 16px 24px;
  box-sizing: border-box;
  overflow: auto;
}
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}
.toolbar h3 {
  margin: 0;
}
.toolbar > div {
  display: flex;
  align-items: center;
}
</style>
