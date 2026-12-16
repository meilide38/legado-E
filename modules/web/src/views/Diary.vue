<template>
  <main class="chat-page">
    <header class="chat-tools">
      <button class="back-link" type="button" aria-label="返回阅读" @click="closeDiary">‹</button>
      <div class="chat-title-wrap">
        <h1>私人日记</h1>
      </div>
      <details ref="moreMenu" class="more-menu">
        <summary aria-label="更多操作">···</summary>
        <div class="more-menu-panel">
          <button type="button" @click="closeMoreMenu(); syncDiary()">同步日记</button>
          <button type="button" @click="closeMoreMenu(); exportDiaryText()">导出文字日记</button>
          <button v-if="dayFilter" type="button" @click="dayFilter = ''; closeMoreMenu()">清除日期筛选</button>
        </div>
      </details>
    </header>
    <nav class="diary-tabs" aria-label="日记视图">
      <button type="button" :class="{ active: viewMode === 'chat' }" @click="viewMode = 'chat'">聊天</button>
      <button type="button" :class="{ active: viewMode === 'calendar' }" @click="viewMode = 'calendar'">日历</button>
      <button type="button" :class="{ active: viewMode === 'media' }" @click="viewMode = 'media'">媒体</button>
    </nav>
    <div v-if="viewMode === 'chat'" class="filter-tools">
      <div class="tool-fields">
        <input v-model="keyword" class="search-input" type="search" placeholder="搜索聊天记录" aria-label="搜索日记" />
        <label class="date-picker-button" :class="{ 'has-date': dayFilter }" aria-label="按日期筛选">
          <span aria-hidden="true">▦</span>
          <input v-model="dayFilter" class="date-input" type="date" aria-label="按日期查看日记" />
        </label>
      </div>
    </div>
    <p v-if="loadError" class="load-error">{{ loadError }}</p>
    <section v-if="viewMode === 'calendar'" class="calendar-panel">
      <div class="calendar-heading">
        <button type="button" aria-label="上个月" @click="changeCalendarMonth(-1)">‹</button>
        <strong>{{ calendarMonthLabel }}</strong>
        <button type="button" aria-label="下个月" @click="changeCalendarMonth(1)">›</button>
      </div>
      <div class="calendar-grid">
        <span v-for="weekday in weekdays" :key="weekday" class="calendar-weekday">{{ weekday }}</span>
        <button v-for="day in calendarDays" :key="day.key" type="button" class="calendar-day"
          :class="{ muted: !day.day, selected: day.key === calendarSelectedDay }"
          :disabled="!day.day" @click="selectCalendarDay(day.key)">
          <span>{{ day.day }}</span><i v-if="day.count" class="calendar-dot">{{ day.count > 9 ? '9+' : day.count }}</i>
        </button>
      </div>
      <div class="calendar-records">
        <strong>{{ calendarSelectedDay }}</strong>
        <button v-for="entry in calendarSelectedEntries" :key="entry.id" type="button" @click="openCalendarEntry(entry)">
          <span>{{ formatTime(entry.capturedAt || entry.createdAt) }}</span>
          <span>{{ entry.content || entry.attachmentName || '媒体附件' }}</span>
        </button>
        <p v-if="!calendarSelectedEntries.length">这一天还没有记录</p>
      </div>
    </section>
    <section v-else-if="viewMode === 'media'" class="media-panel">
      <p v-if="!mediaEntries.length" class="media-empty">还没有图片或视频</p>
      <div v-else class="media-grid">
        <article v-for="entry in mediaEntries" :key="entry.id" class="media-card">
          <img v-if="entry.mimeType?.startsWith('image/') && mediaUrls[entry.id]" :src="mediaUrls[entry.id]" :alt="entry.attachmentName || '日记图片'" @click="playLivePhoto(entry)" />
          <video v-else-if="mediaUrls[entry.id]" :src="mediaUrls[entry.id]" controls playsinline preload="metadata" />
          <span class="media-card-name">{{ entry.attachmentName || '附件' }}</span>
          <small>{{ formatDate(entry.capturedAt || entry.createdAt) }}</small>
          <a v-if="mediaUrls[entry.id]" :href="mediaUrls[entry.id]" :download="entry.attachmentName || '日记附件'">保存附件</a>
          <video v-if="livePhotoUrls[entry.id]" :src="livePhotoUrls[entry.id]" class="live-photo-video" controls playsinline />
        </article>
      </div>
    </section>
    <section v-else ref="messageList" class="message-list">
      <div v-if="!visibleEntries.length" class="empty-state">
        <div class="empty-icon">✎</div>
        <p>{{ entries.length ? '没有找到匹配的记录' : '还没有聊天记录，写下今天的第一句话吧。' }}</p>
      </div>
      <article v-for="(entry, index) in chatEntries" :key="entry.id" class="message-row">
        <div v-if="showDate(index)" class="message-date">{{ formatDate(entry.capturedAt || entry.createdAt) }}</div>
        <div class="message-content" :class="{ 'message-left': !isCurrentIdentity(entry) }">
          <div v-if="!isCurrentIdentity(entry)" class="avatar" :aria-label="senderName(entry)">
            {{ avatarText(senderName(entry)) }}
          </div>
          <div class="message-body">
            <div v-if="!isCurrentIdentity(entry)" class="message-sender-name">{{ senderName(entry) }}</div>
            <div class="message-bubble">
              <div v-if="entry.replyToEntryId" class="reply-quote">
                {{ quoteText(entry.replyToEntryId) }}
              </div>
              <p v-if="entry.content" class="message-text">{{ entry.content }}</p>
              <template v-if="entry.kind === 'attachment'">
                <img v-if="entry.mimeType?.startsWith('image/') && mediaUrls[entry.id]" :src="mediaUrls[entry.id]" class="message-image" />
                <video v-else-if="entry.mimeType?.startsWith('video/') && mediaUrls[entry.id]" :src="mediaUrls[entry.id]" class="message-video" controls playsinline />
                <audio v-else-if="entry.mimeType?.startsWith('audio/') && mediaUrls[entry.id]" :src="mediaUrls[entry.id]" controls class="message-audio" />
                <a v-else-if="mediaUrls[entry.id]" class="file-download" :href="mediaUrls[entry.id]" :download="entry.attachmentName || '附件'">
                  <span class="file-icon" aria-hidden="true">{{ fileIcon(entry.attachmentName, entry.mimeType) }}</span>
                  <span class="file-info">
                    <strong>{{ entry.attachmentName || '附件' }}</strong>
                    <small>{{ formatSize(entry.size) }}</small>
                  </span>
                </a>
                <span v-else class="media-missing">附件暂时无法读取</span>
                <small class="attachment-name">{{ entry.attachmentName }} · {{ formatSize(entry.size) }}</small>
              </template>
              <footer class="message-actions">
                <time>{{ formatTime(entry.createdAt) }}</time>
                <button class="message-more" type="button" aria-label="消息操作" @click="toggleActions(entry.id)">···</button>
                <div v-if="activeActionsId === entry.id" class="message-action-menu">
                  <button type="button" @click="setReply(entry); activeActionsId = ''">引用</button>
                  <button type="button" @click="setTimeMachine(entry); activeActionsId = ''">时间</button>
                  <button v-if="entry.kind !== 'attachment'" type="button" @click="startEdit(entry); activeActionsId = ''">编辑</button>
                  <button type="button" class="delete-button" @click="removeEntry(entry); activeActionsId = ''">删除</button>
                </div>
              </footer>
            </div>
          </div>
          <div v-if="isCurrentIdentity(entry)" class="avatar" :aria-label="senderName(entry)">
            {{ avatarText(senderName(entry)) }}
          </div>
        </div>
      </article>
    </section>
    <section v-if="viewMode === 'chat' && selectedFile" class="attachment-preview">
      <img v-if="previewUrl && selectedFile.type.startsWith('image/')" :src="previewUrl" />
      <video v-else-if="previewUrl && selectedFile.type.startsWith('video/')" :src="previewUrl" controls playsinline />
      <audio v-else-if="previewUrl && selectedFile.type.startsWith('audio/')" :src="previewUrl" controls />
      <span v-else class="generic-preview-icon" aria-hidden="true">{{ fileIcon(selectedFile.name, selectedFile.type) }}</span>
      <span>{{ selectedFile.name }} · {{ formatSize(selectedFile.size) }}</span>
      <button type="button" @click="clearSelectedFile">取消</button>
    </section>
    <footer v-if="viewMode === 'chat'" class="composer">
      <button class="tool-button" type="button" aria-label="添加附件" @click="fileInput?.click()">＋</button>
      <input ref="fileInput" class="hidden-file" type="file" accept="*/*" @change="chooseFile" />
      <button class="tool-button time-tool" type="button" aria-label="设置消息时间" @click="setComposerTime">◷</button>
      <details ref="identityPicker" class="identity-picker">
        <summary aria-label="选择消息身份">{{ selectedIdentityName }}⌄</summary>
        <div class="identity-picker-panel">
          <button type="button" @click="selectIdentity('')">我</button>
          <button v-for="identity in identities" :key="identity.id" type="button" @click="selectIdentity(identity.id)">{{ identity.name }}</button>
          <button type="button" @click="handleIdentityChoice">＋ 新身份</button>
        </div>
      </details>
      <textarea ref="composerInput" v-model="draft" rows="1" class="composer-input" placeholder="输入日记内容…" @focus="onComposerFocus" @blur="updateChatViewport" @keydown.enter.exact.prevent="saveEntry"></textarea>
      <button class="send-button" type="button" :disabled="!draft.trim() && !selectedFile" @click="saveEntry">发送</button>
    </footer>
    <p v-if="syncMessage" class="sync-message">{{ syncMessage }}</p>
  </main>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { openDiaryModel, type DiaryEntry, type DiaryIdentity, type DiaryModel } from '@/services/diaryModel'
