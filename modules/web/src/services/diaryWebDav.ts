import type { DiaryEntry, DiaryModel } from './diaryModel';
import { readDiaryMedia, saveDiaryMedia } from './diaryMedia';

async function request(path: string, password: string, init: RequestInit = {}): Promise<Response> {
  const headers = new Headers(init.headers);
  headers.set('X-Legado-Local-Password', password);
  const response = await fetch(path, { ...init, headers, cache: 'no-store' });
  if (!response.ok && response.status !== 404) {
    const detail = await response.text().catch(() => '');
    throw new Error(detail || `日记同步失败（HTTP ${response.status}）`);
  }
  return response;
}

/** Merge remote Loro state first, exchange attachment blobs, then publish the merged snapshot. */
export async function syncDiaryWithWebDav(model: DiaryModel, password: string): Promise<number> {
  if (!password.trim()) throw new Error('请输入阅读器本地密码');
  const remote = await request('/diary/snapshot', password);
  if (remote.ok) model.mergeSnapshot(await remote.text());

  const entries = model.list();
  let transferred = 0;
  for (const entry of entries) {
    if (entry.kind !== 'attachment') continue;
    const id = entry.attachmentId ?? entry.id;
    const local = await readDiaryMedia(id);
    if (local) {
      const form = new FormData();
      form.append('file', new File([local], entry.attachmentName || id, { type: entry.mimeType || local.type || 'application/octet-stream' }));
      const response = await request(`/diary/attachment?id=${encodeURIComponent(id)}&mimeType=${encodeURIComponent(entry.mimeType || local.type || 'application/octet-stream')}`, password, { method: 'POST', body: form });
      if (!response.ok) throw new Error(`附件上传失败：${entry.attachmentName || id}`);
      transferred++;
    } else {
      const response = await request(`/diary/attachment?id=${encodeURIComponent(id)}`, password);
      if (response.ok) {
        const blob = await response.blob();
        await saveDiaryMedia(id, new File([blob], entry.attachmentName || id, { type: entry.mimeType || blob.type }));
        transferred++;
      }
    }
  }

  const snapshot = model.exportSnapshot();
  const saved = await request('/diary/snapshot', password, {
    method: 'POST',
    headers: { 'Content-Type': 'text/plain; charset=utf-8' },
    body: snapshot,
  });
  if (!saved.ok) throw new Error('日记快照上传失败');
  return transferred;
}
