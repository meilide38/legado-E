import type { DiaryModel } from './diaryModel';
import { readDiaryMedia, saveDiaryMedia } from './diaryMedia';

let declinedSnapshot = '';

export function resetDeclinedDiarySnapshot(): void {
  declinedSnapshot = '';
}

async function request(path: string, init: RequestInit = {}): Promise<Response> {
  const headers = new Headers(init.headers);
  const response = await fetch(path, { ...init, headers, cache: 'no-store' });
  if (!response.ok && response.status !== 404) {
    const detail = await response.text().catch(() => '');
    throw new Error(detail || `日记同步失败（HTTP ${response.status}）`);
  }
  return response;
}

/** Check for a changed cloud snapshot without modifying local data. */
export async function checkDiaryCloudProgress(model: DiaryModel): Promise<'same' | 'changed' | 'declined' | 'empty'> {
  const remote = await request('/diary/snapshot');
  if (!remote.ok) return 'empty';
  const snapshot = await remote.text();
  if (snapshot === model.exportSnapshot()) {
    declinedSnapshot = '';
    return 'same';
  }
  if (snapshot === declinedSnapshot) return 'declined';
  return 'changed';
}

/** Merge Loro state only after the user confirms; then exchange attachment blobs and publish. */
export async function syncDiaryWithWebDav(
  model: DiaryModel,
  confirmRemote: (message: string) => boolean = message => window.confirm(message),
): Promise<{ transferred: number; skipped: boolean }> {
  const remote = await request('/diary/snapshot');
  if (remote.ok) {
    const snapshot = await remote.text();
    if (snapshot !== model.exportSnapshot()) {
      if (snapshot === declinedSnapshot) return { transferred: 0, skipped: true };
      if (!confirmRemote('检测到本机与云端的日记进度不同。是否合并并同步？')) {
        declinedSnapshot = snapshot;
        return { transferred: 0, skipped: true };
      }
      declinedSnapshot = '';
      model.mergeSnapshot(snapshot);
    }
  }

  const entries = model.list();
  let transferred = 0;
  for (const entry of entries) {
    if (entry.kind !== 'attachment') continue;
    const id = entry.attachmentId ?? entry.id;
    const local = await readDiaryMedia(id);
    const attachmentUrl = `/diary/attachment?id=${encodeURIComponent(id)}`;
    // HEAD checks cloud presence without downloading the photo/video body.
    const remote = await request(attachmentUrl, { method: 'HEAD' });
    if (remote.ok) {
      // Cloud already has this attachment: never upload it again.
      if (!local) {
        const downloaded = await request(attachmentUrl);
        if (!downloaded.ok) throw new Error(`附件下载失败：${entry.attachmentName || id}`);
        const blob = await downloaded.blob();
        await saveDiaryMedia(id, new File([blob], entry.attachmentName || id, { type: entry.mimeType || blob.type }));
        transferred++;
      }
      continue;
    }
    if (remote.status !== 404) {
      throw new Error(`无法检查云端附件状态（HTTP ${remote.status}）：${entry.attachmentName || id}`);
    }
    if (local) {
      const form = new FormData();
      form.append('file', new File([local], entry.attachmentName || id, { type: entry.mimeType || local.type || 'application/octet-stream' }));
      const uploaded = await request(`/diary/attachment?id=${encodeURIComponent(id)}&mimeType=${encodeURIComponent(entry.mimeType || local.type || 'application/octet-stream')}`, { method: 'POST', body: form });
      if (!uploaded.ok) throw new Error(`附件上传失败：${entry.attachmentName || id}`);
      transferred++;
    }
  }

  const saved = await request('/diary/snapshot', {
    method: 'POST',
    headers: { 'Content-Type': 'text/plain; charset=utf-8' },
    body: model.exportSnapshot(),
  });
  if (!saved.ok) throw new Error('日记快照上传失败');
  return { transferred, skipped: false };
}