import { deleteDiaryMedia, readDiaryMedia, saveDiaryMedia } from '@/services/diaryMedia'
import { decryptLegacyAttachment, decryptLegacyDatabaseSnapshot } from '@/services/legacyIsletCrypto'
import { extractCaptureDate } from '@/services/diaryMediaDate'
import { extractLivePhotoVideo } from '@/services/livePhoto'
import { syncDiaryWithWebDav } from '@/services/diaryWebDav'

const router = useRouter()
const closeDiary = () => router.push('/')
const model = ref<DiaryModel>()
const entries = ref<DiaryEntry[]>([])
const identities = ref<DiaryIdentity[]>([])
const selectedIdentityStorageKey = 'legado.diary.selectedIdentityId.v1'
const selectedIdentityId = ref(readSelectedIdentity())
const replyToEntryId = ref('')
const displayAt = ref('')
const draft = ref('')
const keyword = ref('')
const dayFilter = ref('')
const viewMode = ref<'chat' | 'calendar' | 'media'>('chat')
const calendarMonth = ref(new Date().toISOString().slice(0, 7))
const calendarSelectedDay = ref(new Date().toISOString().slice(0, 10))
const livePhotoUrls = ref<Record<string, string>>({})
const weekdays = ['日', '一', '二', '三', '四', '五', '六']
const editingId = ref('')
const activeActionsId = ref('')
const loadError = ref('')
const syncMessage = ref('')
const moreMenu = ref<HTMLDetailsElement>()
const identityPicker = ref<HTMLDetailsElement>()
const messageList = ref<HTMLElement>()
const composerInput = ref<HTMLTextAreaElement>()
let autoSyncRunning = false
let autoSyncPending = false
let autoSyncRetryDelay = 5000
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
  if (selectedIdentityId.value && !identities.value.some(identity => identity.id === selectedIdentityId.value)) {
    setSelectedIdentity('')
  }
  const next: Record<string, string> = {}
  for (const entry of entries.value) {
    if (entry.kind !== 'attachment') continue
    const blob = await readDiaryMedia(entry.attachmentId ?? entry.id)
    if (blob) next[entry.id] = URL.createObjectURL(blob)
  }
  Object.values(mediaUrls.value).forEach(url => URL.revokeObjectURL(url))
  mediaUrls.value = next
}
function readSelectedIdentity(): string {
  try { return localStorage.getItem(selectedIdentityStorageKey) || '' }
  catch { return '' }
}
const setSelectedIdentity = (id: string) => {
  selectedIdentityId.value = id
  try { localStorage.setItem(selectedIdentityStorageKey, id) }
  catch (error) { console.warn('所选身份无法保存到本机。', error) }
}
const updateChatViewport = () => {
  const viewport = window.visualViewport
  const height = viewport?.height ?? window.innerHeight
  const top = viewport?.offsetTop ?? 0
  document.documentElement.style.setProperty('--chat-viewport-height', `${Math.round(height)}px`)
  document.documentElement.style.setProperty('--chat-viewport-top', `${Math.round(top)}px`)
}
const onComposerFocus = () => {
  const adjust = () => {
    updateChatViewport()
    composerInput.value?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
  }
  requestAnimationFrame(() => {
    adjust()
    requestAnimationFrame(adjust)
  })
  window.setTimeout(adjust, 250)
}
const scrollToLatest = async () => {
  await nextTick()
  requestAnimationFrame(() => {
    const element = messageList.value
    if (element) element.scrollTop = element.scrollHeight
  })
}
const runDiarySync = async () => {
  if (!model.value || !navigator.onLine) return
  if (autoSyncRunning) {
    autoSyncPending = true
    return
  }
  autoSyncRunning = true
  const list = messageList.value
  const wasAtLatest = !list || list.scrollHeight - list.scrollTop - list.clientHeight < 48
  let syncFailed = false
  try {
    syncMessage.value = '正在后台同步日记…'
    const result = await syncDiaryWithWebDav(model.value)
    await refresh()
    if (wasAtLatest) await scrollToLatest()
    syncMessage.value = `后台同步完成，处理了 ${result.transferred} 个附件。`
    autoSyncRetryDelay = 5000
  } catch (error) {
    syncFailed = true
    syncMessage.value = error instanceof Error ? error.message : '后台同步失败'
    console.warn('私密日记后台同步失败，将自动重试。', error)
    scheduleAutoSync(autoSyncRetryDelay)
    autoSyncRetryDelay = Math.min(autoSyncRetryDelay * 2, 60000)
  } finally {
    autoSyncRunning = false
    if (autoSyncPending) {
      autoSyncPending = false
      if (!syncFailed) scheduleAutoSync()
    }
  }
}
const syncDiary = () => runDiarySync()
const closeMoreMenu = () => moreMenu.value?.removeAttribute('open')
const scheduleAutoSync = (delay = 700) => {
  if (autoSyncTimer) clearTimeout(autoSyncTimer)
  autoSyncTimer = setTimeout(() => { void runDiarySync() }, delay)
}
const onDiaryLocalUpdate = () => scheduleAutoSync()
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
  let file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  clearSelectedFile(); selectedFile.value = file; previewUrl.value = URL.createObjectURL(file)
}
const saveEntry = async () => {
  if (!model.value) return
  try {
    const content = draft.value.trim()
    let savedId = editingId.value
    if (editingId.value) { if (!content) return; model.value.update(editingId.value, content) }
    else if (selectedFile.value) {
      const file = selectedFile.value
      const id = `${Date.now()}-${Math.random().toString(36).slice(2)}`
      await saveDiaryMedia(id, file)
      const capturedDate = await extractCaptureDate(file)
      try { model.value.addAttachment({ id, content, kind: 'attachment', attachmentId: id, attachmentName: file.name, mimeType: file.type, size: file.size, capturedAt: capturedDate?.toISOString() }) }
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
    await refresh()
    await scrollToLatest()
    draft.value = ''; editingId.value = ''; clearSelectedFile()
    replyToEntryId.value = ''
    displayAt.value = ''
  } catch (error) {
    syncMessage.value = error instanceof Error ? `附件保存失败：${error.message}` : '附件保存失败'
  }
}
const startEdit = (entry: DiaryEntry) => { if (entry.kind === 'attachment') return; editingId.value = entry.id; draft.value = entry.content; window.scrollTo({ top: 0, behavior: 'smooth' }) }
const cancelEdit = () => { editingId.value = ''; draft.value = ''; clearSelectedFile() }
const removeEntry = async (entry: DiaryEntry) => {
  if (!window.confirm('确定删除这条日记吗？此操作不可撤销。')) return
  model.value?.remove(entry.id)
  if (entry.kind === 'attachment') {
    await deleteDiaryMedia(entry.id).catch(error => console.error(error))
    await fetch(`/diary/attachment?id=${encodeURIComponent(entry.attachmentId ?? entry.id)}`, { method: 'DELETE', cache: 'no-store' }).catch(error => console.error(error))
  }
  if (editingId.value === entry.id) cancelEdit()
  await refresh()
}
const handleIdentityChoice = () => {
  const name = window.prompt('输入身份名称')
  if (!name?.trim()) return
  try {
    const id = model.value?.addIdentity(name.trim())
    if (id) {
      identities.value = model.value?.listIdentities() ?? []
      setSelectedIdentity(id)
      identityPicker.value?.removeAttribute('open')
    }
  } catch (error) {
    window.alert(error instanceof Error ? error.message : '创建身份失败')
  }
}
const identityById = (id?: string) => id ? identities.value.find(identity => identity.id === id) : undefined
const selectedIdentityName = computed(() => identityById(selectedIdentityId.value)?.name || '我')
const avatarText = (name: string) => name.trim().slice(0, 1).toUpperCase()
const fileIcon = (name?: string, mimeType?: string) => {
  const lowerName = name?.toLowerCase() || ''
  if (lowerName.endsWith('.apk') || mimeType === 'application/vnd.android.package-archive') return 'APK'
  if (lowerName.match(/\.(zip|rar|7z|tar|gz)$/) || mimeType?.includes('zip')) return 'ZIP'
  if (lowerName.endsWith('.pdf') || mimeType === 'application/pdf') return 'PDF'
  if (lowerName.match(/\.(doc|docx)$/) || mimeType?.includes('word')) return 'DOC'
  if (lowerName.match(/\.(xls|xlsx|csv)$/) || mimeType?.includes('sheet')) return 'XLS'
  if (lowerName.match(/\.(ppt|pptx)$/) || mimeType?.includes('presentation')) return 'PPT'
  if (lowerName.match(/\.(txt|md|json|js|ts|xml|html)$/)) return 'TXT'
  return 'FILE'
}
const isCurrentIdentity = (entry: DiaryEntry) => (entry.identityId || '') === selectedIdentityId.value
const senderName = (entry: DiaryEntry) => identityById(entry.identityId)?.name || '我'
const selectIdentity = (id: string) => {
  setSelectedIdentity(id)
  identityPicker.value?.removeAttribute('open')
}
const setReply = (entry: DiaryEntry) => {
  replyToEntryId.value = entry.id
  draft.value = ''
  window.scrollTo({ top: document.body.scrollHeight, behavior: 'smooth' })
}
const toggleActions = (entryId: string) => {
  activeActionsId.value = activeActionsId.value === entryId ? '' : entryId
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
const entryDateKey = (entry: DiaryEntry) => (entry.capturedAt || entry.createdAt).slice(0, 10)
const visibleEntries = computed(() => entries.value.filter(entry => {
  const text = [entry.content, entry.attachmentName].filter(Boolean).join(' ').toLowerCase()
  return (!keyword.value || text.includes(keyword.value.toLowerCase())) && (!dayFilter.value || entryDateKey(entry) === dayFilter.value)
}))
const mediaEntries = computed(() => entries.value.filter(entry => entry.kind === 'attachment' && (entry.mimeType?.startsWith('image/') || entry.mimeType?.startsWith('video/'))).sort((a, b) => entryDateKey(b).localeCompare(entryDateKey(a))))
const calendarSelectedEntries = computed(() => entries.value.filter(entry => entryDateKey(entry) === calendarSelectedDay.value).sort((a, b) => (a.capturedAt || a.createdAt).localeCompare(b.capturedAt || b.createdAt)))
const calendarMonthLabel = computed(() => {
  const [year, month] = calendarMonth.value.split('-').map(Number)
  return new Date(year, month - 1, 1).toLocaleDateString('zh-CN', { year: 'numeric', month: 'long' })
})
const calendarDays = computed(() => {
  const [year, month] = calendarMonth.value.split('-').map(Number)
  const firstWeekday = new Date(year, month - 1, 1).getDay()
  const dayCount = new Date(year, month, 0).getDate()
  const counts = new Map<string, number>()
  for (const entry of entries.value) counts.set(entryDateKey(entry), (counts.get(entryDateKey(entry)) || 0) + 1)
  const days: { key: string; day: number | null; count: number }[] = []
  for (let i = 0; i < firstWeekday; i++) days.push({ key: 'blank-' + i, day: null, count: 0 })
  for (let day = 1; day <= dayCount; day++) {
    const key = calendarMonth.value + '-' + String(day).padStart(2, '0')
    days.push({ key, day, count: counts.get(key) || 0 })
  }
  return days
})
const changeCalendarMonth = (offset: number) => {
  const [year, month] = calendarMonth.value.split('-').map(Number)
  const next = new Date(year, month - 1 + offset, 1)
  calendarMonth.value = next.getFullYear() + '-' + String(next.getMonth() + 1).padStart(2, '0')
}
const selectCalendarDay = (day: string) => {
  calendarSelectedDay.value = day
  dayFilter.value = day
}
const openCalendarEntry = (entry: DiaryEntry) => {
  viewMode.value = 'chat'
  dayFilter.value = entryDateKey(entry)
  void nextTick(() => { void scrollToLatest() })
}
const exportDiaryText = () => {
  const content = entries.value.slice().sort((a, b) => a.createdAt.localeCompare(b.createdAt)).map(entry => {
    const identity = identities.value.find(item => item.id === entry.identityId)?.name || '我'
    const time = new Date(entry.capturedAt || entry.createdAt).toLocaleString('zh-CN')
    const body = entry.content || (entry.kind === 'attachment' ? '[附件] ' + (entry.attachmentName || '未命名') : '')
    return '[' + time + '] ' + identity + '\n' + body
  }).join('\n\n')
  const blob = new Blob(['\uFEFF私人日记\n\n' + content + '\n'], { type: 'text/plain;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = '私人日记-' + new Date().toISOString().slice(0, 10) + '.txt'
  link.click()
  URL.revokeObjectURL(url)
  syncMessage.value = '文字日记已导出'
}
const playLivePhoto = async (entry: DiaryEntry) => {
  if (livePhotoUrls.value[entry.id]) return
  try {
    const blob = await readDiaryMedia(entry.attachmentId || entry.id)
    if (!blob) return
    const video = await extractLivePhotoVideo(blob)
    if (!video) {
      syncMessage.value = '这张照片不包含可识别的动态视频'
      return
    }
    livePhotoUrls.value = { ...livePhotoUrls.value, [entry.id]: URL.createObjectURL(video) }
  } catch (error) {
    syncMessage.value = error instanceof Error ? error.message : '动态照片读取失败'
  }
}
const chatEntries = computed(() => visibleEntries.value.slice().reverse())
const showDate = (index: number) => {
  if (index === 0) return true
  const previous = chatEntries.value[index - 1]
  const current = chatEntries.value[index]
  return entryDateKey(previous) !== entryDateKey(current)
}
const formatDate = (value: string) => new Date(value).toLocaleDateString('zh-CN', { year: 'numeric', month: 'long', day: 'numeric', weekday: 'long' })
const formatTime = (value: string) => new Date(value).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
const formatSize = (size = 0) => size < 1048576 ? `${(size / 1024).toFixed(0)} KB` : `${(size / 1048576).toFixed(1)} MB`
onMounted(async () => {
  updateChatViewport()
  window.visualViewport?.addEventListener('resize', updateChatViewport)
  window.visualViewport?.addEventListener('scroll', updateChatViewport)
  window.addEventListener('resize', updateChatViewport)
  try {
    model.value = await openDiaryModel()
    await refresh()
    await scrollToLatest()
    window.addEventListener('pageshow', onDiaryPageShow)
    document.addEventListener('visibilitychange', onDiaryVisibilityChange)
    window.addEventListener('online', onDiaryOnline)
    window.addEventListener('diary-local-update', onDiaryLocalUpdate)
    scheduleAutoSync()
  } catch (error) {
    loadError.value = error instanceof Error ? error.message : '日记数据初始化失败'
  }
})
onBeforeUnmount(() => {
  window.visualViewport?.removeEventListener('resize', updateChatViewport)
  window.visualViewport?.removeEventListener('scroll', updateChatViewport)
  window.removeEventListener('resize', updateChatViewport)
  document.documentElement.style.removeProperty('--chat-viewport-height')
  window.removeEventListener('pageshow', onDiaryPageShow)
  document.removeEventListener('visibilitychange', onDiaryVisibilityChange)
  window.removeEventListener('online', onDiaryOnline)
  window.removeEventListener('diary-local-update', onDiaryLocalUpdate)
  document.documentElement.style.removeProperty('--chat-viewport-top')
  if (autoSyncTimer) clearTimeout(autoSyncTimer)
  if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
  Object.values(mediaUrls.value).forEach(url => URL.revokeObjectURL(url))
  Object.values(livePhotoUrls.value).forEach(url => URL.revokeObjectURL(url))
})
</script>

<style scoped>
:global(html){height:100vh;height:100dvh}
:global(body),:global(#app){width:100%;height:100%;min-height:0;margin:0}
.chat-page{--chat-bg:#111214;--bar-bg:#1a1b1d;--field-bg:#252629;--line:#292a2d;--text:#f2f2f2;--muted:#888b90;--bubble-out:#355f46;--bubble-in:#292a2d;position:fixed;top:var(--chat-viewport-top,0px);left:0;box-sizing:border-box;display:flex;flex-direction:column;width:100%;height:var(--chat-viewport-height,100dvh);min-height:0;overflow:hidden;background:var(--chat-bg);color:var(--text);font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif;-webkit-tap-highlight-color:transparent;overscroll-behavior:none}
.chat-tools{position:relative;z-index:5;display:grid;grid-template-columns:48px 1fr 48px;align-items:center;height:48px;flex-shrink:0;padding:0 8px;background:var(--bar-bg);border-bottom:1px solid #ffffff08}
.back-link{display:flex;align-items:center;justify-content:center;width:44px;height:44px;border:0;background:transparent;color:#d9d9d9;font-size:32px;line-height:1}
.back-link:active,.more-menu summary:active{opacity:.55}
.chat-title-wrap{min-width:0;text-align:center}
.chat-title-wrap h1{margin:0;font-size:17px;line-height:48px;font-weight:600;letter-spacing:.1px}
.more-menu{position:relative;justify-self:end}
.more-menu summary{display:flex;align-items:center;justify-content:center;width:42px;height:42px;list-style:none;border-radius:50%;color:#e6e6e6;font-size:24px;letter-spacing:1px;cursor:default}
.more-menu summary::-webkit-details-marker,.identity-picker summary::-webkit-details-marker{display:none}
.more-menu-panel,.identity-picker-panel{position:absolute;right:0;top:46px;z-index:20;min-width:142px;padding:5px;border:1px solid #38393c;border-radius:10px;background:#292a2d;box-shadow:0 8px 24px #0008}
.more-menu-panel button,.identity-picker-panel button{display:block;width:100%;padding:10px 12px;border:0;border-radius:6px;background:transparent;color:#eee;text-align:left;font:inherit;font-size:13px}
.more-menu-panel button:active,.identity-picker-panel button:active{background:#ffffff12}
.filter-tools{flex-shrink:0;padding:7px 10px;background:var(--bar-bg);border-bottom:1px solid var(--line)}
.tool-fields{display:flex;align-items:center;gap:8px}
.search-input{box-sizing:border-box;flex:1;min-width:0;height:34px;border:0;border-radius:7px;background:var(--field-bg);color:var(--text);padding:0 12px;font:inherit;font-size:13px;outline:none;appearance:none}
.search-input::placeholder{color:#777a7e}
.search-input:focus{background:#2b2c2f;box-shadow:inset 0 0 0 1px #ffffff18}
.search-input::-webkit-search-cancel-button{filter:grayscale(1);opacity:.7}
.date-picker-button{position:relative;display:flex;flex:0 0 36px;align-items:center;justify-content:center;width:36px;height:34px;border-radius:7px;background:var(--field-bg);color:#b4b6ba;font-size:18px;overflow:hidden}
.date-picker-button.has-date{color:#80bd91;background:#29382f}
.date-input{position:absolute;inset:0;width:100%;height:100%;opacity:0}
.message-list{flex:1;min-height:0;overflow-y:auto;overscroll-behavior:contain;padding:10px 12px 18px;background:var(--chat-bg);scrollbar-width:none}
.message-list::-webkit-scrollbar{display:none}
.message-row{margin:0 0 15px}
.message-date{width:max-content;max-width:70%;margin:10px auto 14px;border-radius:5px;padding:3px 8px;background:#242527;color:#85878b;font-size:10px;line-height:16px;text-align:center}
.message-content{display:flex;justify-content:flex-end;align-items:flex-start;gap:8px}
.message-content.message-left{justify-content:flex-start}
.message-body{display:flex;flex-direction:column;align-items:flex-end;min-width:42px;max-width:calc(100% - 46px)}
.message-left .message-body{align-items:flex-start}
.message-sender-name{max-width:100%;margin:0 0 4px 2px;overflow:hidden;color:#92959a;font-size:11px;line-height:15px;text-overflow:ellipsis;white-space:nowrap}
.message-bubble{position:relative;max-width:min(76vw,500px);min-width:42px;padding:9px 11px 5px;border-radius:7px;background:var(--bubble-out);color:#f3f5f3;box-shadow:0 1px 2px #0003;overflow-wrap:anywhere}
.message-bubble:after{content:"";position:absolute;right:-6px;top:11px;width:0;height:0;border-top:6px solid transparent;border-bottom:6px solid transparent;border-left:7px solid var(--bubble-out)}
.message-left .message-bubble{background:var(--bubble-in);color:#eee}
.message-left .message-bubble:after{right:auto;left:-6px;border-left:0;border-right:7px solid var(--bubble-in)}
.reply-quote{margin:-3px 0 6px;border-left:2px solid #79a987;padding:2px 7px;background:#ffffff0b;border-radius:3px;color:#b2b6b3;font-size:11px;line-height:16px}
.message-text{margin:0;white-space:pre-wrap;overflow-wrap:anywhere;font-size:15px;line-height:1.5;color:inherit}
.avatar{display:flex;align-items:center;justify-content:center;flex:0 0 38px;width:38px;height:38px;border-radius:6px;background:linear-gradient(145deg,#52735b,#35483b);color:#f2f4f2;font-size:13px;font-weight:600;box-shadow:0 1px 3px #0005}
.message-actions{position:relative;display:flex;align-items:center;justify-content:flex-end;gap:8px;margin-top:3px;color:#a8b2aa;font-size:10px;line-height:18px}
.message-actions time{color:#bcc3bd;font-size:10px;white-space:nowrap}
.message-more{display:flex;align-items:center;justify-content:center;width:24px;height:22px;border:0;border-radius:5px;background:transparent;color:#c2cac4;font-size:17px;line-height:1}
.message-action-menu{position:absolute;right:0;bottom:25px;z-index:4;display:flex;gap:2px;padding:4px;border:1px solid #454649;border-radius:8px;background:#303134;box-shadow:0 5px 18px #0008}
.message-action-menu button{min-width:40px;padding:7px 8px;border:0;border-radius:5px;background:transparent;color:#eee;font:inherit;font-size:11px;white-space:nowrap}
.message-action-menu button:active{background:#ffffff16}
.message-action-menu .delete-button{color:#f28b82}
.message-image,.message-video{display:block;width:auto;max-width:min(210px,58vw);max-height:300px;border-radius:5px;object-fit:cover}
.message-audio{display:block;width:min(230px,55vw);height:38px}
.attachment-name,.media-missing{display:block;margin-top:4px;color:#b5c2b8;font-size:10px}
.file-download{display:flex;align-items:center;gap:8px;min-width:150px;color:#f1f3f1;text-decoration:none}
.file-icon,.generic-preview-icon{display:flex;align-items:center;justify-content:center;flex:0 0 38px;width:38px;height:38px;border-radius:5px;background:#1f2320;color:#bdc9c0;font-size:9px;font-weight:700}
.generic-preview-icon{height:38px}
.file-info{display:flex;min-width:0;flex-direction:column;line-height:16px}
.file-info strong{max-width:180px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:12px}
.file-info small{color:#b5bcb7;font-size:10px}
.empty-state{margin:auto;padding:86px 18px;text-align:center;color:#82858a;font-size:13px}
.empty-icon{margin:0 auto 12px;width:48px;height:48px;border-radius:50%;background:#242527;color:#8b8e92;font-size:26px;line-height:48px}
.empty-state p{margin:0}
.attachment-preview{display:flex;align-items:center;gap:8px;flex-shrink:0;padding:7px 10px;background:#222326;border-top:1px solid var(--line);color:#b9bbbf;font-size:11px}
.attachment-preview img,.attachment-preview video{max-width:72px;max-height:60px;border-radius:5px}
.attachment-preview audio{max-width:150px}
.attachment-preview span{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.attachment-preview button{border:0;background:transparent;color:#9bb8a3}
.composer{display:flex;align-items:flex-end;gap:7px;flex-shrink:0;padding:8px 8px calc(8px + env(safe-area-inset-bottom));background:#1b1c1e;border-top:1px solid #ffffff0b}
.tool-button{display:flex;flex:0 0 36px;align-items:center;justify-content:center;width:36px;height:36px;border:0;border-radius:50%;background:transparent;color:#d0d2d4;font-size:27px;line-height:1}
.tool-button:active{background:#ffffff12}
.time-tool{flex-basis:30px;width:30px;height:32px;color:#a8abad;font-size:19px}
.identity-picker{position:relative;flex:0 0 auto;align-self:center}
.identity-picker summary{max-width:64px;overflow:hidden;list-style:none;padding:7px 3px;color:#aeb1b4;font-size:11px;white-space:nowrap;text-overflow:ellipsis}
.identity-picker-panel{top:auto;right:auto;bottom:42px;left:0;min-width:116px}
.hidden-file{display:none}
.composer-input{box-sizing:border-box;flex:1;min-width:0;max-height:96px;resize:none;border:0;border-radius:6px;background:#292a2d;color:#f1f1f1;padding:8px 10px;outline:none;font:inherit;font-size:15px;line-height:20px;box-shadow:none}
.composer-input::placeholder{color:#7d8084}
.composer-input:focus{background:#2d2e31}
.send-button{height:34px;min-width:48px;border:0;border-radius:5px;background:#3d7552;color:#f0f3f1;padding:0 10px;font-size:13px;font-weight:600}
.send-button:active{background:#4b855f}
.send-button:disabled{background:#2c3c31;color:#758078}
.load-error{flex-shrink:0;margin:0;padding:8px 12px;background:#382323;color:#ffaaa4;font-size:12px}
.sync-message{position:absolute;left:50%;bottom:57px;z-index:3;max-width:calc(100% - 40px);transform:translateX(-50%);margin:0;border:1px solid #ffffff14;border-radius:15px;padding:6px 11px;background:#303134;color:#e5e5e5;font-size:11px;text-align:center;pointer-events:none;box-shadow:0 4px 16px #0006}
.diary-tabs{display:flex;gap:8px;justify-content:center;flex-shrink:0;padding:7px 12px;background:var(--bar-bg);border-bottom:1px solid var(--line)}
.diary-tabs button{min-width:68px;border:0;border-radius:16px;padding:6px 14px;background:transparent;color:#a9adb1;font:inherit;font-size:12px}
.diary-tabs button.active{background:#304638;color:#d7eadc}
.calendar-panel,.media-panel{flex:1;min-height:0;overflow:auto;padding:14px;background:var(--chat-bg)}
.calendar-heading{display:flex;align-items:center;justify-content:space-between;margin:2px 0 14px}
.calendar-heading strong{font-size:16px}
.calendar-heading button{width:36px;height:36px;border:0;border-radius:50%;background:var(--field-bg);color:var(--text);font-size:24px}
.calendar-grid{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));gap:5px}
.calendar-weekday{padding:7px 0;color:var(--muted);font-size:11px;text-align:center}
.calendar-day{position:relative;display:flex;align-items:center;justify-content:center;aspect-ratio:1;border:1px solid transparent;border-radius:9px;background:var(--bar-bg);color:var(--text);font:inherit;font-size:13px}
.calendar-day:disabled{visibility:hidden}
.calendar-day.selected{border-color:#75a785;background:#263c2e}
.calendar-day .calendar-dot{position:absolute;right:3px;bottom:2px;min-width:13px;border-radius:8px;background:#477653;color:#fff;font-size:8px;font-style:normal;line-height:13px;text-align:center}
.calendar-records{display:flex;flex-direction:column;gap:7px;margin-top:20px}
.calendar-records>strong{margin-bottom:4px;color:#c9d9cd;font-size:13px}
.calendar-records button{display:flex;gap:12px;width:100%;border:0;border-radius:8px;padding:10px;background:var(--bar-bg);color:var(--text);text-align:left;font:inherit;font-size:12px}
.calendar-records button span:first-child{flex:0 0 44px;color:var(--muted)}
.calendar-records button span:last-child{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.calendar-records p,.media-empty{color:var(--muted);font-size:12px;text-align:center}
.media-grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:8px}
.media-card{display:flex;min-width:0;flex-direction:column;gap:5px;border-radius:8px;padding:6px;background:var(--bar-bg);overflow:hidden}
.media-card img,.media-card video{display:block;width:100%;aspect-ratio:1;object-fit:cover;border-radius:5px;background:#090a0b}
.media-card-name{overflow:hidden;color:var(--text);font-size:10px;text-overflow:ellipsis;white-space:nowrap}
.media-card small{color:var(--muted);font-size:9px}
.media-card a{color:#9ac7a7;font-size:10px;text-decoration:none}
.media-card .live-photo-video{aspect-ratio:16/9}
@media(max-width:420px){.chat-tools{height:46px}.chat-title-wrap h1{line-height:46px}.filter-tools{padding:6px 9px}.message-list{padding:8px 10px 16px}.message-bubble{max-width:76%;padding:8px 10px 5px}.avatar{flex-basis:36px;width:36px;height:36px}.composer{gap:5px;padding-left:6px;padding-right:6px}.identity-picker summary{max-width:48px}.media-grid{grid-template-columns:repeat(2,minmax(0,1fr))}}
</style>
