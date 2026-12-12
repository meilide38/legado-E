<template>
  <main class="chat-page">
    <header class="chat-tools">
      <button class="back-link" type="button" aria-label="返回阅读" @click="closeDiary">‹</button>
      <div class="chat-title-wrap">
        <h1>私人日记</h1>
      </div>
      <button class="sync-button" type="button" :aria-label="syncMessage || '同步日记'" @click="syncDiary">↻</button>
    </header>
    <div class="filter-tools">
      <div class="tool-fields">
        <input v-model="keyword" class="search-input" type="search" placeholder="搜索聊天记录" aria-label="搜索日记" />
        <input v-model="dayFilter" class="date-input" type="date" aria-label="按日期查看日记" />
      </div>
    </div>
    <p v-if="loadError" class="load-error">{{ loadError }}</p>
    <section class="message-list">
      <div v-if="!visibleEntries.length" class="empty-state">
        <div class="empty-icon">✎</div>
        <p>{{ entries.length ? '没有找到匹配的记录' : '还没有聊天记录，写下今天的第一句话吧。' }}</p>
      </div>
      <article v-for="(entry, index) in chatEntries" :key="entry.id" class="message-row">
        <div v-if="showDate(index)" class="message-date">{{ formatDate(entry.createdAt) }}</div>
        <div class="message-content" :class="{ 'message-left': identityById(entry.identityId)?.messagePosition === 'left' }">
          <div v-if="identityById(entry.identityId)?.messagePosition === 'left'" class="avatar" :aria-label="identityById(entry.identityId)?.name || '身份'">
            {{ avatarText(identityById(entry.identityId)?.name || '身份') }}
          </div>
          <div class="message-bubble">
            <div v-if="entry.replyToEntryId" class="reply-quote">
              {{ quoteText(entry.replyToEntryId) }}
            </div>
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
              <button type="button" @click="setReply(entry)">引用</button>
              <button type="button" @click="setTimeMachine(entry)">时间</button>
              <button v-if="entry.kind !== 'attachment'" type="button" @click="startEdit(entry)">编辑</button>
              <button type="button" class="delete-button" @click="removeEntry(entry)">删除</button>
            </footer>
          </div>
          <div v-if="identityById(entry.identityId)?.messagePosition !== 'left'" class="avatar" :aria-label="identityById(entry.identityId)?.name || '我'">
            {{ avatarText(identityById(entry.identityId)?.name || '我') }}
          </div>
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
      <button class="tool-button time-tool" type="button" aria-label="设置消息时间" @click="setComposerTime">◷</button>
      <select v-model="selectedIdentityId" class="identity-select" aria-label="选择消息身份" @change="handleIdentityChoice">
        <option value="">我</option>
        <option value="__new__">＋ 新身份</option>
        <option v-for="identity in identities" :key="identity.id" :value="identity.id">{{ identity.name }}</option>
      </select>
      <textarea v-model="draft" rows="1" class="composer-input" placeholder="输入日记内容…" @keydown.enter.exact.prevent="saveEntry"></textarea>
      <button class="send-button" type="button" :disabled="!draft.trim() && !selectedFile" @click="saveEntry">发送</button>
    </footer>
    <p v-if="syncMessage" class="sync-message">{{ syncMessage }}</p>
  </main>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { openDiaryModel, type DiaryEntry, type DiaryIdentity, type DiaryModel } from '@/services/diaryModel'
import { deleteDiaryMedia, readDiaryMedia, saveDiaryMedia } from '@/services/diaryMedia'
import { decryptLegacyAttachment, decryptLegacyDatabaseSnapshot } from '@/services/legacyIsletCrypto'
import { checkDiaryCloudProgress, resetDeclinedDiarySnapshot, syncDiaryWithWebDav } from '@/services/diaryWebDav'

