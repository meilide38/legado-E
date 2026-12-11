<template>
  <main class="diary-page">
    <header class="diary-header">
      <button class="back" @click="router.push('/')">‹ 返回书架</button>
      <div><h1>日记</h1><p>把今天记下来</p></div>
      <span class="count">{{ entries.length }} 条记录</span>
    </header>

    <section class="diary-compose">
      <textarea v-model="draft" rows="4" placeholder="今天发生了什么？"></textarea>
      <div class="compose-footer">
        <span>{{ editingId ? '正在编辑记录' : '仅保存在当前设备' }}</span>
        <div>
          <button v-if="editingId" class="cancel" @click="cancelEdit">取消</button>
          <button class="save" :disabled="!draft.trim()" @click="saveEntry">{{ editingId ? '保存修改' : '记录今天' }}</button>
        </div>
      </div>
    </section>

    <section class="diary-tools">
      <input v-model="keyword" placeholder="搜索日记内容" />
      <input v-model="dayFilter" type="date" aria-label="按日期筛选" />
      <button v-if="keyword || dayFilter" @click="keyword = ''; dayFilter = ''">清除</button>
    </section>

    <section v-if="visibleEntries.length" class="timeline">
      <article v-for="entry in visibleEntries" :key="entry.id" class="entry">
        <div class="entry-date">{{ formatDate(entry.createdAt) }}</div>
        <div class="bubble">
          <p>{{ entry.content }}</p>
          <footer><time>{{ formatTime(entry.createdAt) }}</time>
            <button @click="startEdit(entry)">编辑</button>
            <button class="delete" @click="removeEntry(entry.id)">删除</button>
          </footer>
        </div>
      </article>
    </section>
    <div v-else class="empty">{{ entries.length ? '没有找到匹配的记录' : '还没有日记。写下第一条吧。' }}</div>
    <p class="storage-note">第一阶段：本机文字日记。图片、音视频、Loro 数据兼容和 legado WebDAV 同步仍在后续整合。</p>
  </main>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

type DiaryEntry = { id: string; content: string; createdAt: string; updatedAt: string }
const storageKey = 'legado.diary.entries.v1'
const router = useRouter()
const entries = ref<DiaryEntry[]>([])
const draft = ref('')
const keyword = ref('')
const dayFilter = ref('')
const editingId = ref('')

const persist = () => localStorage.setItem(storageKey, JSON.stringify(entries.value))
const load = () => {
  try {
    const saved = JSON.parse(localStorage.getItem(storageKey) || '[]')
    if (Array.isArray(saved)) entries.value = saved.filter((item): item is DiaryEntry =>
      item && typeof item.id === 'string' && typeof item.content === 'string' &&
      typeof item.createdAt === 'string' && typeof item.updatedAt === 'string')
  } catch { entries.value = [] }
}
const saveEntry = () => {
  const content = draft.value.trim()
  if (!content) return
  const now = new Date().toISOString()
  if (editingId.value) {
    const item = entries.value.find(entry => entry.id === editingId.value)
    if (item) { item.content = content; item.updatedAt = now }
  } else {
    entries.value.unshift({ id: `${Date.now()}-${Math.random().toString(36).slice(2)}`, content, createdAt: now, updatedAt: now })
  }
  entries.value.sort((a, b) => b.createdAt.localeCompare(a.createdAt))
  persist()
  draft.value = ''
  editingId.value = ''
}
const startEdit = (entry: DiaryEntry) => { editingId.value = entry.id; draft.value = entry.content; window.scrollTo({ top: 0, behavior: 'smooth' }) }
const cancelEdit = () => { editingId.value = ''; draft.value = '' }
const removeEntry = (id: string) => {
  if (!window.confirm('确定删除这条日记吗？此操作不可撤销。')) return
  entries.value = entries.value.filter(entry => entry.id !== id)
  if (editingId.value === id) cancelEdit()
  persist()
}
const visibleEntries = computed(() => entries.value.filter(entry => {
  const matchesText = !keyword.value || entry.content.toLowerCase().includes(keyword.value.toLowerCase())
  const matchesDay = !dayFilter.value || entry.createdAt.slice(0, 10) === dayFilter.value
  return matchesText && matchesDay
}))
const formatDate = (value: string) => new Date(value).toLocaleDateString('zh-CN', { year: 'numeric', month: 'long', day: 'numeric', weekday: 'long' })
const formatTime = (value: string) => new Date(value).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
onMounted(load)
watch(entries, persist, { deep: true })
</script>

<style scoped>
.diary-page{box-sizing:border-box;width:100%;height:100%;min-height:100%;overflow:auto;padding:28px max(20px,calc((100% - 760px)/2));background:#f6f6f3;color:#292a28;font-family:inherit}
.diary-header{display:flex;align-items:center;gap:18px;margin:0 auto 28px;max-width:760px}
.diary-header h1{margin:0;font-size:26px;font-weight:600}.diary-header p{margin:5px 0 0;color:#888;font-size:13px}.back,.count{border:0;background:none;color:#777}.back{cursor:pointer;font-size:14px}.count{margin-left:auto;white-space:nowrap;font-size:12px}
.diary-compose,.bubble{background:#fff;border:1px solid #e9e9e4;border-radius:16px;box-shadow:0 4px 18px #22220708}
.diary-compose{max-width:760px;margin:0 auto 18px;padding:16px}
textarea{box-sizing:border-box;width:100%;resize:vertical;border:0;outline:0;font:inherit;font-size:15px;line-height:1.7;color:#292a28}
.compose-footer{display:flex;justify-content:space-between;align-items:center;color:#aaa;font-size:12px}.compose-footer button,.bubble footer button,.diary-tools button{border:0;background:none;color:#777;cursor:pointer;padding:7px 10px}.compose-footer .save{background:#333;color:white;border-radius:9px;padding:9px 16px}.compose-footer .save:disabled{opacity:.35;cursor:not-allowed}.compose-footer .cancel{margin-right:5px}
.diary-tools{display:flex;gap:10px;max-width:760px;margin:0 auto 24px}.diary-tools input{min-width:0;box-sizing:border-box;border:1px solid #e6e6e1;border-radius:10px;padding:10px 12px;background:#fff;font:inherit}.diary-tools input:first-child{flex:1}
.timeline{max-width:760px;margin:0 auto}.entry{margin:0 0 20px 14px;padding-left:20px;border-left:1px solid #ddd}.entry-date{position:relative;margin-bottom:8px;color:#999;font-size:12px}.entry-date:before{position:absolute;content:'';width:7px;height:7px;left:-24px;top:4px;border-radius:50%;background:#aaa}.bubble{padding:14px 16px}.bubble p{margin:0;white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.8;font-size:15px}.bubble footer{display:flex;justify-content:flex-end;align-items:center;margin-top:8px;color:#aaa;font-size:11px}.bubble footer time{margin-right:auto}.bubble footer button{font-size:12px}.bubble footer .delete{color:#b66}
.empty{max-width:760px;margin:70px auto;text-align:center;color:#aaa;font-size:14px}.storage-note{max-width:760px;margin:32px auto 10px;color:#aaa;font-size:11px;line-height:1.6}
@media(max-width:600px){.diary-page{padding:18px 14px}.diary-header{gap:10px}.diary-tools{flex-wrap:wrap}.diary-tools input:first-child{flex-basis:100%}.count{font-size:11px}}
</style>
