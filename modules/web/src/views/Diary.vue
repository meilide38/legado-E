<template>
  <main class="diary-page">
    <header class="diary-header">
      <button class="back" @click="closeDiary">‹ 返回倒数日</button>
      <div><h1>日记</h1><p>把今天记下来</p></div>
      <span class="count">{{ entries.length }} 条记录</span>
    </header>

    <p v-if="loadError" class="load-error">{{ loadError }}</p>
    <section class="diary-compose">
      <textarea v-model="draft" rows="4" placeholder="今天发生了什么？"></textarea>
      <div class="media-picker"><input ref="fileInput" type="file" accept="image/*,video/*,audio/*" @change="chooseFile" /><span v-if="selectedFile">{{ selectedFile.name }} · {{ formatSize(selectedFile.size) }}</span><button v-if="selectedFile" type="button" @click="clearSelectedFile">移除附件</button><img v-if="previewUrl && selectedFile?.type.startsWith('image/')" :src="previewUrl" class="media-preview" /><video v-else-if="previewUrl && selectedFile?.type.startsWith('video/')" :src="previewUrl" class="media-preview" controls /><audio v-else-if="previewUrl && selectedFile?.type.startsWith('audio/')" :src="previewUrl" controls /></div>
      <div class="compose-footer">
        <span>{{ editingId ? '正在编辑记录' : '仅保存在当前设备' }}</span>
        <div>
          <button v-if="editingId" class="cancel" @click="cancelEdit">取消</button>
          <button class="save" :disabled="!draft.trim() && !selectedFile" @click="saveEntry">{{ editingId ? '保存修改' : '记录今天' }}</button>
        </div>
      </div>
    </section>

    <div class="legacy-import"><input ref="legacyInput" type="file" accept=".json,application/json" @change="importLegacySnapshot" /><span>导入旧 Islet 加密快照（需要原恢复密钥；密钥不会保存）</span></div>
    <div class="legacy-import"><input ref="legacyAttachmentInput" type="file" @change="importLegacyAttachment" /><span>导入旧 Islet 加密附件（需填写附件 ID 和原恢复密钥）</span></div>
    <div class="diary-sync"><button type="button" @click="syncDiary">同步到阅读器 WebDAV</button><span>返回前台或网络恢复时自动检查；发现进度差异会先询问。密码仅保存在本次运行内存。</span><p v-if="syncMessage">{{ syncMessage }}</p></div>
    <section class="diary-tools">
      <input v-model="keyword" placeholder="搜索日记内容" />
      <input v-model="dayFilter" type="date" aria-label="按日期筛选" />
      <button v-if="keyword || dayFilter" @click="keyword = ''; dayFilter = ''">清除</button>
    </section>

    <section v-if="visibleEntries.length" class="timeline">
      <article v-for="entry in visibleEntries" :key="entry.id" class="entry">
        <div class="entry-date">{{ formatDate(entry.createdAt) }}</div>
        <div class="bubble">
          <p v-if="entry.content">{{ entry.content }}</p>
          <template v-if="entry.kind === 'attachment'"><img v-if="entry.mimeType?.startsWith('image/') && mediaUrls[entry.id]" :src="mediaUrls[entry.id]" class="media-preview" /><video v-else-if="entry.mimeType?.startsWith('video/') && mediaUrls[entry.id]" :src="mediaUrls[entry.id]" class="media-preview" controls /><audio v-else-if="entry.mimeType?.startsWith('audio/') && mediaUrls[entry.id]" :src="mediaUrls[entry.id]" controls /><span v-else class="media-missing">附件暂时无法读取</span><small class="attachment-name">{{ entry.attachmentName }} · {{ formatSize(entry.size) }}</small></template>
          <footer><time>{{ formatTime(entry.createdAt) }}</time>
            <button v-if="entry.kind !== 'attachment'" @click="startEdit(entry)">编辑</button>
            <button class="delete" @click="removeEntry(entry)">删除</button>
          </footer>
        </div>
      </article>
    </section>
    <div v-else class="empty">{{ entries.length ? '没有找到匹配的记录' : '还没有日记。写下第一条吧。' }}</div>
    <p class="storage-note">自动同步会在重新进入页面、从后台返回或网络恢复时检查云端；发现本机与云端进度不同时先询问，不会静默覆盖。</p>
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
const closeDiary = () => window.close()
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
.diary-page{box-sizing:border-box;width:100%;height:100%;min-height:100%;overflow:auto;padding:28px max(20px,calc((100% - 760px)/2));background:#f6f6f3;color:#292a28;font-family:inherit}
.diary-header{display:flex;align-items:center;gap:18px;margin:0 auto 28px;max-width:760px}
.diary-header h1{margin:0;font-size:26px;font-weight:600}.diary-header p{margin:5px 0 0;color:#888;font-size:13px}.back,.count{border:0;background:none;color:#777}.back{cursor:pointer;font-size:14px}.count{margin-left:auto;white-space:nowrap;font-size:12px}
.diary-compose,.bubble{background:#fff;border:1px solid #e9e9e4;border-radius:16px;box-shadow:0 4px 18px #22220708}
.diary-compose{max-width:760px;margin:0 auto 18px;padding:16px}
textarea{box-sizing:border-box;width:100%;resize:vertical;border:0;outline:0;font:inherit;font-size:15px;line-height:1.7;color:#292a28}
.media-picker{display:flex;flex-wrap:wrap;align-items:center;gap:10px;margin:12px 0}.media-picker input{max-width:100%;font-size:12px}.media-picker span,.attachment-name,.media-missing{color:#999;font-size:12px}.media-preview{display:block;max-width:100%;max-height:360px;margin:10px 0;border-radius:10px;object-fit:contain}.compose-footer{display:flex;justify-content:space-between;align-items:center;color:#aaa;font-size:12px}.compose-footer button,.bubble footer button,.diary-tools button{border:0;background:none;color:#777;cursor:pointer;padding:7px 10px}.compose-footer .save{background:#333;color:white;border-radius:9px;padding:9px 16px}.compose-footer .save:disabled{opacity:.35;cursor:not-allowed}.compose-footer .cancel{margin-right:5px}
.legacy-import{max-width:760px;margin:0 auto 14px;color:#999;font-size:11px}.legacy-import input{max-width:100%;font-size:12px}.diary-sync{max-width:760px;margin:0 auto 14px;color:#999;font-size:11px}.diary-sync button{border:1px solid #ddd;border-radius:9px;background:#fff;padding:9px 13px;color:#444;cursor:pointer}.diary-sync p{margin:6px 0;color:#777}.diary-tools{display:flex;gap:10px;max-width:760px;margin:0 auto 24px}.diary-tools input{min-width:0;box-sizing:border-box;border:1px solid #e6e6e1;border-radius:10px;padding:10px 12px;background:#fff;font:inherit}.diary-tools input:first-child{flex:1}
.timeline{max-width:760px;margin:0 auto}.entry{margin:0 0 20px 14px;padding-left:20px;border-left:1px solid #ddd}.entry-date{position:relative;margin-bottom:8px;color:#999;font-size:12px}.entry-date:before{position:absolute;content:'';width:7px;height:7px;left:-24px;top:4px;border-radius:50%;background:#aaa}.bubble{padding:14px 16px}.bubble p{margin:0;white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.8;font-size:15px}.bubble footer{display:flex;justify-content:flex-end;align-items:center;margin-top:8px;color:#aaa;font-size:11px}.bubble footer time{margin-right:auto}.bubble footer button{font-size:12px}.bubble footer .delete{color:#b66}
.empty{max-width:760px;margin:70px auto;text-align:center;color:#aaa;font-size:14px}.load-error{max-width:760px;margin:0 auto 12px;color:#b66;font-size:13px}.storage-note{max-width:760px;margin:32px auto 10px;color:#aaa;font-size:11px;line-height:1.6}
@media(max-width:600px){.diary-page{padding:18px 14px}.diary-header{gap:10px}.diary-tools{flex-wrap:wrap}.diary-tools input:first-child{flex-basis:100%}.count{font-size:11px}}
</style>
