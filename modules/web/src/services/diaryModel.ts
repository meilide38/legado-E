import { LoroDoc } from 'loro-crdt/web';
import initLoroWasm from 'loro-crdt/web/loro_wasm.js';
import loroWasmUrl from 'loro-crdt/web/loro_wasm_bg.wasm?url';

export type DiaryEntry = {
  id: string;
  content: string;
  createdAt: string;
  updatedAt: string;
  kind?: 'text' | 'attachment';
  attachmentId?: string;
  attachmentName?: string;
  mimeType?: string;
  size?: number;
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
  private readonly entries = this.doc.getMap('entries');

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
    }
    model.doc.subscribeLocalUpdates(() => model.persist());
    if (!snapshot) model.persist();
    return model;
  }

  list(): DiaryEntry[] {
    const value = this.entries.toJSON() as Record<string, DiaryEntry>;
    return Object.values(value).filter(item =>
      item && typeof item.id === 'string' && typeof item.content === 'string'
    ).sort((a, b) => b.createdAt.localeCompare(a.createdAt));
  }

  add(content: string): void {
    const now = new Date().toISOString();
    const id = `${Date.now()}-${Math.random().toString(36).slice(2)}`;
    this.entries.set(id, { id, content, createdAt: now, updatedAt: now });
    this.doc.commit();
  }

  update(id: string, content: string): void {
    const current = this.entries.get(id) as DiaryEntry | undefined;
    if (!current) return;
    this.entries.set(id, { ...current, content, updatedAt: new Date().toISOString() });
    this.doc.commit();
  }

  addAttachment(metadata: Omit<DiaryEntry, 'createdAt' | 'updatedAt'>): void {
    const now = new Date().toISOString();
    this.entries.set(metadata.id, { ...metadata, kind: 'attachment', createdAt: now, updatedAt: now });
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
