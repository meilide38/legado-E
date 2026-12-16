import { LoroDoc } from 'loro-crdt/web';
import initLoroWasm from 'loro-crdt/web/loro_wasm.js';
import loroWasmUrl from 'loro-crdt/web/loro_wasm_bg.wasm?url';

export type DiaryEntry = {
  id: string;
  content: string;
  createdAt: string;
  updatedAt: string;
  kind?: 'text' | 'attachment';
  notebookId?: string;
  identityId?: string;
  replyToEntryId?: string;
  displayAt?: string;
  deletedAt?: string;
  attachmentId?: string;
  attachmentName?: string;
  mimeType?: string;
  size?: number;
  capturedAt?: string;
};

export type DiaryIdentity = {
  id: string;
  name: string;
  messagePosition: 'left' | 'right';
  avatarAttachmentId?: string;
  createdAt: number;
  updatedAt: number;
};

export type DiaryNotebook = {
  id: string;
  name: string;
  avatarAttachmentId?: string;
  chatBackgroundAttachmentId?: string;
  createdAt: number;
  updatedAt: number;
};

const SNAPSHOT_KEY = 'legado.diary.loro.snapshot.v1';
const LEGACY_KEY = 'legado.diary.entries.v1';
let modelPromise: Promise<DiaryModel> | undefined;

function toBase64(bytes: Uint8Array): string {
  let binary = '';
  const chunkSize = 0x8000;
  for (let i = 0; i < bytes.length; i += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunkSize));
  }
  return btoa(binary);
}

function fromBase64(value: string): Uint8Array {
  const binary = atob(value);
  return Uint8Array.from(binary, character => character.charCodeAt(0));
}

export class DiaryModel {
  private readonly doc = new LoroDoc();
  private readonly notebooks = this.doc.getMap('notebooks');
  private readonly notebookOrder = this.doc.getList('notebookOrder');
  private readonly identities = this.doc.getMap('identities');
  private readonly profile = this.doc.getMap('profile');
  private readonly entries = this.doc.getMap('entries');
  private readonly attachments = this.doc.getMap('attachments');

  private constructor() {}

  static async open(): Promise<DiaryModel> {
    await initLoroWasm({ module_or_path: loroWasmUrl });
    const model = new DiaryModel();
    const snapshot = localStorage.getItem(SNAPSHOT_KEY);
    if (snapshot) {
      try {
        model.doc.import(fromBase64(snapshot));
      } catch (error) {
        console.error('日记数据快照读取失败，保留原始快照以便恢复。', error);
        throw new Error('日记数据读取失败，原始数据未被覆盖。');
      }
    } else {
      // 一次性迁移第一阶段的文字记录；旧键保留作安全备份。
      const legacy = localStorage.getItem(LEGACY_KEY);
      if (legacy) {
        const parsed: unknown = JSON.parse(legacy);
        if (Array.isArray(parsed)) {
          for (const item of parsed) {
            if (item && typeof item.id === 'string' && typeof item.content === 'string') {
              model.entries.set(item.id, {
                id: item.id,
                content: item.content,
                createdAt: typeof item.createdAt === 'string' ? item.createdAt : new Date().toISOString(),
                updatedAt: typeof item.updatedAt === 'string' ? item.updatedAt : new Date().toISOString(),
              });
            }
          }
          model.doc.commit();
        }
      }
      model.ensureDefaultNotebook();
      model.ensureProfile();
    }
    model.ensureDefaultNotebook();
    model.ensureProfile();
    model.doc.subscribeLocalUpdates(() => {
      model.persist();
      window.dispatchEvent(new Event('diary-local-update'));
    });
    if (!snapshot) model.persist();
    return model;
  }

  list(): DiaryEntry[] {
    const value = this.entries.toJSON() as Record<string, any>;
    const attachmentRecords = this.attachments.toJSON() as Record<string, any>;
    return Object.values(value).filter(item => item && typeof item.id === 'string').map(item => {
      const attachment = item.attachmentId ? attachmentRecords[item.attachmentId] : undefined;
      const createdAt = typeof item.createdAt === 'number'
        ? new Date(item.createdAt).toISOString()
        : typeof item.createdAt === 'string' ? item.createdAt : new Date().toISOString();
      const displayAt = typeof item.displayAt === 'number'
        ? new Date(item.displayAt).toISOString()
        : typeof item.displayAt === 'string' ? item.displayAt : undefined;
      return {
        ...item,
        content: typeof item.content === 'string' ? item.content : typeof item.text === 'string' ? item.text : '',
        kind: item.kind === 'attachment' || item.type === 'attachment' ? 'attachment' : 'text',
        notebookId: typeof item.notebookId === 'string' ? item.notebookId : 'default',
        identityId: typeof item.identityId === 'string' ? item.identityId : undefined,
        replyToEntryId: typeof item.replyToEntryId === 'string' ? item.replyToEntryId : undefined,
        displayAt,
        mimeType: item.mimeType ?? attachment?.mimeType,
        size: item.size ?? attachment?.size,
        attachmentName: item.attachmentName ?? attachment?.name,
        createdAt,
        updatedAt: typeof item.updatedAt === 'number' ? new Date(item.updatedAt).toISOString()
          : typeof item.updatedAt === 'string' ? item.updatedAt : createdAt,
      } as DiaryEntry;
    }).filter(item => !item.deletedAt).sort((a, b) => {
      const aTime = a.displayAt ?? a.createdAt;
      const bTime = b.displayAt ?? b.createdAt;
      return bTime.localeCompare(aTime);
    });
  }

