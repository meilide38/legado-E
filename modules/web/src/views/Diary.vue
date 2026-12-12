<template>
  <main class="chat-page">
    <header class="chat-tools">
      <button class="back-link" type="button" @click="closeDiary">‹ 返回阅读</button>
      <div class="tool-fields">
        <input v-model="keyword" class="search-input" type="search" placeholder="搜索聊天记录" aria-label="搜索日记" />
        <input v-model="dayFilter" class="date-input" type="date" aria-label="按日期查看日记" />
      </div>
      <button class="sync-button" type="button" @click="syncDiary">同步</button>
    </header>
    <p v-if="loadError" class="load-error">{{ loadError }}</p>
    <section class="message-list">
      <div v-if="!visibleEntries.length" class="empty-state">
        <div class="empty-icon">✎</div>
        <p>{{ entries.length ? '没有找到匹配的记录' : '还没有聊天记录，写下今天的第一句话吧。' }}</p>
      </div>
      <article v-for="entry in visibleEntries.slice().reverse()" :key="entry.id" class="message-row">
        <div class="message-date">{{ formatDate(entry.createdAt) }}</div>
        <div class="message-content">
          <div class="message-bubble">
            <p v-if="entry.content" class="message-text">{{ entry.content }}</p>
            <template v-if="entry.kind === 'attachment'">
              <img v-if="entry.mimeType?.startsWith('image/') && mediaUrls[entry.id]" :src="mediaUrls[entry.id]" class="message-image" />
              <video v-else-if="entry.mimeType?.startsWith('video/') && mediaUrls[entry.id]" :src="mediaUrls[entry.id]" class="message-video" controls playsinline />
              <audio v-else-if="entry.mimeType?.startsWith('audio/') && mediaUrls[entry.id]" :src="mediaUrls[entry.id]" controls class="message-audio" />
              <span v-else class="media-missing">附件暂时无法读取</span>
              <small class="attachment-name">{{ entry.attachmentName }} · {{ formatSize(entry.size) }}</small>
            </template>
            <footer class="message-actions">
              <time>{{ formatTime(entry.createdAt) }}</time>
              <button v-if="entry.kind !== 'attachment'" type="button" @click="startEdit(entry)">编辑</button>
              <button type="button" class="delete-button" @click="removeEntry(entry)">删除</button>
            </footer>
          </div>
          <div class="avatar" aria-label="我">我</div>
        </div>
      </article>
    </section>
    <section v-if="selectedFile" class="attachment-preview">
      <img v-if="previewUrl && selectedFile.type.startsWith('image/')" :src="previewUrl" />
      <video v-else-if="previewUrl && selectedFile.type.startsWith('video/')" :src="previewUrl" controls playsinline />
      <audio v-else-if="previewUrl && selectedFile.type.startsWith('audio/')" :src="previewUrl" controls />
      <span>{{ selectedFile.name }} · {{ formatSize(selectedFile.size) }}</span>
      <button type="button" @click="clearSelectedFile">取消</button>
    </section>
    <footer class="composer">
      <button class="tool-button" type="button" aria-label="添加图片、视频或音频" @click="fileInput?.click()">＋</button>
      <input ref="fileInput" class="hidden-file" type="file" accept="image/*,video/*,audio/*" @change="chooseFile" />
      <textarea v-model="draft" rows="1" class="composer-input" placeholder="输入日记内容…" @keydown.enter.exact.prevent="saveEntry"></textarea>
      <button class="send-button" type="button" :disabled="!draft.trim() && !selectedFile" @click="saveEntry">发送</button>
    </footer>
    <p v-if="syncMessage" class="sync-message">{{ syncMessage }}</p>
  </main>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { openDiaryModel, type DiaryEntry, type DiaryModel } from '@/services/diaryModel'
import { deleteDiaryMedia, readDiaryMedia, saveDiaryMedia } from '@/services/diaryMedia'
import { decryptLegacyAttachment, decryptLegacyDatabaseSnapshot } from '@/services/legacyIsletCrypto'
import { checkDiaryCloudProgress, getDiarySyncPassword, resetDeclinedDiarySnapshot, setDiarySyncPassword, syncDiaryWithWebDav } from '@/services/diaryWebDav'