const router = useRouter()
const closeDiary = () => router.push('/')
const model = ref<DiaryModel>()
const entries = ref<DiaryEntry[]>([])
const identities = ref<DiaryIdentity[]>([])
const selectedIdentityId = ref('')
const replyToEntryId = ref('')
const displayAt = ref('')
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
  identities.value = model.value.listIdentities()
  const next: Record<string, string> = {}
  for (const entry of entries.value) {
    if (entry.kind !== 'attachment') continue
    const blob = await readDiaryMedia(entry.attachmentId ?? entry.id)
    if (blob) next[entry.id] = URL.createObjectURL(blob)
  }
  Object.values(mediaUrls.value).forEach(url => URL.revokeObjectURL(url))
  mediaUrls.value = next
}
const runDiarySync = async (manual = false) => {
  if (!model.value || autoSyncRunning || !navigator.onLine) return
  const now = Date.now()
  if (!manual && now - lastAutoSyncAt < 5000) return
  autoSyncRunning = true
  lastAutoSyncAt = now
  try {
    if (!manual) {
      const status = await checkDiaryCloudProgress(model.value)
      if (status === 'same') return
      if (status === 'declined') return
    } else {
      resetDeclinedDiarySnapshot()
    }
    syncMessage.value = '正在检查并同步日记…'
    const result = await syncDiaryWithWebDav(model.value)
    if (result.skipped) {
      syncMessage.value = '已保留本机和云端原状；下次云端进度变化时再询问。'
      return
    }
    await refresh()
    syncMessage.value = `同步完成，处理了 ${result.transferred} 个附件。`
  } catch (error) {
    syncMessage.value = error instanceof Error ? error.message : '同步失败'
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
  let savedId = editingId.value
  if (editingId.value) { if (!content) return; model.value.update(editingId.value, content) }
  else if (selectedFile.value) {
    const file = selectedFile.value
    const id = `${Date.now()}-${Math.random().toString(36).slice(2)}`
    await saveDiaryMedia(id, file)
    try { model.value.addAttachment({ id, content, kind: 'attachment', attachmentId: id, attachmentName: file.name, mimeType: file.type, size: file.size }) }
    catch (error) { await deleteDiaryMedia(id).catch(() => undefined); throw error }
    savedId = id
  } else {
    if (!content) return
    savedId = model.value.add(content)
  }
  if (savedId) {
    if (selectedIdentityId.value && selectedIdentityId.value !== '__new__') model.value.setIdentity(savedId, selectedIdentityId.value)
    if (replyToEntryId.value) {
      model.value.setReplyTo(savedId, replyToEntryId.value)
    }
    if (displayAt.value) {
      const timestamp = Date.parse(displayAt.value)
      if (Number.isFinite(timestamp)) model.value.setDisplayAt(savedId, timestamp)
    }
  }
  await refresh(); draft.value = ''; editingId.value = ''; clearSelectedFile()
  replyToEntryId.value = ''
  displayAt.value = ''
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
const handleIdentityChoice = () => {
  if (selectedIdentityId.value !== '__new__') return
  const name = window.prompt('输入身份名称')
  if (!name?.trim()) {
    selectedIdentityId.value = ''
    return
  }
  try {
    const id = model.value?.addIdentity(name)
    if (id) {
      identities.value = model.value?.listIdentities() ?? []
      selectedIdentityId.value = id
    }
  } catch (error) {
    window.alert(error instanceof Error ? error.message : '创建身份失败')
    selectedIdentityId.value = ''
  }
}
const identityById = (id?: string) => id ? identities.value.find(identity => identity.id === id) : undefined
const avatarText = (name: string) => name.trim().slice(0, 1).toUpperCase()
const setReply = (entry: DiaryEntry) => {
  replyToEntryId.value = entry.id
  draft.value = ''
  window.scrollTo({ top: document.body.scrollHeight, behavior: 'smooth' })
}
const setTimeMachine = (entry: DiaryEntry) => {
  const initial = entry.createdAt.slice(0, 16)
  const value = window.prompt('设置这条消息的展示时间（格式：2026-12-12T10:30）', initial)
  if (!value) return
  const timestamp = Date.parse(value)
  if (!Number.isFinite(timestamp)) {
    window.alert('时间格式无效')
    return
  }
  model.value?.setDisplayAt(entry.id, timestamp)
  void refresh()
}
const setComposerTime = () => {
  if (displayAt.value) {
    displayAt.value = ''
    syncMessage.value = '已取消时光机时间'
    return
  }
  const value = window.prompt('设置下一条消息的展示时间（格式：2026-12-12T10:30）')
  if (!value) return
  const timestamp = Date.parse(value)
  if (!Number.isFinite(timestamp)) {
    window.alert('时间格式无效')
    return
  }
  displayAt.value = new Date(timestamp).toISOString().slice(0, 16)
  syncMessage.value = '下一条消息已设置时光机时间'
}
const quoteText = (replyId: string) => {
  const quoted = entries.value.find(entry => entry.id === replyId)
  if (!quoted) return '引用消息已删除'
  const identity = identityById(quoted.identityId)
  return `${identity?.name || '我'}：${quoted.content || quoted.attachmentName || '附件'}`
}
const visibleEntries = computed(() => entries.value.filter(entry => {
  const text = [entry.content, entry.attachmentName].filter(Boolean).join(' ').toLowerCase()
  return (!keyword.value || text.includes(keyword.value.toLowerCase())) && (!dayFilter.value || entry.createdAt.slice(0, 10) === dayFilter.value)
}))
const chatEntries = computed(() => visibleEntries.value.slice().reverse())
const showDate = (index: number) => {
  if (index === 0) return true
  const previous = chatEntries.value[index - 1]
  const current = chatEntries.value[index]
  return previous.createdAt.slice(0, 10) !== current.createdAt.slice(0, 10)
}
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
.chat-page{box-sizing:border-box;display:flex;flex-direction:column;width:100%;height:100%;min-height:0;overflow:hidden;background:#ededed;color:#111;font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif}
.chat-tools{display:grid;grid-template-columns:44px 1fr 44px;align-items:center;height:52px;flex-shrink:0;padding:0 7px;background:#ededed;border-bottom:1px solid #dedede}
.back-link,.sync-button{display:flex;align-items:center;justify-content:center;width:44px;height:44px;border:0;border-radius:50%;background:transparent;color:#111;font-size:28px;line-height:1}
.back-link:active,.sync-button:active{background:#dcdcdc}
.sync-button{font-size:22px}
.chat-title-wrap{min-width:0;text-align:center}
.chat-title-wrap h1{margin:0;font-size:17px;line-height:52px;font-weight:600}
.filter-tools{flex-shrink:0;padding:7px 10px 8px;background:#ededed;border-bottom:1px solid #e2e2e2}
.tool-fields{display:flex;gap:7px}
.search-input,.date-input{box-sizing:border-box;height:32px;min-width:0;border:0;border-radius:5px;background:#f7f7f7;color:#333;box-shadow:inset 0 0 0 1px #e1e1e1;font:inherit;font-size:12px;outline:none}
.search-input{flex:1;padding:0 10px}
.date-input{width:132px;padding:0 8px}
.search-input:focus,.date-input:focus{background:#fff;box-shadow:inset 0 0 0 1px #07c16055}
.message-list{flex:1;min-height:0;overflow-y:auto;overscroll-behavior:contain;padding:10px 12px 18px;background:#ededed}
.message-row{margin:0 0 16px}
.message-date{width:max-content;max-width:70%;margin:8px auto 13px;border-radius:12px;padding:3px 8px;background:#dcdcdc;color:#777;font-size:10px;line-height:16px;text-align:center}
.message-content{display:flex;justify-content:flex-end;align-items:flex-start;gap:7px}
.message-content.message-left{justify-content:flex-start}
.message-bubble{position:relative;max-width:min(76%,500px);min-width:42px;padding:9px 11px 5px;border-radius:7px;background:#95ec69;box-shadow:0 1px 2px #00000012;overflow-wrap:anywhere}
.message-bubble:after{content:"";position:absolute;right:-6px;top:11px;width:0;height:0;border-top:6px solid transparent;border-bottom:6px solid transparent;border-left:7px solid #95ec69}
.message-left .message-bubble{background:#fff}
.message-left .message-bubble:after{right:auto;left:-6px;border-left:0;border-right:7px solid #fff}
.reply-quote{margin:-3px 0 6px;border-left:2px solid #7aa56c;padding:2px 7px;background:#00000008;border-radius:3px;color:#64715f;font-size:11px;line-height:16px}
.message-text{margin:0;white-space:pre-wrap;overflow-wrap:anywhere;font-size:15px;line-height:1.48;color:#111}
.avatar{display:flex;align-items:center;justify-content:center;flex:0 0 40px;width:40px;height:40px;border-radius:5px;background:#b8d2ad;color:#fff;font-size:13px;font-weight:700;box-shadow:0 1px 2px #00000012}
.message-actions{display:flex;align-items:center;justify-content:flex-end;gap:9px;margin-top:4px;color:#6f8068;font-size:10px;line-height:18px;opacity:.82}
.message-actions time{white-space:nowrap}
.message-actions button{border:0;background:transparent;padding:0;color:#58704f;font-size:10px;line-height:18px}
.message-actions .delete-button{color:#8a665e}
.message-image,.message-video{display:block;width:auto;max-width:min(210px,58vw);max-height:300px;border-radius:4px;object-fit:cover}
.message-audio{display:block;width:min(230px,55vw);height:38px}
.attachment-name,.media-missing{display:block;margin-top:4px;color:#61745b;font-size:10px}
.empty-state{margin:auto;padding:86px 18px;text-align:center;color:#999;font-size:13px}
.empty-icon{margin:0 auto 12px;width:48px;height:48px;border-radius:50%;background:#dcdcdc;color:#aaa;font-size:26px;line-height:48px}
.empty-state p{margin:0}
.attachment-preview{display:flex;align-items:center;gap:8px;flex-shrink:0;padding:7px 10px;background:#f7f7f7;border-top:1px solid #e4e4e4;color:#777;font-size:11px}
.attachment-preview img,.attachment-preview video{max-width:72px;max-height:60px;border-radius:4px}
.attachment-preview audio{max-width:150px}
.attachment-preview span{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.attachment-preview button{border:0;background:transparent;color:#576b95}
.composer{display:flex;align-items:flex-end;gap:7px;flex-shrink:0;padding:8px 8px calc(8px + env(safe-area-inset-bottom));background:#f7f7f7;border-top:1px solid #ddd}
.tool-button{flex:0 0 36px;width:36px;height:36px;border:1px solid #cfcfcf;border-radius:50%;background:#f7f7f7;color:#555;font-size:25px;line-height:34px}
.time-tool{flex-basis:32px;width:32px;height:32px;font-size:17px;line-height:30px}
.identity-select{box-sizing:border-box;flex:0 0 58px;width:58px;height:36px;border:1px solid #dfdfdf;border-radius:5px;background:#fff;color:#555;font:inherit;font-size:11px;outline:none}
.hidden-file{display:none}
.composer-input{box-sizing:border-box;flex:1;min-width:0;max-height:96px;resize:none;border:0;border-radius:5px;background:#fff;padding:8px 9px;outline:none;font:inherit;font-size:15px;line-height:20px;box-shadow:0 0 0 1px #e7e7e7}
.send-button{height:36px;min-width:52px;border:0;border-radius:5px;background:#07c160;color:#fff;padding:0 10px;font-size:13px;font-weight:600}
.send-button:disabled{background:#bfcfc4;color:#fff}
.load-error{flex-shrink:0;margin:0;padding:8px 12px;background:#fff0f0;color:#b44;font-size:12px}
.sync-message{position:absolute;left:50%;bottom:57px;z-index:3;max-width:calc(100% - 40px);transform:translateX(-50%);margin:0;border-radius:15px;padding:5px 10px;background:#666666cc;color:#fff;font-size:11px;text-align:center;pointer-events:none}
@media(max-width:420px){.chat-tools{height:48px}.chat-title-wrap h1{line-height:48px}.filter-tools{padding:6px 8px}.date-input{width:118px}.message-list{padding:8px 10px 16px}.message-bubble{max-width:76%;padding:8px 10px 5px}.avatar{flex-basis:38px;width:38px;height:38px}.composer{gap:6px;padding-left:7px;padding-right:7px}}
</style>