  ensureDefaultNotebook(): string {
    const existing = this.notebooks.toJSON() as Record<string, any>;
    const first = Object.values(existing).find(item => item && typeof item.id === 'string');
    if (first) return first.id as string;
    const now = Date.now();
    this.notebooks.set('default', {
      id: 'default',
      name: '我的日记',
      createdAt: now,
      updatedAt: now,
    });
    this.doc.commit();
    return 'default';
  }

  ensureProfile(): void {
    if (!this.profile.get('updatedAt')) {
      this.profile.set('name', '我');
      this.profile.set('updatedAt', Date.now());
      this.doc.commit();
    }
  }

  listNotebooks(): DiaryNotebook[] {
    const value = this.notebooks.toJSON() as Record<string, any>;
    return Object.values(value).filter(item => item && typeof item.id === 'string' && !item.deletedAt).map(item => ({
      id: item.id,
      name: typeof item.name === 'string' ? item.name : '我的日记',
      avatarAttachmentId: item.avatarAttachmentId,
      chatBackgroundAttachmentId: item.chatBackgroundAttachmentId,
      createdAt: typeof item.createdAt === 'number' ? item.createdAt : Date.now(),
      updatedAt: typeof item.updatedAt === 'number' ? item.updatedAt : Date.now(),
    })).sort((a, b) => a.createdAt - b.createdAt);
  }

  listIdentities(): DiaryIdentity[] {
    const value = this.identities.toJSON() as Record<string, any>;
    return Object.values(value).filter(item => item && typeof item.id === 'string' && !item.archivedAt).map(item => ({
      id: item.id,
      name: typeof item.name === 'string' ? item.name : '身份',
      messagePosition: item.messagePosition === 'left' ? 'left' : 'right',
      avatarAttachmentId: item.avatarAttachmentId,
      createdAt: typeof item.createdAt === 'number' ? item.createdAt : Date.now(),
      updatedAt: typeof item.updatedAt === 'number' ? item.updatedAt : Date.now(),
    }));
  }

  addIdentity(name: string): string {
    const trimmed = name.trim();
    if (!trimmed) throw new Error('身份名称不能为空');
    const id = `${Date.now()}-${Math.random().toString(36).slice(2)}`;
    const now = Date.now();
    this.identities.set(id, {
      id,
      name: trimmed,
      messagePosition: 'right',
      createdAt: now,
      updatedAt: now,
    });
    this.doc.commit();
    return id;
  }

  getAttachmentMimeType(id: string): string | undefined {
    const record = this.attachments.get(id) as { mimeType?: string } | undefined;
    return record?.mimeType;
  }

  exportSnapshot(): string {
    return toBase64(this.doc.export({ mode: 'snapshot' }));
  }

  mergeSnapshot(snapshot: string): void {
    this.doc.import(fromBase64(snapshot));
    this.persist();
  }

  importLegacySnapshot(snapshot: Uint8Array): void {
    this.doc.import(snapshot);
    this.persist();
  }

  add(content: string): string {
    const now = new Date().toISOString();
    const id = `${Date.now()}-${Math.random().toString(36).slice(2)}`;
    this.entries.set(id, { id, content, text: content, type: 'text', notebookId: 'default', createdAt: now, updatedAt: now });
    this.doc.commit();
    return id;
  }

  update(id: string, content: string): void {
    const current = this.entries.get(id) as DiaryEntry | undefined;
    if (!current) return;
    this.entries.set(id, { ...current, content, text: content, updatedAt: new Date().toISOString() });
    this.doc.commit();
  }

  addAttachment(metadata: Omit<DiaryEntry, 'createdAt' | 'updatedAt'>): void {
    const now = new Date().toISOString();
    const type = metadata.mimeType?.startsWith('image/') ? 'image'
      : metadata.mimeType?.startsWith('video/') ? 'video'
      : metadata.mimeType?.startsWith('audio/') ? 'audio'
      : 'file';
    this.attachments.set(metadata.id, {
      id: metadata.id, notebookId: 'default', type, mimeType: metadata.mimeType ?? 'application/octet-stream',
      size: metadata.size ?? 0, createdAt: Date.now(),
    });
    this.entries.set(metadata.id, {
      ...metadata, kind: 'attachment', type: 'attachment', text: metadata.content,
      notebookId: 'default', attachmentId: metadata.id, createdAt: now, updatedAt: now,
    });
    this.doc.commit();
  }

  setIdentity(id: string, identityId?: string): void {
    const current = this.entries.get(id) as any;
    if (!current) return;
    if (identityId) current.identityId = identityId;
    else delete current.identityId;
    current.updatedAt = new Date().toISOString();
    this.entries.set(id, current);
    this.doc.commit();
  }

  setDisplayAt(id: string, displayAt: number): void {
    const current = this.entries.get(id) as any;
    if (!current) return;
    const createdAt = typeof current.createdAt === 'number'
      ? current.createdAt
      : Date.parse(current.createdAt);
    if (displayAt === createdAt) delete current.displayAt;
    else current.displayAt = displayAt;
    current.updatedAt = new Date().toISOString();
    this.entries.set(id, current);
    this.doc.commit();
  }

  setReplyTo(id: string, replyToEntryId?: string): void {
    const current = this.entries.get(id) as any;
    if (!current) return;
    if (replyToEntryId) current.replyToEntryId = replyToEntryId;
    else delete current.replyToEntryId;
    current.updatedAt = new Date().toISOString();
    this.entries.set(id, current);
    this.doc.commit();
  }

  remove(id: string): void {
    this.entries.delete(id);
    this.doc.commit();
  }

  private persist(): void {
    localStorage.setItem(SNAPSHOT_KEY, toBase64(this.doc.export({ mode: 'snapshot' })));
  }
}

export function openDiaryModel(): Promise<DiaryModel> {
  modelPromise ??= DiaryModel.open().catch(error => {
    modelPromise = undefined;
    throw error;
  });
  return modelPromise;
}