const router = useRouter()
const closeDiary = () => router.push('/')
const model = ref<DiaryModel>()
const entries = ref<DiaryEntry[]>([])
const draft = ref('')
const keyword = ref('')
const dayFilter = ref('')
const editingId = ref('')
const loadError = ref('')
const syncMessage = ref('')
let autoSyncRunning = false
let lastAutoSyncAt = 0
let autoSyncTimer: ReturnType<typeof setTimeout> | undefined
const selectedFile = ref<File>()
const fileInput = ref<HTMLInputElement>()
const legacyInput = ref<HTMLInputElement>()
const legacyAttachmentInput = ref<HTMLInputElement>()
const previewUrl = ref('')
const mediaUrls = ref<Record<string, string>>({})
const refresh = async () => {
  if (!model.value) return
  entries.value = model.value.list()
  const next: Record<string, string> = {}
  for (const entry of entries.value) {
    if (entry.kind !== 'attachment') continue
    const blob = await readDiaryMedia(entry.attachmentId ?? entry.id)
    if (blob) next[entry.id] = URL.createObjectURL(blob)
  }
  Object.values(mediaUrls.value).forEach(url => URL.revokeObjectURL(url))
  mediaUrls.value = next
}
const getSyncPassword = (manual = false) => {
  let password = getDiarySyncPassword()
  if (!password || manual) {
    password = window.prompt('请输入阅读器本地密码（仅保存在当前运行内存，不会写入存储）') ?? ''
    if (password) setDiarySyncPassword(password)
  }
  return password
}
const runDiarySync = async (manual = false) => {
  if (!model.value || autoSyncRunning || !navigator.onLine) return
  const now = Date.now()
  if (!manual && now - lastAutoSyncAt < 5000) return
  autoSyncRunning = true
  lastAutoSyncAt = now
  try {
    const password = getSyncPassword(manual)
    if (!password) return
    if (!manual) {
      const status = await checkDiaryCloudProgress(model.value, password)
      if (status === 'same') return
      if (status === 'declined') return
    } else {
      resetDeclinedDiarySnapshot()
    }
    syncMessage.value = '正在检查并同步日记…'
    const result = await syncDiaryWithWebDav(model.value, password)
    if (result.skipped) {
      syncMessage.value = '已保留本机和云端原状；下次云端进度变化时再询问。'
      return
    }
    await refresh()
    syncMessage.value = `同步完成，处理了 ${result.transferred} 个附件。`
  } catch (error) {
    syncMessage.value = error instanceof Error ? error.message : '同步失败'
    if (/401|未配置|本地密码/.test(syncMessage.value)) setDiarySyncPassword('')
  } finally {
    autoSyncRunning = false
  }
}
const syncDiary = () => runDiarySync(true)
const scheduleAutoSync = () => {
  if (autoSyncTimer) clearTimeout(autoSyncTimer)
  autoSyncTimer = setTimeout(() => { void runDiarySync(false) }, 700)
}
const onDiaryVisibilityChange = () => {
  if (document.visibilityState === 'visible') scheduleAutoSync()
}
const onDiaryPageShow = () => scheduleAutoSync()
const onDiaryOnline = () => scheduleAutoSync()

