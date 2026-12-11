const DATABASE_NAME = 'legado-diary-media';
const STORE_NAME = 'attachments';
const DATABASE_VERSION = 1;

function openDatabase(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open(DATABASE_NAME, DATABASE_VERSION);
    request.onupgradeneeded = () => {
      if (!request.result.objectStoreNames.contains(STORE_NAME)) request.result.createObjectStore(STORE_NAME, { keyPath: 'id' });
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error ?? new Error('媒体存储初始化失败'));
  });
}

export async function saveDiaryMedia(id: string, file: File): Promise<void> {
  const db = await openDatabase();
  try { await new Promise<void>((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, 'readwrite');
    tx.objectStore(STORE_NAME).put({ id, blob: file, name: file.name, type: file.type });
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error ?? new Error('媒体保存失败'));
    tx.onabort = () => reject(tx.error ?? new Error('媒体保存已取消'));
  }); } finally { db.close(); }
}

export async function readDiaryMedia(id: string): Promise<Blob | undefined> {
  const db = await openDatabase();
  try { return await new Promise((resolve, reject) => {
    const request = db.transaction(STORE_NAME, 'readonly').objectStore(STORE_NAME).get(id);
    request.onsuccess = () => resolve(request.result?.blob as Blob | undefined);
    request.onerror = () => reject(request.error ?? new Error('媒体读取失败'));
  }); } finally { db.close(); }
}

export async function deleteDiaryMedia(id: string): Promise<void> {
  const db = await openDatabase();
  try { await new Promise<void>((resolve, reject) => {
    const tx = db.transaction(STORE_NAME, 'readwrite');
    tx.objectStore(STORE_NAME).delete(id);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error ?? new Error('媒体删除失败'));
  }); } finally { db.close(); }
}