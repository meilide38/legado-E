import type { DiaryModel } from './diaryModel';
import { readDiaryMedia, saveDiaryMedia } from './diaryMedia';

async function request(path: string, init: RequestInit = {}): Promise<Response> {
  const headers = new Headers(init.headers);
  const response = await fetch(path, { ...init, headers, cache: 'no-store' });
  if (!response.ok && response.status !== 404) {
    const detail = await response.text().catch(() => '');
    throw new Error(detail || `日记同步失败（HTTP ${response.status}）`);
  }
  return response;
}

async function syncDiaryAttachments(model: DiaryModel): Promise<number> {
  let transferred = 0;
  for (const entry of model.list()) {
    if (entry.kind !== 'attachment') continue;
    const id = entry.attachmentId ?? entry.id;
    const local = await readDiaryMedia(id);
    const attachmentUrl = `/diary/attachment?id=${encodeURIComponent(id)}`;
    const remote = await request(attachmentUrl, { method: 'HEAD' });
    if (remote.ok) {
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
      const uploaded = await request(`${attachmentUrl}&mimeType=${encodeURIComponent(entry.mimeType || local.type || 'application/octet-stream')}`, { method: 'POST', body: form });
      if (!uploaded.ok) throw new Error(`附件上传失败：${entry.attachmentName || id}`);
      transferred++;
    }
  }
  return transferred;
}

/**
 * Merge both Loro replicas without prompting. Read-after-write verification catches
 * another device publishing during this sync; retry by merging that newer snapshot.
 */
export async function syncDiaryWithWebDav(model: DiaryModel): Promise<{ transferred: number }> {
  let transferred = 0;
  for (let attempt = 0; attempt < 3; attempt++) {
    const remote = await request('/diary/snapshot');
    if (remote.ok) {
      const snapshot = await remote.text();
      if (snapshot !== model.exportSnapshot()) model.mergeSnapshot(snapshot);
    }

    transferred += await syncDiaryAttachments(model);
    const outgoing = model.exportSnapshot();
    const saved = await request('/diary/snapshot', {
      method: 'POST',
      headers: { 'Content-Type': 'text/plain; charset=utf-8' },
      body: outgoing,
    });
    if (!saved.ok) throw new Error('日记快照上传失败');

    const verified = await request('/diary/snapshot');
    if (!verified.ok) throw new Error('日记快照上传后无法验证云端状态');
    const verifiedSnapshot = await verified.text();
    if (verifiedSnapshot === model.exportSnapshot()) return { transferred };
    model.mergeSnapshot(verifiedSnapshot);
  }
  throw new Error('检测到其他设备仍在同时修改日记，已合并并保留本机内容，稍后将自动重试。');
}