const clearSelectedFile = () => {
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  previewUrl.value = ''; selectedFile.value = undefined
  if (fileInput.value) fileInput.value.value = ''
}
const importLegacyAttachment = async (event: Event) => {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file || !model.value) return
  const attachmentId = window.prompt('请输入旧 Islet 附件 ID（从旧日记数据中查看）')
  if (!attachmentId) return
  const recoveryKey = window.prompt('请输入旧 Islet 恢复密钥（仅用于本次迁移，不会保存）')
  if (!recoveryKey) return
  try {
    const mimeType = model.value.getAttachmentMimeType(attachmentId) ?? 'application/octet-stream'
    const blob = await decryptLegacyAttachment(file, recoveryKey, mimeType)
    await saveDiaryMedia(attachmentId, new File([blob], attachmentId, { type: mimeType }))
    await refresh()
    window.alert('旧附件已解密并导入本机。')
  } catch (error) {
    window.alert(error instanceof Error ? error.message : '旧附件导入失败')
  } finally {
    if (legacyAttachmentInput.value) legacyAttachmentInput.value.value = ''
  }
}
const importLegacySnapshot = async (event: Event) => {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file || !model.value) return
  const recoveryKey = window.prompt('请输入旧 Islet 恢复密钥（仅用于本次迁移，不会保存）')
  if (!recoveryKey) return
  try {
    const snapshot = await decryptLegacyDatabaseSnapshot(new Uint8Array(await file.arrayBuffer()), recoveryKey)
    model.value.importLegacySnapshot(snapshot)
    await refresh()
    window.alert('旧 Islet 日记快照已导入。原文件不会被修改。')
  } catch (error) {
    window.alert(error instanceof Error ? error.message : '旧日记导入失败')
  } finally {
    if (legacyInput.value) legacyInput.value.value = ''
  }
}
const chooseFile = (event: Event) => {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  clearSelectedFile(); selectedFile.value = file; previewUrl.value = URL.createObjectURL(file)
}
const saveEntry = async () => {
  if (!model.value) return
  const content = draft.value.trim()
  if (editingId.value) { if (!content) return; model.value.update(editingId.value, content) }
  else if (selectedFile.value) {
    const file = selectedFile.value
    const id = `${Date.now()}-${Math.random().toString(36).slice(2)}`
    await saveDiaryMedia(id, file)
    try { model.value.addAttachment({ id, content, kind: 'attachment', attachmentId: id, attachmentName: file.name, mimeType: file.type, size: file.size }) }
    catch (error) { await deleteDiaryMedia(id).catch(() => undefined); throw error }
  } else { if (!content) return; model.value.add(content) }
  await refresh(); draft.value = ''; editingId.value = ''; clearSelectedFile()
}
const startEdit = (entry: DiaryEntry) => { if (entry.kind === 'attachment') return; editingId.value = entry.id; draft.value = entry.content; window.scrollTo({ top: 0, behavior: 'smooth' }) }
const cancelEdit = () => { editingId.value = ''; draft.value = ''; clearSelectedFile() }
const removeEntry = async (entry: DiaryEntry) => {
  if (!window.confirm('确定删除这条日记吗？此操作不可撤销。')) return
  model.value?.remove(entry.id)
  if (entry.kind === 'attachment') await deleteDiaryMedia(entry.id).catch(error => console.error(error))
  if (editingId.value === entry.id) cancelEdit()
  await refresh()
}
const visibleEntries = computed(() => entries.value.filter(entry => {
  const text = [entry.content, entry.attachmentName].filter(Boolean).join(' ').toLowerCase()
  return (!keyword.value || text.includes(keyword.value.toLowerCase())) && (!dayFilter.value || entry.createdAt.slice(0, 10) === dayFilter.value)
}))
const formatDate = (value: string) => new Date(value).toLocaleDateString('zh-CN', { year: 'numeric', month: 'long', day: 'numeric', weekday: 'long' })
const formatTime = (value: string) => new Date(value).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
const formatSize = (size = 0) => size < 1048576 ? `${(size / 1024).toFixed(0)} KB` : `${(size / 1048576).toFixed(1)} MB`
onMounted(async () => {
  try {
    model.value = await openDiaryModel()
    await refresh()
    window.addEventListener('pageshow', onDiaryPageShow)
    document.addEventListener('visibilitychange', onDiaryVisibilityChange)
    window.addEventListener('online', onDiaryOnline)
    scheduleAutoSync()
  } catch (error) {
    loadError.value = error instanceof Error ? error.message : '日记数据初始化失败'
  }
})
onBeforeUnmount(() => {
  window.removeEventListener('pageshow', onDiaryPageShow)
  document.removeEventListener('visibilitychange', onDiaryVisibilityChange)
  window.removeEventListener('online', onDiaryOnline)
  if (autoSyncTimer) clearTimeout(autoSyncTimer)
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  Object.values(mediaUrls.value).forEach(url => URL.revokeObjectURL(url))
})
</script>

<style scoped>
.chat-page{box-sizing:border-box;display:flex;flex-direction:column;width:100%;height:100%;min-height:0;overflow:hidden;background:#ededed;color:#191919;font-family:Arial,"PingFang SC","Microsoft YaHei",sans-serif}
.chat-tools{display:flex;align-items:center;gap:9px;flex-shrink:0;padding:10px 12px;background:#f7f7f7;border-bottom:1px solid #e5e5e5}
.back-link,.sync-button{border:0;background:transparent;color:#576b95;font-size:13px;white-space:nowrap;padding:6px 2px}
.tool-fields{display:flex;gap:6px;flex:1;min-width:0}
.search-input,.date-input{box-sizing:border-box;min-width:0;width:50%;height:34px;border:1px solid #e4e4e4;border-radius:6px;background:#fff;padding:0 8px;font:inherit;font-size:12px;color:#333}
.message-list{flex:1;min-height:0;overflow-y:auto;overscroll-behavior:contain;padding:12px 12px 18px}
.message-row{margin:4px 0 18px}
.message-date{text-align:center;margin:8px auto 12px;color:#999;font-size:11px;line-height:1.4}
.message-content{display:flex;justify-content:flex-end;align-items:flex-start;gap:8px}
.message-bubble{position:relative;max-width:min(78%,520px);min-width:38px;padding:9px 11px 6px;border-radius:6px;background:#95ec69;box-shadow:0 1px 1px #00000008;overflow-wrap:anywhere}
.message-bubble:after{content:"";position:absolute;right:-5px;top:12px;width:0;height:0;border-top:5px solid transparent;border-bottom:5px solid transparent;border-left:6px solid #95ec69}
.message-text{margin:0;white-space:pre-wrap;overflow-wrap:anywhere;font-size:15px;line-height:1.55;color:#191919}
.avatar{display:flex;align-items:center;justify-content:center;flex:0 0 38px;width:38px;height:38px;border-radius:4px;background:#d6e5d2;color:#52724d;font-size:14px}
.message-actions{display:flex;align-items:center;justify-content:flex-end;gap:8px;margin-top:5px;color:#71856a;font-size:10px}
.message-actions button{border:0;background:transparent;padding:1px 2px;color:#71856a;font-size:10px}
.message-actions .delete-button{color:#9a6d6d}
.message-image,.message-video{display:block;max-width:100%;max-height:340px;border-radius:4px;object-fit:contain}
.message-audio{display:block;max-width:230px;width:100%;height:38px}
.attachment-name,.media-missing{display:block;margin-top:5px;color:#61745b;font-size:10px}
.empty-state{margin:auto;padding:70px 18px;text-align:center;color:#999;font-size:13px}
.empty-icon{margin:0 auto 12px;width:44px;height:44px;border-radius:50%;background:#e2e2e2;color:#999;font-size:25px;line-height:44px}
.empty-state p{margin:0}
.attachment-preview{display:flex;align-items:center;gap:8px;flex-shrink:0;padding:8px 12px;background:#f7f7f7;border-top:1px solid #e4e4e4;color:#777;font-size:11px}
.attachment-preview img,.attachment-preview video{max-width:72px;max-height:60px;border-radius:4px}
.attachment-preview audio{max-width:150px}
.attachment-preview span{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.attachment-preview button{border:0;background:transparent;color:#576b95}
.composer{display:flex;align-items:flex-end;gap:8px;flex-shrink:0;padding:9px 10px calc(9px + env(safe-area-inset-bottom));background:#f7f7f7;border-top:1px solid #e3e3e3}
.tool-button{flex:0 0 36px;width:36px;height:36px;border:1px solid #d5d5d5;border-radius:50%;background:transparent;color:#555;font-size:25px;line-height:1}
.hidden-file{display:none}
.composer-input{box-sizing:border-box;flex:1;min-width:0;max-height:100px;resize:none;border:0;border-radius:6px;background:#fff;padding:9px 10px;outline:none;font:inherit;font-size:15px;line-height:1.4}
.send-button{height:36px;border:0;border-radius:5px;background:#07c160;color:#fff;padding:0 13px;font-size:13px}
.send-button:disabled{background:#a9d9bc;color:#fff}
.load-error{flex-shrink:0;margin:0;padding:8px 12px;background:#fff0f0;color:#b44;font-size:12px}
.sync-message{flex-shrink:0;margin:0;padding:3px 10px;background:#f7f7f7;color:#888;font-size:10px;text-align:center}
@media(max-width:420px){.chat-tools{gap:5px;padding:8px}.back-link,.sync-button{font-size:11px}.date-input{font-size:10px}.message-bubble{max-width:78%}}
</style>
